package top.egon.cola.component.yuheng.admin.tenantingress.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import top.egon.cola.component.common.core.validation.ValidationUtils;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayKubernetesClient.GatewayKey;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayKubernetesClient.ServiceKey;
import top.egon.cola.platform.tianquan.shoubing.starter.ingress.TenantIngressFormats;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public final class TenantIngressRouteRenderer {
    public static final String MANAGED_BY_LABEL = "app.kubernetes.io/managed-by";
    public static final String MANAGER = "yuheng-tenant-ingress";
    public static final String ENVIRONMENT_LABEL = "stellar.io/tenant-entry-environment";
    public static final String BINDING_LABEL = "stellar.io/tenant-entry-binding";
    public static final String IDENTITY_LABEL = "stellar.io/tenant-entry-identity";
    public static final String REVISION_ANNOTATION = "stellar.io/tenant-entry-revision";
    public static final String FENCE_ANNOTATION = "stellar.io/tenant-entry-fence";
    public static final String DIGEST_ANNOTATION = "stellar.io/tenant-entry-digest";
    public static final String HOST_SUFFIX = ".stellar.k8s.internal.egon.top";
    public static final String GATEWAY_GROUP = "gateway.networking.k8s.io";
    public static final int LEASE_PORT = 18128;
    public static final List<String> ROUTE_SUFFIXES = List.of("entry", "portal", "jianshen", "yuheng", "tianshu", "auth");
    private static final Map<String, String> CHILD_APPS = Map.of("jianshen", "tianquan-jianshen", "yuheng", "yuheng", "tianshu", "tianshu");
    private static final Set<String> WEB_APPS = Set.of("portal", "tianquan-jianshen", "yuheng", "tianshu");
    private static final Set<String> BACKEND_NAMESPACES = Set.of("stellar-web-test", "stellar-platform-test",
            "stellar-permission-test", "stellar-apps-test");
    static final GatewayKey GATEWAY = new GatewayKey("stellar-web-test", "stellar-test-gw", "tenant-entry-https");
    private static final String TEMPLATE = "/tenant-ingress/httproute.template.yaml";
    private static final String TEMPLATE_CHECKSUM = "/tenant-ingress/httproute.template.sha256";
    private static final String SEED = "render-seed";
    private static final int MAX_TEMPLATE_BYTES = 64 * 1024;

    @NonNull @Qualifier("jacksonObjectMapper") private final ObjectMapper json;
    @NonNull @Qualifier("egonColaValidationUtils") private final ValidationUtils validation;
    @NonNull private final String routeNamespace;
    private volatile Map<String, ObjectNode> templates;

    public String routeNamespace() {
        if (!validNamespace(routeNamespace)) {
            throw new IllegalStateException("TENANT_INGRESS_ROUTE_NAMESPACE_INVALID");
        }
        return routeNamespace;
    }

    public GatewayKey gateway() { return GATEWAY; }

    public Set<ServiceKey> allowedServices() {
        return fixedTemplates().values().stream().flatMap(route -> backends(route.path("spec")).stream())
                .map(backend -> new ServiceKey(backend.namespace(), backend.name())).collect(Collectors.toUnmodifiableSet());
    }

    public static boolean validNamespace(String value) {
        return value != null && value.length() <= 63 && value.matches("stellar-tenant-entry-[a-z0-9](?:[a-z0-9-]*[a-z0-9])?")
                && !BACKEND_NAMESPACES.contains(value);
    }

    public RenderedReleaseBO render(ReleaseBO release) {
        if (release == null || !validation.isValid(release, Rendering.class)) throw invalidRelease();
        String host = release.bindingCode() + HOST_SUFFIX;
        if (!TenantIngressFormats.appHost(host) || !WEB_APPS.containsAll(release.applications())
                || release.enabled() && (release.identityTenantId() == null || release.digest() == null
                    || !release.applications().contains("portal"))
                || !release.enabled() && !release.applications().isEmpty()) {
            throw invalidRelease();
        }
        if (release.identityTenantId() != null) {
            try { Long.parseLong(release.identityTenantId()); }
            catch (NumberFormatException overflow) { throw invalidRelease(); }
        }
        String namespace = routeNamespace();
        if (!release.enabled()) return new RenderedReleaseBO(release, namespace, Map.of(), Set.of(), Set.of());

        Map<String, RouteArtifactBO> routes = new LinkedHashMap<>();
        Set<BackendBO> backends = new LinkedHashSet<>();
        for (String suffix : ROUTE_SUFFIXES) {
            String child = CHILD_APPS.get(suffix);
            if (child != null && !release.applications().contains(child)) continue;
            ObjectNode route = buildRoute(fixedTemplates().get(suffix), suffix, release, namespace, host);
            backends.addAll(backends(route.path("spec")));
            routes.put(suffix, new FixedRouteArtifactBO(suffix, release, route));
        }
        Set<BackendBO> leaseBackends = backends.stream().filter(backend -> backend.port() == LEASE_PORT)
                .collect(Collectors.toUnmodifiableSet());
        return new RenderedReleaseBO(release, namespace, routes, backends, leaseBackends);
    }

    private ObjectNode buildRoute(ObjectNode frozen, String suffix, ReleaseBO release, String namespace, String host) {
        ObjectNode route = frozen.deepCopy();
        var metadata = route.withObject("/metadata").put("name", release.bindingCode() + "-" + suffix).put("namespace", namespace);
        metadata.putObject("labels").put(MANAGED_BY_LABEL, MANAGER).put(ENVIRONMENT_LABEL, release.environment())
                .put(BINDING_LABEL, release.bindingCode()).put(IDENTITY_LABEL, release.identityTenantId());
        metadata.putObject("annotations").put(REVISION_ANNOTATION, Long.toString(release.revision()))
                .put(FENCE_ANNOTATION, Long.toString(release.fence())).put(DIGEST_ANNOTATION, release.digest());
        ObjectNode spec = route.withObject("/spec");
        spec.putArray("hostnames").add("auth".equals(suffix) ? "auth-" + host : host);
        var rules = spec.putArray("rules");
        for (JsonNode rule : frozen.at("/spec/rules")) {
            String popup = popupApp(rule);
            if (popup != null && !release.applications().contains(popup)) continue;
            ObjectNode copy = rule.deepCopy();
            for (JsonNode filter : copy.path("filters")) {
                if ("RequestHeaderModifier".equals(filter.path("type").asText())) {
                    for (JsonNode header : filter.at("/requestHeaderModifier/set")) {
                        switch (header.path("name").asText()) {
                            case "X-Stellar-Tenant-Id" -> ((ObjectNode) header).put("value", release.identityTenantId());
                            case "X-Stellar-Entry-Revision" -> ((ObjectNode) header).put("value", Long.toString(release.revision()));
                            default -> { /* The app identity is fixed in the approved template. */ }
                        }
                    }
                }
            }
            rules.add(copy);
        }
        return route;
    }

    private static String popupApp(JsonNode rule) {
        String path = rule.at("/matches/0/path/value").asText();
        for (String child : CHILD_APPS.values()) {
            String popup = "/auth/oidc/child-popup/" + child + "/";
            if (path.startsWith(popup) || path.startsWith("/portal" + popup)) return child;
        }
        return null;
    }

    private Map<String, ObjectNode> fixedTemplates() {
        var loaded = templates;
        if (loaded != null) return loaded;
        synchronized (this) {
            if (templates == null) templates = readTemplates();
            return templates;
        }
    }

    private Map<String, ObjectNode> readTemplates() {
        try (var stream = TenantIngressRouteRenderer.class.getResourceAsStream(TEMPLATE);
             var checksum = TenantIngressRouteRenderer.class.getResourceAsStream(TEMPLATE_CHECKSUM)) {
            if (stream == null || checksum == null) throw new IllegalArgumentException();
            byte[] bytes = stream.readNBytes(MAX_TEMPLATE_BYTES + 1);
            String expected = new String(checksum.readNBytes(66), StandardCharsets.US_ASCII);
            if (bytes.length > MAX_TEMPLATE_BYTES || !expected.matches("[0-9a-f]{64}\\n")
                    || !expected.substring(0, 64).equals(sha256(bytes))) throw new IllegalArgumentException();
            String source = new String(bytes, StandardCharsets.UTF_8)
                    .replace("${TENANT_CODE}", SEED).replace("${TENANT_ID}", "1").replace("${REVISION}", "1");
            var options = new LoaderOptions();
            options.setAllowDuplicateKeys(false);
            options.setMaxAliasesForCollections(64);
            options.setCodePointLimit(MAX_TEMPLATE_BYTES);
            Map<String, ObjectNode> bySuffix = new LinkedHashMap<>();
            for (Object document : new Yaml(new SafeConstructor(options)).loadAll(source)) {
                ObjectNode route = json.valueToTree(document);
                String name = route.at("/metadata/name").asText();
                if (!name.startsWith(SEED + "-") || !"HTTPRoute".equals(route.path("kind").asText())
                        || !(GATEWAY_GROUP + "/v1").equals(route.path("apiVersion").asText())) throw new IllegalArgumentException();
                String suffix = name.substring(SEED.length() + 1);
                if (!ROUTE_SUFFIXES.contains(suffix) || bySuffix.putIfAbsent(suffix, route) != null) throw new IllegalArgumentException();
                route.set("spec", canonicalSpec(route.path("spec")));
            }
            if (!bySuffix.keySet().equals(Set.copyOf(ROUTE_SUFFIXES))) throw new IllegalArgumentException();
            return Collections.unmodifiableMap(bySuffix);
        } catch (IOException | RuntimeException invalid) {
            log.warn("TENANT_INGRESS_ROUTE_TEMPLATE_INVALID");
            throw new IllegalStateException("TENANT_INGRESS_ROUTE_TEMPLATE_INVALID");
        }
    }

    /** Normalize only fields explicitly defaulted in the pinned Gateway API CRD. */
    public static ObjectNode canonicalSpec(JsonNode value) {
        if (value == null || !value.isObject()) throw new IllegalArgumentException("TENANT_INGRESS_ROUTE_SPEC_INVALID");
        ObjectNode spec = value.deepCopy();
        for (JsonNode parent : spec.path("parentRefs")) {
            defaultText((ObjectNode) parent, "group", GATEWAY_GROUP);
            defaultText((ObjectNode) parent, "kind", "Gateway");
        }
        for (JsonNode rule : spec.path("rules")) {
            for (JsonNode backend : rule.path("backendRefs")) {
                var ref = (ObjectNode) backend;
                defaultText(ref, "group", "");
                defaultText(ref, "kind", "Service");
                if (!ref.has("weight")) ref.put("weight", 1);
            }
        }
        return spec;
    }

    private static void defaultText(ObjectNode node, String key, String value) {
        if (!node.has(key)) node.put(key, value);
    }

    private static Set<BackendBO> backends(JsonNode spec) {
        Set<BackendBO> result = new LinkedHashSet<>();
        for (JsonNode rule : spec.path("rules")) {
            for (JsonNode ref : rule.path("backendRefs")) {
                result.add(new BackendBO(ref.path("namespace").textValue(), ref.path("name").textValue(), ref.path("port").intValue()));
            }
        }
        return result;
    }

    static String sha256(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private static IllegalArgumentException invalidRelease() { return new IllegalArgumentException("TENANT_INGRESS_ROUTE_RELEASE_INVALID"); }

    private interface Rendering { }

    public record ReleaseBO(
            @Pattern(regexp = "[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?", groups = Rendering.class)
            @NotBlank(groups = Rendering.class) String environment,
            @Size(min = 3, max = 32, groups = Rendering.class) @NotBlank(groups = Rendering.class) String bindingCode,
            @Pattern(regexp = "[1-9][0-9]{0,18}", groups = Rendering.class) String identityTenantId,
            @Positive(groups = Rendering.class) long revision,
            @Positive(groups = Rendering.class) long fence,
            @Pattern(regexp = "[0-9a-f]{64}", groups = Rendering.class) String digest,
            boolean enabled,
            @NotNull(groups = Rendering.class) @Size(max = 4, groups = Rendering.class)
            Set<@NotBlank(groups = Rendering.class) String> applications) {
        public ReleaseBO {
            if (applications != null) applications = Collections.unmodifiableSet(new LinkedHashSet<>(applications));
        }
    }

    public record BackendBO(String namespace, String name, int port) { }

    public record RenderedReleaseBO(ReleaseBO release, String routeNamespace, Map<String, RouteArtifactBO> routes,
            Set<BackendBO> backendServices, Set<BackendBO> leaseServices) {
        public RenderedReleaseBO {
            routes = Collections.unmodifiableMap(new LinkedHashMap<>(routes));
            backendServices = Set.copyOf(backendServices);
            leaseServices = Set.copyOf(leaseServices);
        }
    }

    /** Opaque capability accepted by the tenant-only writer. Only the fixed renderer can construct it. */
    public sealed interface RouteArtifactBO permits FixedRouteArtifactBO {
        String suffix();
        ReleaseBO release();
        ObjectNode document();
    }

    private record FixedRouteArtifactBO(String suffix, ReleaseBO release, ObjectNode document) implements RouteArtifactBO {
        private FixedRouteArtifactBO { document = document.deepCopy(); }
        @Override public ObjectNode document() { return document.deepCopy(); }
    }
}
