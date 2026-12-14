package top.egon.cola.component.yuheng.admin.exposure.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import top.egon.cola.component.common.mybatis.autoconfigure.EgonColaMybatisPlusProperties;
import top.egon.cola.component.yuheng.admin.catalog.domain.bo.GatewayOperationBO;
import top.egon.cola.component.yuheng.admin.catalog.repository.GatewayCatalogRepository;
import top.egon.cola.component.yuheng.admin.config.GatewayExposurePublicationConfiguration;
import top.egon.cola.component.yuheng.admin.config.GatewayPersistenceContextComponent;
import top.egon.cola.component.yuheng.admin.config.GatewayPersistenceProperties;
import top.egon.cola.component.yuheng.admin.exposure.domain.bo.GatewayUrlExposureBO;
import top.egon.cola.component.yuheng.admin.exposure.domain.enums.GatewayUrlExposureStateEnum;
import top.egon.cola.component.yuheng.admin.exposure.repository.GatewayUrlExposureRepository;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayHttpRouteCompiler;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayHttpRouteCompiler.BindingResolver;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayHttpRouteCompiler.ExposureInput;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayKubernetesClient.ListSnapshot;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayKubernetesClient.RouteSnapshot;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayKubernetesClient.RouteTarget;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayKubernetesClient.ServiceKey;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayUrlExposureObservationService;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayUrlExposureObservationService.DataplaneAttestation;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayUrlExposureObservationService.DependencyAttestation;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayUrlExposureObservationService.KubernetesSnapshot;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayUrlExposureObservationService.ProofProvider;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayUrlExposureObservationService.ProofRequest;
import top.egon.cola.component.yuheng.admin.group.domain.bo.GatewayGroupBO;
import top.egon.cola.component.yuheng.admin.group.repository.GatewayGroupRepository;
import top.egon.cola.component.yuheng.admin.routing.domain.bo.GatewayRouteDraftBO;
import top.egon.cola.component.yuheng.admin.routing.repository.GatewayDraftRepository;
import top.egon.cola.component.yuheng.contract.protocol.AccessZone;
import top.egon.cola.component.yuheng.contract.protocol.GatewayProtocol;
import top.egon.cola.component.yuheng.contract.rule.GatewayRuntimeRoute;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GatewayDynamicExposurePublicationConfigurationTest {

    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();
    private static final Instant NOW = Instant.parse("2026-12-14T09:00:00Z");
    private static final long TENANT = 119667689788309504L;
    private static final long GROUP = 9001L;

    @Test
    void dynamicResolverCompilesWildcardHostCustomServicePortAndVerifiesRollingPods() throws Exception {
        GatewayGroupRepository groups = mock(GatewayGroupRepository.class);
        GatewayCatalogRepository catalog = mock(GatewayCatalogRepository.class);
        GatewayDraftRepository draftStore = mock(GatewayDraftRepository.class);
        GatewayUrlExposureRepository exposures = mock(GatewayUrlExposureRepository.class);

        when(groups.findByIdAndDeletedFalse(Long.toString(GROUP))).thenReturn(Optional.of(
                GatewayGroupBO.builder().id(Long.toString(GROUP)).gatewayGroupCode("ziwei-public")
                        .displayName("Ziwei Public").env("test").namespace("ziwei-test").enabled(true).build()));
        when(catalog.findOperation("op-1")).thenReturn(Optional.of(
                new GatewayOperationBO("op-1", "app-1", "ig-1", "demo:http:GET:/api/v1/public/ping",
                        "HTTP", "GET /api/v1/public/ping", true,
                        Map.of("serviceName", "tianshu-admin-http:18080"), "MANUAL", "ACTIVE", "def-1", 1L, NOW, NOW)));
        when(exposures.findOwnedRoute(TENANT, GROUP, "route-ping")).thenReturn(Optional.empty());
        when(draftStore.routes(Long.toString(GROUP))).thenReturn(List.of(
                GatewayRouteDraftBO.builder()
                        .gatewayGroupId(Long.toString(GROUP))
                        .routeId("route-ping")
                        .operationId("op-1")
                        .enabled(true)
                        .content(Map.of(
                                "host", "control.stellar.k8s.internal.egon.top",
                                "httpMethod", "GET",
                                "pathPattern", "/api/v1/public/ping",
                                "pathMatchType", "PATH_PREFIX",
                                "accessZones", List.of("PUBLIC"),
                                "priority", 0
                        ))
                        .updatedAt(NOW)
                        .build()));

        GatewayPersistenceProperties persistenceProps = new GatewayPersistenceProperties()
                .setTenantId(TENANT)
                .setIdentityTenantId(TENANT)
                .setServiceUserId("stellar-test-yuheng");
        GatewayPersistenceContextComponent persistenceContext =
                new GatewayPersistenceContextComponent(persistenceProps, new EgonColaMybatisPlusProperties());

        new ApplicationContextRunner()
                .withUserConfiguration(
                        GatewayExposurePublicationConfiguration.class,
                        GatewayDynamicExposurePublicationConfiguration.class)
                .withBean("gatewayPersistenceContextComponent", GatewayPersistenceContextComponent.class, () -> persistenceContext)
                .withBean("mpGatewayGroupRepository", GatewayGroupRepository.class, () -> groups)
                .withBean("mpGatewayCatalogRepository", GatewayCatalogRepository.class, () -> catalog)
                .withBean("mpGatewayDraftRepository", GatewayDraftRepository.class, () -> draftStore)
                .withBean("mpGatewayUrlExposureRepository", GatewayUrlExposureRepository.class, () -> exposures)
                .withPropertyValues(
                        "yuheng.admin.cilium.route-namespace=ziwei-test",
                        "yuheng.admin.cilium.dynamic.enabled=true",
                        "yuheng.admin.cilium.dynamic.cluster-id=pve-test",
                        "yuheng.admin.cilium.dynamic.gateway-namespace=ziwei-test",
                        "yuheng.admin.cilium.dynamic.gateway-name=stellar-test-gw",
                        "yuheng.admin.cilium.dynamic.gateway-uid=0c6e1638-2f83-4d3d-bb09-9b2dfb0d32b4",
                        "yuheng.admin.cilium.dynamic.listener-name=tenant-entry-https",
                        "yuheng.admin.cilium.dynamic.approved-hostnames[0]=*.stellar.k8s.internal.egon.top"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    BindingResolver resolver = context.getBean("gatewayHttpRouteBindingResolver", BindingResolver.class);
                    var binding = resolver.resolve(TENANT, GROUP, "route-ping", "op-1").orElseThrow();
                    assertThat(binding.backends()).singleElement().satisfies(b -> {
                        assertThat(b.name()).isEqualTo("tianshu-admin-http");
                        assertThat(b.port()).isEqualTo(18080);
                        assertThat(b.resourceVersion()).isEqualTo("dynamic");
                    });

                    GatewayHttpRouteCompiler compiler = new GatewayHttpRouteCompiler(JSON, "ziwei-test");
                    GatewayRuntimeRoute runtimeRoute = new GatewayRuntimeRoute(
                            "route-ping", "op-1", "control.stellar.k8s.internal.egon.top",
                            "GET", "/api/v1/public/ping", Set.of(AccessZone.PUBLIC), 0, true);
                    var compiled = compiler.compile(new ExposureInput(
                            TENANT, GROUP, "100", 5001L, 1L, runtimeRoute, GatewayProtocol.HTTP, true,
                            Map.of(
                                    "host", "control.stellar.k8s.internal.egon.top",
                                    "httpMethod", "GET",
                                    "pathPattern", "/api/v1/public/ping",
                                    "pathMatchType", "PATH_PREFIX",
                                    "accessZones", List.of("PUBLIC"),
                                    "priority", 0
                            ), List.of(), List.of()), binding);

                    assertThat(compiled.routeObject().at("/spec/rules/0/backendRefs/0/port").asInt()).isEqualTo(18080);

                    // Verify live preflight succeeds with matchExpressions Gateway and rolling Pod UID
                    GatewayUrlExposureObservationService obs = new GatewayUrlExposureObservationService(
                            Clock.fixed(NOW, ZoneOffset.UTC), JSON, compiler, "cnpl-internal");
                    GatewayUrlExposureBO row = GatewayUrlExposureBO.builder()
                            .id(5001L).ownerTenantId(TENANT).gatewayGroupId(GROUP).routeId("route-ping")
                            .version(0L).routeUid("route-uid-1")
                            .clusterId("pve-test").gatewayNamespace("ziwei-test").gatewayName("stellar-test-gw")
                            .gatewayUid("0c6e1638-2f83-4d3d-bb09-9b2dfb0d32b4").listenerName("tenant-entry-https")
                            .hostname("control.stellar.k8s.internal.egon.top").httpMethod("GET")
                            .pathMatchType("PATH_PREFIX").pathValue("/api/v1/public/ping")
                            .routeKind("HTTPRoute").routeNamespace("ziwei-test").routeName("yuheng-exposure-5001")
                            .desiredState(GatewayUrlExposureStateEnum.OPEN).desiredGeneration(1L)
                            .observedState("UNKNOWN").observedGeneration(0L).reconcileStatus("PENDING")
                            .contentSha256(compiled.contentSha256())
                            .compilerProfileId(GatewayHttpRouteCompiler.CAPABILITY_PROFILE_ID)
                            .build();

                    ObjectNode routeDoc = (ObjectNode) compiled.routeObject();
                    routeDoc.withObject("/metadata").put("uid", "route-uid-1").put("resourceVersion", "10").put("generation", 1);
                    RouteSnapshot routeSnapshot = new RouteSnapshot(
                            new RouteTarget(TENANT, 5001L, "ziwei-test"), "route-uid-1", "10", 1L, 1L,
                            GatewayUrlExposureStateEnum.OPEN, routeDoc);

                    var gatewayJson = JSON.readTree("""
                            {
                              "apiVersion": "gateway.networking.k8s.io/v1",
                              "kind": "Gateway",
                              "metadata": {"namespace": "ziwei-test", "name": "stellar-test-gw", "uid": "0c6e1638-2f83-4d3d-bb09-9b2dfb0d32b4", "resourceVersion": "99", "generation": 1},
                              "spec": {
                                "gatewayClassName": "cnpl-internal",
                                "listeners": [{
                                  "name": "tenant-entry-https",
                                  "hostname": "*.stellar.k8s.internal.egon.top",
                                  "port": 443,
                                  "protocol": "HTTPS",
                                  "tls": {"mode": "Terminate", "certificateRefs": [{"group": "", "kind": "Secret", "name": "stellar-test-tenant-entry-tls"}]},
                                  "allowedRoutes": {
                                    "kinds": [{"group": "gateway.networking.k8s.io", "kind": "HTTPRoute"}],
                                    "namespaces": {"from": "Selector", "selector": {"matchExpressions": [{"key": "kubernetes.io/metadata.name", "operator": "In", "values": ["ziwei-test", "ziwei-test"]}]}}
                                  }
                                }]
                              },
                              "status": {
                                "conditions": [
                                  {"type": "Accepted", "status": "True", "observedGeneration": 1},
                                  {"type": "Programmed", "status": "True", "observedGeneration": 1}
                                ],
                                "listeners": [{
                                  "name": "tenant-entry-https",
                                  "conditions": [
                                    {"type": "Accepted", "status": "True", "observedGeneration": 1},
                                    {"type": "Programmed", "status": "True", "observedGeneration": 1},
                                    {"type": "ResolvedRefs", "status": "True", "observedGeneration": 1}
                                  ]
                                }]
                              }
                            }
                            """);
                    var svcJson = JSON.readTree("""
                            {
                              "apiVersion": "v1",
                              "kind": "Service",
                              "metadata": {"namespace": "ziwei-test", "name": "tianshu-admin-http", "uid": "live-svc-uid", "resourceVersion": "555"},
                              "spec": {
                                "type": "ClusterIP",
                                "ports": [{"name": "http", "port": 18080, "targetPort": "http", "protocol": "TCP", "appProtocol": "http"}]
                              }
                            }
                            """);
                    var sliceJson = JSON.readTree("""
                            {
                              "apiVersion": "discovery.k8s.io/v1",
                              "kind": "EndpointSlice",
                              "metadata": {
                                "namespace": "ziwei-test",
                                "name": "tianshu-admin-http-abc",
                                "uid": "slice-uid-1",
                                "resourceVersion": "556",
                                "labels": {"kubernetes.io/service-name": "tianshu-admin-http"},
                                "ownerReferences": [{"kind": "Service", "name": "tianshu-admin-http", "uid": "live-svc-uid"}]
                              },
                              "ports": [
                                {"name": "http", "port": 18080, "protocol": "TCP", "appProtocol": "http"},
                                {"name": "management", "port": 9090, "protocol": "TCP"}
                              ],
                              "endpoints": [{
                                "addresses": ["10.244.4.55"],
                                "conditions": {"ready": true, "terminating": false},
                                "targetRef": {"kind": "Pod", "namespace": "ziwei-test", "name": "tianshu-pod-new", "uid": "rolled-pod-uid-999"}
                              }]
                            }
                            """);
                    KubernetesSnapshot snapshot = new KubernetesSnapshot(
                            routeSnapshot,
                            gatewayJson,
                            List.of(svcJson),
                            List.of(),
                            Map.of(new ServiceKey("ziwei-test", "tianshu-admin-http"), new ListSnapshot("556", List.of(sliceJson))),
                            Map.of("ziwei-test", new ListSnapshot("10", List.of(routeDoc))),
                            true,
                            NOW
                    );
                    ProofProvider proofs = new ProofProvider() {
                        @Override
                        public Optional<DependencyAttestation> verifyDependencies(ProofRequest req) {
                            return Optional.of(new DependencyAttestation(req.requestDigest(), req.observedAt(), NOW.plusSeconds(300), "k8s-live/5001", true, true, true, true));
                        }
                        @Override
                        public Optional<DataplaneAttestation> verifyDataplane(ProofRequest req) {
                            Set<String> t = Set.of("ziwei-test/stellar-test-gw/tenant-entry-https");
                            return Optional.of(new DataplaneAttestation(req.requestDigest(), req.observedAt(), NOW.plusSeconds(300), "cilium-gateway/5001", req.routeInventoryDigest(), t, t, t, Set.of(), true, true));
                        }
                    };
                    var preflight = obs.preflight(row, binding, snapshot, proofs);
                    assertThat(preflight.ready()).as("preflight error: %s", preflight.lastErrorCode()).isTrue();
                });
    }
}
