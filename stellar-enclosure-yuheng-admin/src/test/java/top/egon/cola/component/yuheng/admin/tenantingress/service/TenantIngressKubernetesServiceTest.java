package top.egon.cola.component.yuheng.admin.tenantingress.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import top.egon.cola.component.common.core.validation.ValidationUtils;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayKubernetesClient;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayKubernetesClient.ListSnapshot;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayKubernetesClient.TenantRouteSnapshotBO;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressKubernetesService.RoutePermitBO;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressRouteRenderer.ReleaseBO;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressRouteRenderer.RouteArtifactBO;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressRouteRenderer.*;

class TenantIngressKubernetesServiceTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ValidatorFactory VALIDATOR = Validation.buildDefaultValidatorFactory();
    private static final String NAMESPACE = "stellar-tenant-entry-fixture";
    private static final ReleaseBO R9 = new ReleaseBO("test", "test1", "29", 9, 4, "1".repeat(64), true, Set.of("portal"));
    private static final ReleaseBO R10_DISABLED = new ReleaseBO("test", "test1", null, 10, 5, null, false, Set.of());

    @AfterAll static void stopValidator() { VALIDATOR.close(); }

    @Test void allStableSlotsRequireExactSpecAndCurrentControllerConditions() {
        var fixture = new FixtureBO();
        var target = fixture.renderer.render(R9);
        fixture.routes.put("entry", attached(target.routes().get("entry"), 1, 1));
        var partial = fixture.service.observe(target);
        assertThat(partial.converged()).isFalse();
        assertThat(partial.routes()).hasSize(6);
        assertThat(partial.referencedRevisions()).containsExactly(9L);

        fixture.routes.put("portal", attached(target.routes().get("portal"), 2, 1));
        fixture.routes.put("auth", attached(target.routes().get("auth"), 3, 3));
        assertThat(fixture.service.observe(target).converged()).isFalse();
        var portal = attached(target.routes().get("portal"), 2, 2);
        fixture.routes.put("portal", portal);
        assertThat(fixture.service.observe(target).converged()).isTrue();
        portal.withObject("/spec").putArray("rules");
        assertThat(fixture.service.observe(target).converged()).isFalse();
    }

    @Test void withdrawalWaitsForAuthorityPermitBeforeDetachAndDelete() {
        var fixture = new FixtureBO();
        fixture.renderer.render(R9).routes().forEach((suffix, route) -> fixture.routes.put(suffix, attached(route, 1, 1)));
        var target = fixture.renderer.render(R10_DISABLED);
        assertThat(fixture.service.reconcile(target, () -> new RoutePermitBO(R10_DISABLED, false, false)).converged()).isFalse();
        assertThat(fixture.actions).isEmpty();
        assertThat(fixture.service.reconcile(target, () -> new RoutePermitBO(R10_DISABLED, false, true)).converged()).isTrue();
        assertThat(fixture.actions).containsExactlyInAnyOrder("detach-entry", "delete-entry", "detach-portal", "delete-portal",
                "detach-auth", "delete-auth");
        assertThat(fixture.routes).isEmpty();
    }

    @Test void lateCreateCanOnlyLeaveInertRouteAfterHigherAuthorityTakesEffect() {
        var fixture = new FixtureBO();
        var current = new AtomicReference<>(R9);
        fixture.afterCreate = () -> current.set(R10_DISABLED);
        var stale = fixture.service.reconcile(fixture.renderer.render(R9), () -> new RoutePermitBO(current.get(), true, false));
        assertThat(stale.converged()).isFalse();
        assertThat(fixture.actions).containsExactly("create-entry");
        assertThat(fixture.routes.get("entry").at("/spec/parentRefs").isEmpty()).isTrue();
        assertThat(fixture.service.reconcile(fixture.renderer.render(R10_DISABLED), () -> new RoutePermitBO(current.get(), false, true))
                .converged()).isTrue();
        assertThat(fixture.actions).containsExactly("create-entry", "delete-entry");
    }

    @Test void lostPostResponseIsReadBackBeforeAnAttachPermitCanBeUsed() {
        var fixture = new FixtureBO();
        var permits = new AtomicInteger();
        fixture.afterCreate = () -> { throw new GatewayKubernetesClient.Failure(GatewayKubernetesClient.Kind.UNAVAILABLE); };
        var result = fixture.service.reconcile(fixture.renderer.render(R9), () -> {
            permits.incrementAndGet();
            return new RoutePermitBO(R9, true, false);
        });
        assertThat(result.converged()).isTrue();
        assertThat(permits.get()).isEqualTo(6);
        assertThat(fixture.actions).containsExactly("create-entry", "attach-entry", "create-portal", "attach-portal", "create-auth", "attach-auth");
    }

    @Test void aCompetingWildcardBlocksAllWritesAndIsNeverAdopted() {
        var fixture = new FixtureBO();
        var artifact = fixture.renderer.render(R9).routes().get("entry");
        var foreign = attached(artifact, 1, 1);
        foreign.withObject("/metadata").put("name", "foreign-wildcard");
        foreign.withObject("/spec").putArray("hostnames").add("*.stellar.k8s.internal.egon.top");
        fixture.routes.put("external", foreign);
        assertThat(fixture.service.reconcile(fixture.renderer.render(R9), () -> new RoutePermitBO(R9, true, true)).converged()).isFalse();
        assertThat(fixture.actions).isEmpty();
    }

    private static ObjectNode attached(RouteArtifactBO route, long generation, long observed) {
        ObjectNode result = route.document();
        result.withObject("/metadata").put("resourceVersion", Long.toString(generation)).put("uid", "uid-" + route.suffix())
                .put("generation", generation);
        var status = result.putObject("status").putArray("parents").addObject()
                .put("controllerName", "io.cilium/gateway-controller");
        status.set("parentRef", result.at("/spec/parentRefs/0").deepCopy());
        var conditions = status.putArray("conditions");
        conditions.addObject().put("type", "Accepted").put("status", "True").put("observedGeneration", observed);
        conditions.addObject().put("type", "ResolvedRefs").put("status", "True").put("observedGeneration", observed);
        return result;
    }

    private static TenantRouteSnapshotBO snapshot(String code, String suffix, ObjectNode object) {
        var metadata = object.path("metadata");
        var annotations = metadata.path("annotations");
        return new TenantRouteSnapshotBO(NAMESPACE, code, suffix, metadata.path("uid").asText(),
                metadata.path("resourceVersion").asText(), metadata.path("generation").asLong(),
                annotations.path(REVISION_ANNOTATION).asLong(), annotations.path(FENCE_ANNOTATION).asLong(),
                annotations.path(DIGEST_ANNOTATION).textValue(), metadata.path("labels").path(IDENTITY_LABEL).textValue(), object);
    }

    private static final class FixtureBO {
        private final GatewayKubernetesClient client = mock(GatewayKubernetesClient.class);
        private final TenantIngressRouteRenderer renderer = new TenantIngressRouteRenderer(JSON,
                new ValidationUtils(VALIDATOR.getValidator()), NAMESPACE);
        private final TenantIngressKubernetesService service = new TenantIngressKubernetesService(client);
        private final Map<String, ObjectNode> routes = new TreeMap<>();
        private final List<String> actions = new ArrayList<>();
        private Runnable afterCreate = () -> { };

        private FixtureBO() {
            when(client.listTenantIngressRoutes()).thenAnswer(call -> new ListSnapshot("list-rv",
                    new ArrayList<JsonNode>(routes.values())));
            when(client.getTenantIngressRoute(anyString(), anyString())).thenAnswer(call -> {
                String code = call.getArgument(0);
                String suffix = call.getArgument(1);
                return Optional.ofNullable(routes.get(suffix)).map(route -> snapshot(code, suffix, route));
            });
            when(client.inspectTenantIngressRoute(anyString(), anyString(), any())).thenAnswer(call ->
                    snapshot(call.getArgument(0), call.getArgument(1), call.getArgument(2)));
            when(client.createInertTenantIngressRoute(any())).thenAnswer(call -> {
                RouteArtifactBO artifact = call.getArgument(0);
                var document = attached(artifact, 1, 1);
                document.withObject("/spec").putArray("parentRefs");
                routes.put(artifact.suffix(), document);
                actions.add("create-" + artifact.suffix());
                afterCreate.run();
                return snapshot(artifact.release().bindingCode(), artifact.suffix(), document);
            });
            when(client.patchTenantIngressRoute(any(), any(), org.mockito.ArgumentMatchers.nullable(RouteArtifactBO.class)))
                    .thenAnswer(call -> {
                        TenantRouteSnapshotBO previous = call.getArgument(0);
                        ReleaseBO next = call.getArgument(1);
                        RouteArtifactBO artifact = call.getArgument(2);
                        long generation = previous.metadataGeneration() + 1;
                        var document = artifact == null ? previous.document() : attached(artifact, generation, generation);
                        if (artifact == null) {
                            document.withObject("/spec").putArray("parentRefs");
                            document.withObject("/metadata/annotations").put(REVISION_ANNOTATION, Long.toString(next.revision()))
                                    .put(FENCE_ANNOTATION, Long.toString(next.fence()));
                        }
                        routes.put(previous.suffix(), document);
                        actions.add((artifact == null ? "detach-" : "attach-") + previous.suffix());
                        return snapshot(next.bindingCode(), previous.suffix(), document);
                    });
            doAnswer(call -> {
                TenantRouteSnapshotBO previous = call.getArgument(0);
                routes.remove(previous.suffix());
                actions.add("delete-" + previous.suffix());
                return null;
            }).when(client).deleteTenantIngressRoute(any(), any());
        }
    }
}
