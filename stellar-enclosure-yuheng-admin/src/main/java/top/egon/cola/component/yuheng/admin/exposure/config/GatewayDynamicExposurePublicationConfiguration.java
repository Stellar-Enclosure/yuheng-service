package top.egon.cola.component.yuheng.admin.exposure.config;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Data;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import top.egon.cola.component.yuheng.admin.catalog.domain.bo.GatewayOperationBO;
import top.egon.cola.component.yuheng.admin.catalog.repository.GatewayCatalogRepository;
import top.egon.cola.component.yuheng.admin.config.GatewayPersistenceContextComponent;
import top.egon.cola.component.yuheng.admin.exposure.domain.bo.GatewayUrlExposureBO;
import top.egon.cola.component.yuheng.admin.exposure.repository.GatewayUrlExposureRepository;
import top.egon.cola.component.yuheng.admin.exposure.repository.GatewayUrlExposureRepository.BindingVO;
import top.egon.cola.component.yuheng.admin.exposure.repository.GatewayUrlExposureRepository.PublicationDomainResolver;
import top.egon.cola.component.yuheng.admin.exposure.repository.GatewayUrlExposureRepository.PublicationDomainVO;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayHttpRouteCompiler;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayHttpRouteCompiler.AuthorizationBinding;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayHttpRouteCompiler.BackendReference;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayHttpRouteCompiler.BindingResolver;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayHttpRouteCompiler.GatewayReference;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayHttpRouteCompiler.PathMatchType;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayHttpRouteCompiler.PublicationBinding;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayHttpRouteCompiler.RouteMatchVO;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayKubernetesClient.AccessScope;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayKubernetesClient.GatewayKey;
import top.egon.cola.component.yuheng.admin.group.domain.bo.GatewayGroupBO;
import top.egon.cola.component.yuheng.admin.group.repository.GatewayGroupRepository;
import top.egon.cola.component.yuheng.admin.routing.domain.bo.GatewayRouteDraftBO;
import top.egon.cola.component.yuheng.admin.routing.repository.GatewayDraftRepository;
import top.egon.cola.component.yuheng.admin.routing.service.GatewayRouteDraftMapper;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Policy-bounded dynamic Kubernetes Gateway API publication resolver.
 * Freezes cluster/gateway/domain/namespace guardrails from deployment configuration while resolving
 * business route-to-service bindings dynamically from published Yuheng catalog and route artifacts.
 */
@Configuration(value = "gatewayDynamicExposurePublicationConfiguration", proxyBeanMethods = false)
@ConditionalOnProperty(prefix = GatewayDynamicExposurePublicationConfiguration.PREFIX, name = "enabled", havingValue = "true")
@EnableConfigurationProperties(GatewayDynamicExposurePublicationConfiguration.DynamicProperties.class)
public class GatewayDynamicExposurePublicationConfiguration {

    public static final String PREFIX = "yuheng.admin.cilium.dynamic";
    private static final String PROPERTIES_BEAN =
            PREFIX + "-top.egon.cola.component.yuheng.admin.exposure.config.GatewayDynamicExposurePublicationConfiguration$DynamicProperties";
    private static final String ZERO_SHA256 = "0".repeat(64);

    @Bean("gatewayDynamicExposureBoundary")
    public GatewayDynamicExposureBoundary gatewayDynamicExposureBoundary(
            @Qualifier(PROPERTIES_BEAN) DynamicProperties properties,
            @Value("${" + GatewayHttpRouteCompiler.ROUTE_NAMESPACE_PROPERTY + ":" + GatewayHttpRouteCompiler.DEFAULT_ROUTE_NAMESPACE + "}")
            String configuredRouteNamespace) {
        return GatewayDynamicExposureBoundary.from(properties, configuredRouteNamespace);
    }

    @Bean("gatewayUrlExposurePublicationDomainResolver")
    public PublicationDomainResolver gatewayUrlExposurePublicationDomainResolver(
            @Qualifier("gatewayDynamicExposureBoundary") GatewayDynamicExposureBoundary boundary) {
        BindingVO physical = new BindingVO(
                boundary.gateway().namespace(),
                boundary.gateway().name(),
                boundary.gateway().listenerName()
        );
        return (clusterId, binding) -> boundary.clusterId().equals(clusterId) && physical.equals(binding)
                ? boundary.publicationDomain()
                : null;
    }

