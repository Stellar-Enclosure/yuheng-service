package top.egon.cola.component.yuheng.admin.tenantingress.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpHeaders;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayKubernetesClient.ServiceKey;
import top.egon.cola.component.yuheng.admin.tenantingress.config.TenantIngressPublisherProperties;
import top.egon.cola.component.yuheng.admin.tenantingress.config.TenantIngressPublisherProperties.ServiceEndpointBO;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressEndpointService.EndpointInstanceBO;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressEndpointService.EndpointInventoryBO;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressEndpointService.EndpointServiceBO;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressRouteRenderer.BackendBO;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressRouteRenderer.ReleaseBO;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressRouteRenderer.RenderedReleaseBO;
import top.egon.cola.platform.tianquan.shoubing.starter.ingress.TenantIngressReceiverEnum;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressHttpsClientTest.*;

class TenantIngressReplicaAckServiceTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SERVICE = "tianshu-admin-tenant-entry";
    private static final String NAMESPACE = "tianshu";
    private static final String UID = "pod-fixture-1";
    private static final String EPOCH_ONE = "00000000-0000-0000-0000-000000000001";
    private static final String EPOCH_TWO = "00000000-0000-0000-0000-000000000002";
    private static final String DIGEST = "abcd".repeat(16);
    private static final Duration BATCH_BUDGET = Duration.ofSeconds(8);
    private static final List<JsonNode> CHALLENGES = new CopyOnWriteArrayList<>();
    private static final List<String> AUTHORIZATION = new CopyOnWriteArrayList<>();
    private static volatile String epoch = EPOCH_ONE;
    private static volatile ScenarioEnum scenario = ScenarioEnum.OK;
    private static TlsFixtureBO fixture;

    @BeforeAll static void open(@TempDir Path directory) throws Exception {
        fixture = TlsFixtureBO.start(directory, List.of(HOST), TenantIngressReplicaAckServiceTest::respond);
    }
    @AfterAll static void close() { fixture.close(); }
    @BeforeEach void reset() { CHALLENGES.clear(); AUTHORIZATION.clear(); epoch = EPOCH_ONE; scenario = ScenarioEnum.OK; }

    @Test void coalescesTheFrozenTupleSetInOneActualHttpsRequestAndReturnsBoundedReadyProofs() throws Exception {
        var client = client(new AtomicInteger());
        var first = rendered("alpha", 12);
        var second = rendered("bravo", 12);
        var endpointInventory = inventory("container-1", 0, true);
        var results = client.acknowledgeAll(List.of(first, second), Map.of("alpha", endpointInventory, "bravo", endpointInventory), BATCH_BUDGET);
        assertThat(CHALLENGES).hasSize(1);
        assertThat(CHALLENGES.getFirst().path("known")).hasSize(2);
        assertThat(CHALLENGES.getFirst().path("podUid").asText()).isEqualTo(UID);
        assertThat(AUTHORIZATION).containsExactly("Bearer actual.claims.signature");
        assertThat(results.keySet()).containsExactlyInAnyOrder("alpha", "bravo");
        for (var entry : results.entrySet()) {
            assertThat(entry.getValue().isFresh()).isTrue();
            assertThat(entry.getValue().instanceIdsByPodUid()).containsExactlyEntriesOf(Map.of(UID, UID + ":" + EPOCH_ONE));
            var fromService = entry.getValue().services().getFirst();
            assertThat(fromService.service()).isEqualTo(SERVICE);
            assertThat(fromService.endpointSetDigest()).isEqualTo(DIGEST);
            assertThat(fromService.readyInstanceIds()).containsExactly(UID + ":" + EPOCH_ONE);
            assertThat(fromService.acks()).singleElement().satisfies(ack -> {
                assertThat(ack.host()).isEqualTo(entry.getKey() + TenantIngressRouteRenderer.HOST_SUFFIX);
                assertThat(ack.revision()).isEqualTo("12");
                assertThat(ack.nonce()).isEqualTo(CHALLENGES.getFirst().path("nonce").asText());
                assertThat(ack.remainingMillis()).isBetween(1L, 14_999L);
            });
        }
    }

    @Test void rejectsAnAckWhoseNonceOrProcessCannotAttestTheReadyPod() throws Exception {
        var client = client(new AtomicInteger());
        for (var rejected : List.of(ScenarioEnum.WRONG_NONCE, ScenarioEnum.WRONG_UID, ScenarioEnum.WRONG_RECEIVER,
                ScenarioEnum.REVOKED, ScenarioEnum.INCOMPLETE, ScenarioEnum.NUMERIC_REVISION, ScenarioEnum.EXPIRED)) {
            scenario = rejected;
            assertThatThrownBy(() -> client.acknowledge(rendered("alpha", 12), inventory("container", 0, true), BATCH_BUDGET))
                    .as(rejected.name()).hasMessage("TENANT_INGRESS_ACK_INVALID");
        }
    }

    @Test void newRunningIncarnationCannotReuseAnyEarlierProofAndMissingReadyPodFailsClosed() throws Exception {
        var client = client(new AtomicInteger());
        var rendered = rendered("alpha", 12);
        var first = client.acknowledge(rendered, inventory("container-1", 0, true), BATCH_BUDGET);
        epoch = EPOCH_TWO;
        var second = client.acknowledge(rendered, inventory("container-2", 1, true), BATCH_BUDGET);
        assertThat(first.instanceIdsByPodUid().get(UID)).endsWith(EPOCH_ONE);
        assertThat(second.instanceIdsByPodUid().get(UID)).endsWith(EPOCH_TWO);
        assertThat(CHALLENGES.getFirst().path("nonce")).isNotEqualTo(CHALLENGES.getLast().path("nonce"));
        assertThatThrownBy(() -> client.acknowledge(rendered, inventory("container-2", 1, false), BATCH_BUDGET))
                .hasMessage("TENANT_INGRESS_ACK_INVALID");
        assertThatThrownBy(() -> client.acknowledgeAll(List.of(rendered, rendered("bravo", 12)),
                Map.of("alpha", inventory("container-1", 0, true), "bravo", inventory("container-2", 1, true)), BATCH_BUDGET))
                .hasMessage("TENANT_INGRESS_ACK_INVALID");
        assertThat(CHALLENGES).hasSize(2);
    }

    @Test void matching401InvalidatesOnlyTheAckCredentialWithoutRetry() throws Exception {
        scenario = ScenarioEnum.UNAUTHORIZED;
        var invalidations = new AtomicInteger();
        var client = client(invalidations);
        assertThatThrownBy(() -> client.acknowledge(rendered("alpha", 12), inventory("container-1", 0, true), BATCH_BUDGET))
                .hasMessage("TENANT_INGRESS_ACK_INVALID");
        assertThat(invalidations).hasValue(1);
        assertThat(CHALLENGES).hasSize(1);
    }

    private static TenantIngressReplicaAckService client(AtomicInteger invalidations) throws Exception {
        var address = new ServiceEndpointBO().setControlHost(HOST).setSslBundle(BUNDLE);
        var properties = new TenantIngressPublisherProperties().setReceivers(Map.of(TenantIngressReceiverEnum.TIANSHU, address));
        var tokens = new TenantIngressPublisherTokenProvider() {
            @Override public String bearer(ServiceEndpointBO got, String scope, Duration remaining) {
                assertThat(got).isSameAs(address);
                assertThat(scope).isEqualTo("service:tenant-ingress:ack");
                assertThat(remaining).isPositive().isLessThanOrEqualTo(Duration.ofSeconds(5));
                return "actual.claims.signature";
            }
            @Override public void invalidate(ServiceEndpointBO got, String scope, Duration remaining) {
                assertThat(got).isSameAs(address);
                assertThat(scope).isEqualTo("service:tenant-ingress:ack");
                invalidations.incrementAndGet();
            }
        };
        return new TenantIngressReplicaAckService(properties, new TenantIngressHttpsClient(fixture.bundles()),
                tokens, JSON, Clock.systemUTC(), fixture.port());
    }

    private static RenderedReleaseBO rendered(String code, long revision) {
        var backend = new BackendBO(NAMESPACE, SERVICE, 18128);
        var release = new ReleaseBO("test", code, "1001", revision, 4, DIGEST, true, Set.of("portal"));
        return new RenderedReleaseBO(release, "stellar-tenant-entry-fixture", Map.of(), Set.of(backend), Set.of(backend));
    }

    private static EndpointInventoryBO inventory(String container, int restartCount, boolean ready) {
        var service = new ServiceKey(NAMESPACE, SERVICE);
        return new EndpointInventoryBO(DIGEST, ready,
                Map.of(service, List.of(new EndpointInstanceBO(NAMESPACE, "tian-pod", UID, container,
                        restartCount, LOOPBACK.getHostAddress(), ready))),
                Map.of(service, new EndpointServiceBO("service-uid", "44", Map.of(), DIGEST)));
    }

    private static void respond(HttpExchange request) throws IOException {
        try (request) {
            var challenge = JSON.readTree(request.getRequestBody());
            CHALLENGES.add(challenge);
            AUTHORIZATION.add(request.getRequestHeaders().getFirst(HttpHeaders.AUTHORIZATION));
            if (scenario == ScenarioEnum.UNAUTHORIZED) {
                request.sendResponseHeaders(401, -1);
                return;
            }
            var reply = JSON.createObjectNode().put("nonce", scenario == ScenarioEnum.WRONG_NONCE ? "spoofed" : challenge.path("nonce").asText())
                    .put("receiver", scenario == ScenarioEnum.WRONG_RECEIVER ? "SHOUBING" : "TIANSHU")
                    .put("instanceId", (scenario == ScenarioEnum.WRONG_UID ? "other-pod" : UID) + ":" + epoch)
                    .put("remainingMillis", scenario == ScenarioEnum.EXPIRED ? 1 : 15000);
            var entries = reply.putArray("entries");
            if (scenario != ScenarioEnum.INCOMPLETE) {
                for (var item : challenge.path("known")) {
                    var entry = entries.addObject().put("host", item.path("host").asText()).put("digest", item.path("digest").asText())
                            .put("fence", item.path("fence").asText()).put("state", scenario == ScenarioEnum.REVOKED ? "REVOKED" : "PREPARED");
                    if (scenario == ScenarioEnum.NUMERIC_REVISION) entry.put("revision", item.path("revision").asInt());
                    else entry.put("revision", item.path("revision").asText());
                }
            }
            byte[] body = JSON.writeValueAsBytes(reply);
            request.getResponseHeaders().set(HttpHeaders.CONTENT_TYPE, "application/json");
            request.sendResponseHeaders(200, body.length);
            request.getResponseBody().write(body);
        }
    }

    private enum ScenarioEnum { OK, WRONG_NONCE, WRONG_UID, WRONG_RECEIVER, REVOKED, INCOMPLETE, NUMERIC_REVISION, EXPIRED, UNAUTHORIZED }
}
