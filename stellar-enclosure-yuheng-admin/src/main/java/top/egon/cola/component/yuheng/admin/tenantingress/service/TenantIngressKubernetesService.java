package top.egon.cola.component.yuheng.admin.tenantingress.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayKubernetesClient;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayKubernetesClient.Failure;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayKubernetesClient.Kind;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayKubernetesClient.TenantRouteSnapshotBO;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayHttpRouteCompiler;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressRouteRenderer.ReleaseBO;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressRouteRenderer.RenderedReleaseBO;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressRouteRenderer.RouteArtifactBO;
import top.egon.cola.platform.tianquan.shoubing.starter.ingress.TenantIngressFormats;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import static top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressRouteRenderer.GATEWAY;
import static top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressRouteRenderer.GATEWAY_GROUP;
import static top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressRouteRenderer.HOST_SUFFIX;
import static top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressRouteRenderer.ROUTE_SUFFIXES;
import static top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressRouteRenderer.canonicalSpec;

/** Reconciles fixed slots. An observation is Kubernetes evidence, never a publication or probe receipt. */
@Slf4j
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public final class TenantIngressKubernetesService {
    private static final String CONFLICT = "TENANT_INGRESS_ROUTE_OWNERSHIP_CONFLICT";
    private static final String INVALID_OBSERVATION = "TENANT_INGRESS_ROUTE_OBSERVATION_INVALID";
    private static final String ROUTE_PENDING = "TENANT_INGRESS_ROUTE_PENDING";
    private static final String REVISION_HEADER = "X-Stellar-Entry-Revision";
    @NonNull @Qualifier("tenantIngressGatewayKubernetesClient") private final GatewayKubernetesClient kubernetes;

    public RouteObservationBO observe(RenderedReleaseBO release) {
        Objects.requireNonNull(release, "release");
        final List<JsonNode> listed;
        try { listed = kubernetes.listTenantIngressRoutes().items(); }
        catch (Failure unavailable) { return unavailable(transportCode(unavailable)); }
        try { return inspect(release, listed); }
        catch (Failure invalid) {
            return unavailable(invalid.kind() == Kind.CONFLICT ? CONFLICT : INVALID_OBSERVATION);
        } catch (IllegalArgumentException | ClassCastException invalid) {
            return unavailable(INVALID_OBSERVATION);
        }
    }

    public RouteObservationBO reconcile(RenderedReleaseBO release, Supplier<RoutePermitBO> currentAuthority) {
        Objects.requireNonNull(currentAuthority, "currentAuthority");
        RouteObservationBO initial = observe(release);
        if (initial.converged() || !ROUTE_PENDING.equals(initial.reasonCode())) return initial;
        ReleaseBO key = release.release();
        String waiting = null;
        try {
            for (String suffix : ROUTE_SUFFIXES) {
                RouteArtifactBO expected = release.routes().get(suffix);
                var seen = read(key, suffix);
                if (expected == null ? seen.isEmpty() : seen.isPresent() && exact(seen.get(), expected)) continue;
                var reason = permission(currentAuthority, key, expected == null);
                if (reason != null) {
                    if ("TENANT_INGRESS_ROUTE_AUTHORITY_CHANGED".equals(reason)) throw new ReconcilePause(reason);
                    waiting = reason;
                    continue;
                }
                if (expected != null) apply(key, suffix, expected, seen, currentAuthority);
                else withdraw(key, seen.orElseThrow(), currentAuthority);
            }
        } catch (ReconcilePause pause) {
            waiting = pause.code;
        } catch (Failure rejected) {
            waiting = transportCode(rejected);
        } catch (IllegalArgumentException | ClassCastException invalid) {
            waiting = INVALID_OBSERVATION;
        }
        RouteObservationBO result = observe(release);
        if (waiting != null && ROUTE_PENDING.equals(result.reasonCode())) {
            log.debug("Tenant route reconciliation requires another observation. code={}", waiting);
            return new RouteObservationBO(false, waiting, result.referencedRevisions(), result.routes());
        }
        return result;
    }

    private void apply(ReleaseBO release, String suffix, RouteArtifactBO expected,
            Optional<TenantRouteSnapshotBO> observed, Supplier<RoutePermitBO> currentAuthority) {
        var existing = observed.orElse(null);
        if (existing == null) {
            try { kubernetes.createInertTenantIngressRoute(expected); }
            catch (Failure uncertain) { if (!mayHaveApplied(uncertain)) throw uncertain; }
            existing = read(release, suffix).orElseThrow(() -> new ReconcilePause("TENANT_INGRESS_ROUTE_CREATE_UNCONFIRMED"));
            requirePermit(currentAuthority, release, false);
        }
        if (exact(existing, expected)) return;
        try { kubernetes.patchTenantIngressRoute(existing, release, expected); }
        catch (Failure uncertain) {
            if (!mayHaveApplied(uncertain)) throw uncertain;
            if (read(release, suffix).filter(route -> exact(route, expected)).isEmpty()) {
                throw new ReconcilePause("TENANT_INGRESS_ROUTE_PATCH_UNCONFIRMED");
            }
        }
    }

    private void withdraw(ReleaseBO release, TenantRouteSnapshotBO observed, Supplier<RoutePermitBO> currentAuthority) {
        var detached = observed;
        if (hasParent(observed.document())) {
            try { kubernetes.patchTenantIngressRoute(observed, release, null); }
            catch (Failure uncertain) { if (!mayHaveApplied(uncertain)) throw uncertain; }
            var afterPatch = read(release, observed.suffix());
            if (afterPatch.isEmpty()) return;
            detached = afterPatch.get();
            if (hasParent(detached.document())) throw new ReconcilePause("TENANT_INGRESS_ROUTE_DETACH_UNCONFIRMED");
            requirePermit(currentAuthority, release, true);
        }
        try { kubernetes.deleteTenantIngressRoute(detached, release); }
        catch (Failure uncertain) {
            if (!mayHaveApplied(uncertain)) throw uncertain;
            if (read(release, detached.suffix()).isPresent()) throw new ReconcilePause("TENANT_INGRESS_ROUTE_DELETE_UNCONFIRMED");
        }
    }

    private Optional<TenantRouteSnapshotBO> read(ReleaseBO release, String suffix) {
        return kubernetes.getTenantIngressRoute(release.bindingCode(), suffix);
    }

    private static boolean mayHaveApplied(Failure failure) {
        return Set.of(Kind.CONFLICT, Kind.GONE, Kind.NOT_FOUND, Kind.THROTTLED, Kind.UNAVAILABLE, Kind.INVALID_RESPONSE)
                .contains(failure.kind());
    }

    private static String permission(Supplier<RoutePermitBO> authority, ReleaseBO expected, boolean withdraw) {
        final RoutePermitBO permit;
        try { permit = authority.get(); }
        catch (RuntimeException unavailable) { return "TENANT_INGRESS_ROUTE_AUTHORITY_UNAVAILABLE"; }
        if (permit == null || !expected.equals(permit.release())) return "TENANT_INGRESS_ROUTE_AUTHORITY_CHANGED";
        if (withdraw ? permit.withdrawAllowed() : permit.attachAllowed()) return null;
        return withdraw ? "TENANT_INGRESS_ROUTE_DRAIN_PENDING" : "TENANT_INGRESS_ROUTE_ACK_PENDING";
    }

    private static void requirePermit(Supplier<RoutePermitBO> authority, ReleaseBO expected, boolean withdraw) {
        var reason = permission(authority, expected, withdraw);
        if (reason != null) throw new ReconcilePause(reason);
    }

    private RouteObservationBO inspect(RenderedReleaseBO release, List<JsonNode> listed) {
        String binding = release.release().bindingCode();
        Map<String, String> suffixByName = new HashMap<>();
        for (String suffix : ROUTE_SUFFIXES) suffixByName.put(name(binding, suffix), suffix);
        Map<String, TenantRouteSnapshotBO> found = new HashMap<>();
        boolean foreign = false;
        for (JsonNode object : listed) {
            String suffix = suffixByName.get(object.at("/metadata/name").asText());
            if (suffix == null) {
                if (mayShadow(object, release.routeNamespace(), binding + HOST_SUFFIX)) foreign = true;
                continue;
            }
            var route = kubernetes.inspectTenantIngressRoute(binding, suffix, (ObjectNode) object);
            if (found.putIfAbsent(suffix, route) != null) throw new IllegalArgumentException(INVALID_OBSERVATION);
        }

        var evidence = new ArrayList<RouteEvidenceBO>(ROUTE_SUFFIXES.size());
        var references = new HashSet<Long>();
        boolean ready = !foreign;
        for (String suffix : ROUTE_SUFFIXES) {
            var current = found.get(suffix);
            RouteArtifactBO expected = release.routes().get(suffix);
            if (current == null) {
                evidence.add(RouteEvidenceBO.absent(name(binding, suffix)));
                ready &= expected == null;
                continue;
            }
            var document = current.document();
            boolean specMatches = expected != null && exact(current, expected);
            boolean hasParent = hasParent(document);
            boolean attached = isAttached(document, release.routeNamespace());
            if (hasParent && !attached) foreign = true;
            if (attached) references.addAll(references(document));
            var conditions = currentConditions(document, release.routeNamespace(), current.metadataGeneration());
            evidence.add(new RouteEvidenceBO(name(binding, suffix), true, current.uid(), current.revision(), current.fence(),
                    current.digest(), current.resourceVersion(), current.metadataGeneration(), conditions.acceptedGeneration(),
                    conditions.resolvedGeneration(), specMatches, attached, conditions.accepted(), conditions.resolved()));
            ready &= expected != null && specMatches && conditions.accepted() && conditions.resolved();
        }
        return new RouteObservationBO(ready && !foreign, foreign ? CONFLICT : ready ? null : ROUTE_PENDING, references, evidence);
    }

    private static boolean exact(TenantRouteSnapshotBO route, RouteArtifactBO expected) {
        ReleaseBO release = expected.release();
        return route.revision() == release.revision() && route.fence() == release.fence()
                && route.digest().equals(release.digest()) && route.identityTenantId().equals(release.identityTenantId())
                && canonicalSpec(route.document().path("spec")).equals(canonicalSpec(expected.document().path("spec")));
    }

    private static boolean hasParent(JsonNode document) {
        JsonNode parents = document.at("/spec/parentRefs");
        if (parents.isMissingNode()) return false;
        if (!parents.isArray()) throw new IllegalArgumentException(INVALID_OBSERVATION);
        return !parents.isEmpty();
    }

    private static boolean isAttached(JsonNode document, String namespace) {
        JsonNode parents = document.at("/spec/parentRefs");
        return parents.isArray() && parents.size() == 1 && approvedParent(parents.get(0), namespace, true);
    }

    private static boolean mayShadow(JsonNode document, String namespace, String host) {
        boolean parent = false;
        for (JsonNode ref : document.at("/spec/parentRefs")) {
            parent |= approvedParent(ref, namespace, false);
        }
        if (!parent) return false;
        JsonNode hosts = document.at("/spec/hostnames");
        if (hosts.isMissingNode() || hosts.isArray() && hosts.isEmpty()) return true;
        if (!hosts.isArray()) throw new IllegalArgumentException(INVALID_OBSERVATION);
        for (JsonNode item : hosts) {
            String value = item.asText();
            if (value.equals(host) || value.equals("auth-" + host)
                    || value.startsWith("*.") && host.endsWith(value.substring(1))) return true;
        }
        return false;
    }

    private static boolean approvedParent(JsonNode ref, String namespace, boolean exactSection) {
        var section = ref.path("sectionName");
        var port = ref.path("port");
        return GATEWAY_GROUP.equals(ref.path("group").asText(GATEWAY_GROUP)) && "Gateway".equals(ref.path("kind").asText("Gateway"))
                && GATEWAY.namespace().equals(ref.path("namespace").asText(namespace)) && GATEWAY.name().equals(ref.path("name").asText())
                && (GATEWAY.listenerName().equals(section.asText()) || !exactSection && section.isMissingNode())
                && (port.isMissingNode() || !exactSection && port.isIntegralNumber() && port.intValue() == 443);
    }

    private static Set<Long> references(JsonNode document) {
        Set<Long> revisions = new HashSet<>();
        for (JsonNode rule : document.at("/spec/rules")) {
            for (JsonNode filter : rule.path("filters")) {
                if (!"RequestHeaderModifier".equals(filter.path("type").asText())) continue;
                for (JsonNode header : filter.at("/requestHeaderModifier/set")) {
                    if (REVISION_HEADER.equalsIgnoreCase(header.path("name").asText())) {
                        revisions.add(TenantIngressFormats.positiveLong(header.path("value").textValue()));
                    }
                }
            }
        }
        return revisions;
    }

    private static RouteConditionsBO currentConditions(JsonNode document, String namespace, long generation) {
        JsonNode selected = null;
        for (JsonNode parent : document.at("/status/parents")) {
            if (GatewayHttpRouteCompiler.CONTROLLER_NAME.equals(parent.path("controllerName").asText())
                    && approvedParent(parent.path("parentRef"), namespace, true)) {
                if (selected != null) throw new IllegalArgumentException(INVALID_OBSERVATION);
                selected = parent;
            }
        }
        var accepted = condition(selected, "Accepted");
        var resolved = condition(selected, "ResolvedRefs");
        return new RouteConditionsBO(generation(accepted), generation(resolved), atGeneration(accepted, generation), atGeneration(resolved, generation));
    }

    private static JsonNode condition(JsonNode parent, String type) {
        JsonNode selected = null;
        if (parent != null) for (JsonNode current : parent.path("conditions")) {
            if (type.equals(current.path("type").asText())) {
                if (selected != null) throw new IllegalArgumentException(INVALID_OBSERVATION);
                selected = current;
            }
        }
        return selected;
    }

    private static Long generation(JsonNode condition) {
        if (condition == null) return null;
        JsonNode observed = condition.path("observedGeneration");
        return observed.isIntegralNumber() && observed.canConvertToLong() && observed.longValue() > 0 ? observed.longValue() : null;
    }

    private static boolean atGeneration(JsonNode condition, long generation) {
        return condition != null && "True".equals(condition.path("status").asText()) && Objects.equals(generation(condition), generation);
    }

    private static String name(String code, String suffix) { return code + "-" + suffix; }

    private static String transportCode(Failure failure) { return "TENANT_INGRESS_ROUTE_KUBERNETES_" + failure.kind().name(); }

    private static RouteObservationBO unavailable(String code) {
        return new RouteObservationBO(false, code, Set.of(), List.of());
    }

    public record RoutePermitBO(ReleaseBO release, boolean attachAllowed, boolean withdrawAllowed) { }

    public record RouteObservationBO(boolean converged, String reasonCode, Set<Long> referencedRevisions,
            List<RouteEvidenceBO> routes) {
        public RouteObservationBO {
            referencedRevisions = Set.copyOf(referencedRevisions);
            routes = List.copyOf(routes);
        }
    }

    public record RouteEvidenceBO(String name, boolean present, String uid, Long revision, Long fence, String digest,
            String resourceVersion, Long generation, Long acceptedObservedGeneration, Long resolvedRefsObservedGeneration,
            boolean exactSpec, boolean attached, boolean accepted, boolean resolvedRefs) {
        private static RouteEvidenceBO absent(String name) {
            return new RouteEvidenceBO(name, false, null, null, null, null, null, null, null, null, false, false, false, false);
        }

        public Long observedGeneration() {
            return Objects.equals(acceptedObservedGeneration, resolvedRefsObservedGeneration) ? acceptedObservedGeneration : null;
        }
    }

    private record RouteConditionsBO(Long acceptedGeneration, Long resolvedGeneration, boolean accepted, boolean resolved) { }

    private static final class ReconcilePause extends RuntimeException {
        private final String code;
        private ReconcilePause(String code) { this.code = code; }
    }
}