    @Bean("gatewayHttpRouteBindingResolver")
    public BindingResolver gatewayHttpRouteBindingResolver(
            @Qualifier("gatewayDynamicExposureBoundary") GatewayDynamicExposureBoundary boundary,
            @Qualifier("gatewayPersistenceContextComponent") GatewayPersistenceContextComponent persistenceContext,
            @Qualifier("mpGatewayGroupRepository") GatewayGroupRepository groups,
            @Qualifier("mpGatewayCatalogRepository") GatewayCatalogRepository catalog,
            @Qualifier("mpGatewayDraftRepository") GatewayDraftRepository draftStore,
            @Qualifier("mpGatewayUrlExposureRepository") GatewayUrlExposureRepository exposures) {
        GatewayRouteDraftMapper routeMapper = new GatewayRouteDraftMapper();
        return (ownerTenantId, gatewayGroupId, routeId, operationId) -> {
            if (ownerTenantId <= 0 || gatewayGroupId <= 0
                    || !Objects.equals(persistenceContext.installationTenantId(), ownerTenantId)
                    || isBlank(routeId) || isBlank(operationId)) {
                return Optional.empty();
            }
            String groupKey = Long.toString(gatewayGroupId);
            GatewayGroupBO group = groups.findByIdAndDeletedFalse(groupKey).orElse(null);
            if (group == null || isBlank(group.getEnv()) || isBlank(group.getNamespace())) {
                return Optional.empty();
            }
            GatewayOperationBO operation = catalog.findOperation(operationId).orElse(null);
            if (operation == null || !"HTTP".equalsIgnoreCase(operation.getProtocol()) || !operation.isExternalAccessible()) {
                return Optional.empty();
            }
            ResolvedBackendTarget backendTarget = boundary.resolveBackend(operation);
            if (backendTarget == null) {
                return Optional.empty();
            }
            ResolvedRouteMatch routeMatch = resolveRouteMatch(ownerTenantId, gatewayGroupId, routeId, exposures, draftStore, routeMapper);
            if (routeMatch == null || !boundary.isHostApproved(routeMatch.host())) {
                return Optional.empty();
            }
            Set<String> approvedPrefixes = routeMatch.matchType() == PathMatchType.PATH_PREFIX
                    && !"/".equals(routeMatch.path())
                    ? Set.of(routeMatch.path())
                    : Set.of();
            BackendReference backend = new BackendReference(
                    boundary.routeNamespace(),
                    backendTarget.serviceName(),
                    "dynamic-svc-" + backendTarget.serviceName(),
                    "dynamic",
                    backendTarget.port(),
                    8080,
                    100,
                    "HTTP_1_1",
                    null,
                    ZERO_SHA256,
                    Set.of("dynamic-ready-endpoint"),
                    true
            );
            String resourceUri = "https://" + routeMatch.host() + "/api";
            AuthorizationBinding authorization = new AuthorizationBinding(
                    GatewayHttpRouteCompiler.AUTHORIZATION_PROFILE,
                    resourceUri,
                    "1",
                    ZERO_SHA256,
                    true,
                    List.of()
            );
            PublicationBinding binding = new PublicationBinding(
                    ownerTenantId,
                    gatewayGroupId,
                    routeId,
                    operationId,
                    group.getEnv(),
                    group.getNamespace(),
                    "dynamic-" + gatewayGroupId + "-" + routeId,
                    1L,
                    boundary.publicationDomain(),
                    boundary.gateway(),
                    boundary.routeNamespace(),
                    Set.of(routeMatch.host()),
                    boundary.approvedMethods(),
                    approvedPrefixes,
                    List.of(backend),
                    authorization
            );
            return Optional.of(binding);
        };
    }

    private static ResolvedRouteMatch resolveRouteMatch(
            long ownerTenantId,
            long gatewayGroupId,
            String routeId,
            GatewayUrlExposureRepository exposures,
            GatewayDraftRepository draftStore,
            GatewayRouteDraftMapper routeMapper) {
        GatewayUrlExposureBO existing = exposures.findOwnedRoute(ownerTenantId, gatewayGroupId, routeId).orElse(null);
        if (existing != null && !isBlank(existing.getHostname()) && !isBlank(existing.getPathValue())) {
            try {
                PathMatchType type = isBlank(existing.getPathMatchType())
                        ? PathMatchType.EXACT
                        : PathMatchType.valueOf(existing.getPathMatchType());
                RouteMatchVO normalized = GatewayHttpRouteCompiler.canonicalMatch(
                        existing.getHostname(),
                        isBlank(existing.getHttpMethod()) ? "GET" : existing.getHttpMethod(),
                        existing.getPathValue(),
                        type.name()
                );
                return new ResolvedRouteMatch(normalized.host(), normalized.path(), normalized.type());
            } catch (RuntimeException invalid) {
                return null;
            }
        }
        for (GatewayRouteDraftBO candidate : draftStore.routes(Long.toString(gatewayGroupId))) {
            if (!routeId.equals(candidate.getRouteId()) || candidate.getContent() == null) {
                continue;
            }
            try {
                Map<String, Object> canonical = routeMapper.canonicalize(candidate.getContent());
                RouteMatchVO normalized = GatewayHttpRouteCompiler.canonicalMatch(
                        stringValue(canonical.get("host")),
                        stringValue(canonical.get("httpMethod")),
                        stringValue(canonical.get("pathPattern")),
                        canonical.get("pathMatchType")
                );
                return new ResolvedRouteMatch(normalized.host(), normalized.path(), normalized.type());
            } catch (RuntimeException invalid) {
                return null;
            }
        }
        return null;
    }

