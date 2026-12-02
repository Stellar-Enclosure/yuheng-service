package top.egon.cola.component.yuheng.admin.tenantingress.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import top.egon.cola.component.common.core.validation.ValidationUtils;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayKubernetesClient;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayKubernetesClient.ListSnapshot;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayKubernetesClient.ServiceKey;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressRouteRenderer.ReleaseBO;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressRouteRenderer.RenderedReleaseBO;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TenantIngressEndpointServiceTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ValidatorFactory VALIDATOR = Validation.buildDefaultValidatorFactory();
    private static final ServiceKey CONFIG = new ServiceKey("stellar-platform-test", "tianshu-admin-tenant-entry");

    @AfterAll static void stopValidator() { VALIDATOR.close(); }

    @Test void readyAndUnreadyRunningPodsBothAppearButOnlyCurrentReadyIsEligible() {
        var fixture = new EndpointFixtureBO();
        var inventory = fixture.service.inventory(fixture.rendered);
        assertThat(inventory.ready()).isTrue();
        assertThat(inventory.services().get(CONFIG).uid()).isEqualTo("uid-" + CONFIG.name());
        assertThat(inventory.services().get(CONFIG).resourceVersion()).isEqualTo("service-rv");
        assertThat(inventory.services().get(CONFIG).selector()).containsKey("app.kubernetes.io/name");
        var config = inventory.receivers().get(CONFIG);
        assertThat(config).hasSize(2);
        assertThat(config.stream().filter(TenantIngressEndpointService.EndpointInstanceBO::ready)).hasSize(1);
        assertThat(config.stream().filter(pod -> !pod.ready()).findFirst().orElseThrow().containerId())
                .isEqualTo("containerd://warm");
        assertThat(inventory.receivers().keySet()).hasSize(4);
    }

    @Test void currentProcessAndServiceChangesAlterDigestWithoutChangingPodUid() {
        var fixture = new EndpointFixtureBO();
        var before = fixture.service.inventory(fixture.rendered);
        assertThat(fixture.service.inventory(fixture.rendered).digest()).isEqualTo(before.digest());
        fixture.restartCount = 1;
        fixture.runningId = "containerd://restarted";
        var after = fixture.service.inventory(fixture.rendered);
        assertThat(after.digest()).isNotEqualTo(before.digest());
        assertThat(after.receivers().get(CONFIG).getFirst().podUid()).isEqualTo(before.receivers().get(CONFIG).getFirst().podUid());
        assertThat(after.receivers().get(CONFIG).getFirst().restartCount()).isEqualTo(1);
        fixture.serviceRv = "service-rv-new";
        assertThat(fixture.service.inventory(fixture.rendered).digest()).isNotEqualTo(after.digest());
    }

    @Test void malformedTargetOrUnreadyOnlyBackendCannotSatisfyInventory() {
        var fixture = new EndpointFixtureBO();
        fixture.badAddress = true;
        assertThat(fixture.service.inventory(fixture.rendered).ready()).isFalse();
        fixture.badAddress = false;
        fixture.runningReady = false;
        var pending = fixture.service.inventory(fixture.rendered);
        assertThat(pending.ready()).isFalse();
        assertThat(pending.receivers().get(CONFIG)).hasSize(2);
        fixture.runningReady = true;
        fixture.publishNotReady = true;
        assertThat(fixture.service.inventory(fixture.rendered).ready()).isFalse();
    }

    @Test void cannotIgnoreAnEndpointWhichTheDataplaneMightStillSendTrafficTo() {
        var fixture = new EndpointFixtureBO();
        fixture.unobservedReady = true;
        assertThat(fixture.service.inventory(fixture.rendered).ready()).isFalse();
        fixture.unobservedReady = false;
        fixture.readySliceButUnreadyPod = true;
        assertThat(fixture.service.inventory(fixture.rendered).ready()).isFalse();
    }

    @Test void aPublicationBatchReadsSharedServicesOnlyOnceAndIncludesEveryEnabledBackend() {
        var fixture = new EndpointFixtureBO();
        var other = fixture.renderer.render(new ReleaseBO("test", "test2", "42", 38, 5,
                "1".repeat(64), true, Set.of("portal", "yuheng")));
        var result = fixture.service.inventory(List.of(fixture.rendered, other));
        assertThat(result.ready()).isTrue();
        assertThat(result.receivers()).containsKey(new ServiceKey("stellar-platform-test", "yuheng-admin-tenant-entry"));
        verify(fixture.client).getService(CONFIG);
        verify(fixture.client).listEndpointSlices(CONFIG);
    }

    private static final class EndpointFixtureBO {
        private final GatewayKubernetesClient client = mock(GatewayKubernetesClient.class);
        private final TenantIngressEndpointService service = new TenantIngressEndpointService(client, JSON);
        private final TenantIngressRouteRenderer renderer = new TenantIngressRouteRenderer(JSON,
                new ValidationUtils(VALIDATOR.getValidator()), TenantIngressRouteRendererTest.NAMESPACE);
        private final RenderedReleaseBO rendered = renderer.render(TenantIngressRouteRendererTest.release(true, Set.of("portal")));
        private int restartCount;
        private String runningId = "containerd://initial";
        private String serviceRv = "service-rv";
        private boolean badAddress;
        private boolean runningReady = true;
        private boolean publishNotReady;
        private boolean unobservedReady;
        private boolean readySliceButUnreadyPod;

        private EndpointFixtureBO() {
            when(client.getService(any())).thenAnswer(invocation -> service(invocation.getArgument(0)));
            when(client.listEndpointSlices(any())).thenAnswer(invocation -> slices(invocation.getArgument(0)));
            when(client.getTenantIngressPod(any(), anyString(), anyString())).thenAnswer(invocation ->
                    pod(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2)));
        }

        private ObjectNode service(ServiceKey key) {
            int port = port(key);
            var document = object("v1", "Service", key.namespace(), key.name(), "uid-" + key.name(), serviceRv);
            var spec = document.putObject("spec").put("type", "ClusterIP").put("clusterIP", "10.96.0.9");
            if (publishNotReady && CONFIG.equals(key)) spec.put("publishNotReadyAddresses", true);
            spec.putObject("selector").put("app.kubernetes.io/name", selectedApp(key));
            var backend = spec.putArray("ports").addObject().put("name", port == 18128 ? "http-entry" : "http")
                    .put("port", port).put("protocol", "TCP").put("appProtocol", "http");
            if (key.name().equals("tianquan-shoubing-web")) backend.put("targetPort", "http");
            else backend.put("targetPort", port);
            return document;
        }

        private ListSnapshot slices(ServiceKey key) {
            var slice = object("discovery.k8s.io/v1", "EndpointSlice", key.namespace(), "slice", "slice-" + key.name(), "slice-rv");
            slice.put("addressType", "IPv4");
            var metadata = slice.withObject("/metadata");
            metadata.putObject("labels").put("kubernetes.io/service-name", key.name());
            metadata.putArray("ownerReferences").addObject().put("apiVersion", "v1").put("kind", "Service")
                    .put("name", key.name()).put("uid", "uid-" + key.name());
            int port = port(key);
            slice.putArray("ports").addObject().put("name", port == 18128 ? "http-entry" : "http")
                    .put("port", port).put("protocol", "TCP").put("appProtocol", "http");
            var endpoints = slice.putArray("endpoints");
            endpoints.add(endpoint(key, "actual", badAddress && CONFIG.equals(key) ? "10.20.0.50" : "10.20.0.5", !CONFIG.equals(key) || runningReady));
            if (CONFIG.equals(key)) endpoints.add(endpoint(key, "warming", "10.20.0.6", false));
            return new ListSnapshot("list-rv", List.of(slice));
        }

        private ObjectNode endpoint(ServiceKey key, String slot, String address, boolean ready) {
            var endpoint = JSON.createObjectNode();
            endpoint.putObject("targetRef").put("kind", "Pod").put("namespace", key.namespace())
                    .put("name", "pod-" + slot).put("uid", "pod-uid-" + slot);
            endpoint.putArray("addresses").add(address);
            boolean reported = ready || readySliceButUnreadyPod && CONFIG.equals(key) && slot.equals("warming");
            var conditions = endpoint.putObject("conditions").put("ready", reported).put("terminating", false).put("serving", reported);
            if (unobservedReady && CONFIG.equals(key) && slot.equals("warming")) conditions.remove("ready");
            return endpoint;
        }

        private ObjectNode pod(ServiceKey key, String name, String uid) {
            boolean warming = name.equals("pod-warming");
            String ip = warming ? "10.20.0.6" : "10.20.0.5";
            var pod = object("v1", "Pod", key.namespace(), name, uid, "pod-rv");
            pod.withObject("/metadata").putObject("labels").put("app.kubernetes.io/name", selectedApp(key));
            var status = pod.putObject("status").put("phase", "Running").put("podIP", ip);
            status.putArray("podIPs").addObject().put("ip", ip);
            boolean ready = !warming && (!CONFIG.equals(key) || runningReady);
            status.putArray("conditions").addObject().put("type", "Ready").put("status", ready ? "True" : "False");
            var main = status.putArray("containerStatuses").addObject().put("name", "application")
                    .put("containerID", warming ? "containerd://warm" : runningId).put("restartCount", warming ? 0 : restartCount);
            main.putObject("state").putObject("running").put("startedAt", "2026-12-02T00:00:00Z");
            return pod;
        }

        private int port(ServiceKey key) {
            return key.name().endsWith("-tenant-entry") ? 18128 : 8080;
        }

        private String selectedApp(ServiceKey key) { return key.name().replaceFirst("-tenant-entry$", ""); }

        private ObjectNode object(String version, String kind, String namespace, String name, String uid, String rv) {
            var document = JSON.createObjectNode().put("apiVersion", version).put("kind", kind);
            document.putObject("metadata").put("namespace", namespace).put("name", name).put("uid", uid).put("resourceVersion", rv);
            return document;
        }
    }
}