    private static String stringValue(Object raw) {
        return raw instanceof String text ? text : null;
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private record ResolvedRouteMatch(String host, String path, PathMatchType matchType) { }

    public record ResolvedBackendTarget(String serviceName, int port) { }

    public record GatewayDynamicExposureBoundary(
            String clusterId,
            String routeNamespace,
            PublicationDomainVO publicationDomain,
            GatewayReference gateway,
            Set<String> approvedHostPatterns,
            Set<String> approvedMethods,
            Set<String> allowedServiceNamespaces,
            int defaultServicePort,
            Map<String, Integer> servicePorts) {

        static GatewayDynamicExposureBoundary from(DynamicProperties props, String configuredRouteNamespace) {
            String clusterId = requireToken(props.getClusterId(), "clusterId");
            String domainId = requireToken(props.getPublicationDomainId(), "publicationDomainId");
            String topologyVersion = requireToken(props.getTopologyVersion(), "topologyVersion");
            String routeNs = isBlank(props.getRouteNamespace())
                    ? requireToken(configuredRouteNamespace, "routeNamespace")
                    : props.getRouteNamespace().trim();
            if (!routeNs.equals(configuredRouteNamespace)) {
                throw new IllegalStateException("YUHENG_DYNAMIC_PUBLICATION_ROUTE_NAMESPACE_MISMATCH");
            }
            String gwNs = isBlank(props.getGatewayNamespace()) ? routeNs : props.getGatewayNamespace().trim();
            String gwName = requireToken(props.getGatewayName(), "gatewayName");
            String gwUid = requireToken(props.getGatewayUid(), "gatewayUid");
            String listener = requireToken(props.getListenerName(), "listenerName");
            if (props.getApprovedHostnames() == null || props.getApprovedHostnames().isEmpty()) {
                throw new IllegalStateException("YUHENG_DYNAMIC_PUBLICATION_HOSTS_REQUIRED");
            }
            Set<String> hostPatterns = new LinkedHashSet<>();
            for (String pattern : props.getApprovedHostnames()) {
                if (!isBlank(pattern)) {
                    hostPatterns.add(pattern.trim().toLowerCase(Locale.ROOT));
                }
            }
            if (hostPatterns.isEmpty()) {
                throw new IllegalStateException("YUHENG_DYNAMIC_PUBLICATION_HOSTS_REQUIRED");
            }
            Set<String> methods = new LinkedHashSet<>();
            if (props.getApprovedMethods() != null) {
                for (String method : props.getApprovedMethods()) {
                    if (!isBlank(method)) {
                        methods.add(method.trim().toUpperCase(Locale.ROOT));
                    }
                }
            }
            if (methods.isEmpty()) {
                methods.addAll(List.of("GET", "HEAD", "POST", "PUT", "DELETE", "PATCH", "OPTIONS"));
            }
            Set<String> allowedNs = new LinkedHashSet<>();
            if (props.getAllowedServiceNamespaces() != null) {
                for (String ns : props.getAllowedServiceNamespaces()) {
                    if (!isBlank(ns)) {
                        allowedNs.add(ns.trim());
                    }
                }
            }
            if (allowedNs.isEmpty()) {
                allowedNs.add(routeNs);
            }
            if (!allowedNs.contains(routeNs)) {
                throw new IllegalStateException("YUHENG_DYNAMIC_PUBLICATION_SERVICE_NAMESPACE_INVALID");
            }
            int defaultPort = props.getDefaultServicePort();
            if (!GatewayHttpRouteCompiler.isApprovedHttpBackendPort(defaultPort)) {
                throw new IllegalStateException("YUHENG_DYNAMIC_PUBLICATION_PORT_INVALID");
            }
            Map<String, Integer> portOverrides = new LinkedHashMap<>();
            if (props.getServicePorts() != null) {
                props.getServicePorts().forEach((svc, port) -> {
                    if (!isBlank(svc) && port != null && GatewayHttpRouteCompiler.isApprovedHttpBackendPort(port)) {
                        portOverrides.put(svc.trim().toLowerCase(Locale.ROOT), port);
                    }
                });
            }
            PublicationDomainVO domain = new PublicationDomainVO(
                    clusterId,
                    domainId,
                    topologyVersion,
                    List.of(new BindingVO(gwNs, gwName, listener)),
                    true
            );
            GatewayReference gateway = new GatewayReference(gwNs, gwName, gwUid, listener, true, true);
            return new GatewayDynamicExposureBoundary(
                    clusterId,
                    routeNs,
                    domain,
                    gateway,
                    Set.copyOf(hostPatterns),
                    Set.copyOf(methods),
                    Set.copyOf(allowedNs),
                    defaultPort,
                    Map.copyOf(portOverrides)
            );
        }

        public AccessScope accessScope() {
            return new AccessScope(
                    clusterId,
                    routeNamespace,
                    Set.of(new GatewayKey(gateway.namespace(), gateway.name(), gateway.listenerName())),
                    Set.of(),
                    Set.of(),
                    allowedServiceNamespaces
            );
        }

        public boolean isHostApproved(String host) {
            if (isBlank(host)) {
                return false;
            }
            String normalized = host.trim().toLowerCase(Locale.ROOT);
            for (String pattern : approvedHostPatterns) {
                if (pattern.equals(normalized)) {
                    return true;
                }
                if (pattern.startsWith("*.") && normalized.endsWith(pattern.substring(1))
                        && normalized.length() > pattern.length() - 1) {
                    return true;
                }
            }
            return false;
        }

        public ResolvedBackendTarget resolveBackend(GatewayOperationBO operation) {
            Map<String, Object> identity = operation.getProviderServiceIdentity();
            if (identity == null) {
                return null;
            }
            Object rawService = identity.get("serviceName");
            if (!(rawService instanceof String text) || isBlank(text)) {
                return null;
            }
            String trimmed = text.trim().toLowerCase(Locale.ROOT);
            String serviceName = trimmed;
            Integer explicitPort = null;
            int colon = trimmed.indexOf(':');
            if (colon > 0 && colon < trimmed.length() - 1) {
                serviceName = trimmed.substring(0, colon);
                try {
                    explicitPort = Integer.parseInt(trimmed.substring(colon + 1));
                } catch (NumberFormatException badPort) {
                    return null;
                }
            }
            if (explicitPort == null && identity.get("port") instanceof Number num) {
                explicitPort = num.intValue();
            }
            if (!serviceName.matches("[a-z0-9](?:[-a-z0-9]{0,61}[a-z0-9])?")) {
                return null;
            }
            int port = explicitPort != null
                    ? explicitPort
                    : servicePorts.getOrDefault(serviceName, defaultServicePort);
            if (!GatewayHttpRouteCompiler.isApprovedHttpBackendPort(port)) {
                return null;
            }
            return new ResolvedBackendTarget(serviceName, port);
        }

        private static String requireToken(String value, String field) {
            if (isBlank(value)) {
                throw new IllegalStateException("YUHENG_DYNAMIC_PUBLICATION_MISSING_" + field.toUpperCase(Locale.ROOT));
            }
            return value.trim();
        }
    }

    @Data
    @ConfigurationProperties(prefix = PREFIX, ignoreUnknownFields = false)
    public static class DynamicProperties {
        private boolean enabled;
        private String clusterId = "pve-test";
        private String publicationDomainId = "ziwei-test-tenant-entry";
        private String topologyVersion = "ziwei-test-dynamic-v1";
        private String routeNamespace;
        private String gatewayNamespace;
        private String gatewayName = "stellar-test-gw";
        private String gatewayUid;
        private String listenerName = "tenant-entry-https";
        private List<String> approvedHostnames = List.of("*.stellar.k8s.internal.egon.top");
        private List<String> approvedMethods = List.of("GET", "HEAD", "POST", "PUT", "DELETE", "PATCH", "OPTIONS");
        private List<String> allowedServiceNamespaces = List.of();
        private int defaultServicePort = 8080;
        private Map<String, Integer> servicePorts = new LinkedHashMap<>();
    }

    @SuppressWarnings("unused")
    private static boolean nonNullNode(JsonNode node) {
        return node != null && !node.isNull();
    }
}
