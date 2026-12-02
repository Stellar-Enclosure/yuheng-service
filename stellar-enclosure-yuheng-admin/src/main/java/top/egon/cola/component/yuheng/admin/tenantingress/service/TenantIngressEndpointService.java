package top.egon.cola.component.yuheng.admin.tenantingress.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayKubernetesClient;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayKubernetesClient.Failure;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayKubernetesClient.ServiceKey;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressRouteRenderer.BackendBO;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressRouteRenderer.RenderedReleaseBO;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressRouteRenderer.LEASE_PORT;
import static top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressRouteRenderer.sha256;

/** Reports Service membership and the current running Pod process without trusting a Service-load-balanced sample. */
@Slf4j
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public final class TenantIngressEndpointService {
    private static final int MAX_SLICES_PER_SERVICE = 128;
    private static final int MAX_ENDPOINTS_PER_SERVICE = 1000;
    private static final String APP_LABEL = "app.kubernetes.io/name";
    private static final String APP_CONTAINER = "application";
    private static final Comparator<BackendBO> BACKEND_ORDER = Comparator.comparing(BackendBO::namespace)
            .thenComparing(BackendBO::name).thenComparingInt(BackendBO::port);
    @NonNull @Qualifier("tenantIngressGatewayKubernetesClient") private final GatewayKubernetesClient kubernetes;
    @NonNull @Qualifier("jacksonObjectMapper") private final ObjectMapper json;

    public EndpointInventoryBO inventory(RenderedReleaseBO release) {
        return inventory(List.of(release));
    }

    /** Observe the union once. Shared services do not need another Kubernetes query for every tenant. */
    public EndpointInventoryBO inventory(Collection<RenderedReleaseBO> releases) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("TENANT_INGRESS_KUBERNETES_IN_TRANSACTION");
        }
        List<BackendBO> backends = releases.stream().flatMap(release -> release.backendServices().stream())
                .distinct().sorted(BACKEND_ORDER).toList();
        Map<ServiceKey, List<EndpointInstanceBO>> receivers = new LinkedHashMap<>();
        Map<ServiceKey, EndpointServiceBO> services = new LinkedHashMap<>();
        ArrayNode membershipProof = json.createArrayNode();
        boolean ready = true;
        for (BackendBO backend : backends) {
            var key = new ServiceKey(backend.namespace(), backend.name());
            try {
                ServiceViewBO service = inspectService(backend, key);
                services.put(key, service.evidence());
                if (backend.port() == LEASE_PORT) receivers.put(key, service.receivers());
                ObjectNode proof = membershipProof.addObject().put("namespace", key.namespace()).put("service", key.name())
                        .put("uid", service.evidence().uid()).put("resourceVersion", service.evidence().resourceVersion())
                        .put("endpointSetDigest", service.evidence().endpointSetDigest()).put("ready", service.ready());
                proof.set("selector", json.valueToTree(new TreeMap<>(service.evidence().selector())));
                ready &= service.ready();
            } catch (Failure | IllegalArgumentException invalid) {
                ready = false;
                membershipProof.addObject().put("namespace", key.namespace()).put("service", key.name()).put("valid", false);
                log.debug("Tenant ingress endpoint observation is incomplete. service={}/{}", key.namespace(), key.name());
            }
        }
        return new EndpointInventoryBO(digest(membershipProof), ready, receivers, services);
    }

    private ServiceViewBO inspectService(BackendBO backend, ServiceKey key) {
        JsonNode service = kubernetes.getService(key);
        JsonNode spec = service.path("spec");
        String uid = token(service.at("/metadata/uid"), 128);
        String resourceVersion = token(service.at("/metadata/resourceVersion"), 256);
        if (!"ClusterIP".equals(spec.path("type").asText("ClusterIP"))
                || !spec.path("clusterIP").isTextual() || "None".equals(spec.path("clusterIP").asText())
                || !spec.path("externalIPs").isMissingNode() && !spec.path("externalIPs").isEmpty()
                || !spec.path("publishNotReadyAddresses").isMissingNode()
                    && (!spec.path("publishNotReadyAddresses").isBoolean() || spec.path("publishNotReadyAddresses").booleanValue())) {
            throw invalid();
        }
        Map<String, String> selectors = selector(backend, spec.path("selector"));
        String port = servicePort(backend, spec.path("ports"));
        var sliceList = kubernetes.listEndpointSlices(key);
        if (sliceList.items().size() > MAX_SLICES_PER_SERVICE) throw invalid();
        Map<String, SliceMemberBO> members = new TreeMap<>();
        for (JsonNode slice : sliceList.items()) readSlice(backend, key, uid, port, slice, members);

        List<EndpointInstanceBO> processes = new ArrayList<>();
        ArrayNode proof = json.createArrayNode();
        boolean anyReady = false;
        Set<String> assignedAddresses = new HashSet<>();
        for (var member : members.values()) {
            if (member.addresses().stream().anyMatch(address -> !assignedAddresses.add(address))) throw invalid();
            ObjectNode fact = proof.addObject().put("pod", member.name()).put("uid", member.uid()).put("sliceReady", member.ready());
            fact.set("addresses", json.valueToTree(member.addresses()));
            boolean ready = member.ready();
            if (backend.port() == LEASE_PORT) {
                var endpoint = currentProcess(key, selectors, member);
                processes.add(endpoint);
                fact.put("containerId", endpoint.containerId()).put("restartCount", endpoint.restartCount());
                ready = endpoint.ready();
            }
            fact.put("ready", ready);
            anyReady |= ready;
        }
        var evidence = new EndpointServiceBO(uid, resourceVersion, selectors, digest(proof));
        return new ServiceViewBO(evidence, processes, anyReady);
    }

    private static Map<String, String> selector(BackendBO backend, JsonNode node) {
        if (!node.isObject() || node.isEmpty() || node.size() > 32) throw invalid();
        Map<String, String> labels = new TreeMap<>();
        node.fields().forEachRemaining(field -> {
            if (field.getKey().isEmpty() || field.getKey().length() > 253) throw invalid();
            labels.put(field.getKey(), token(field.getValue(), 128));
        });
        String expected = backend.port() == LEASE_PORT ? backend.name().replaceFirst("-tenant-entry$", "") : backend.name();
        if (!expected.equals(labels.get(APP_LABEL))) throw invalid();
        return labels;
    }

    private static String servicePort(BackendBO backend, JsonNode ports) {
        if (!ports.isArray() || ports.isEmpty() || ports.size() > 32) throw invalid();
        String name = null;
        for (JsonNode port : ports) {
            if (!integer(port.path("port"), backend.port())) continue;
            String found = token(port.path("name"), 63);
            JsonNode target = port.path("targetPort");
            boolean fixedNamedStatic = "tianquan-shoubing-web".equals(backend.name()) && backend.port() == 8080
                    && "http".equals(target.asText()) && "http".equals(found);
            if (name != null || !tcpHttp(port) || !(integer(target, backend.port()) || fixedNamedStatic) || port.path("nodePort").asInt(0) != 0) {
                throw invalid();
            }
            name = found;
        }
        if (name == null) throw invalid();
        return name;
    }

    private static void readSlice(BackendBO backend, ServiceKey key, String serviceUid, String portName,
            JsonNode slice, Map<String, SliceMemberBO> members) {
        if (!"EndpointSlice".equals(slice.path("kind").asText()) || !key.namespace().equals(slice.at("/metadata/namespace").asText())
                || !key.name().equals(slice.at("/metadata/labels/kubernetes.io~1service-name").asText())) throw invalid();
        int owners = 0;
        for (JsonNode owner : slice.at("/metadata/ownerReferences")) {
            if ("Service".equals(owner.path("kind").asText()) && "v1".equals(owner.path("apiVersion").asText())
                    && key.name().equals(owner.path("name").asText()) && serviceUid.equals(owner.path("uid").asText())) owners++;
        }
        String family = slice.path("addressType").asText();
        JsonNode ports = slice.path("ports");
        if (owners != 1 || !("IPv4".equals(family) || "IPv6".equals(family)) || !ports.isArray() || ports.size() != 1
                || !integer(ports.get(0).path("port"), backend.port()) || !portName.equals(ports.get(0).path("name").asText())
                || !tcpHttp(ports.get(0))) throw invalid();
        JsonNode endpoints = slice.path("endpoints");
        if (!endpoints.isArray() || endpoints.size() > MAX_ENDPOINTS_PER_SERVICE) throw invalid();
        for (JsonNode endpoint : endpoints) {
            JsonNode conditions = endpoint.path("conditions");
            JsonNode readyValue = conditions.path("ready");
            // Kubernetes consumers may treat unspecified ready as ready. Do not silently exclude it from proof.
            if (!readyValue.isBoolean()) throw invalid();
            boolean ready = readyValue.booleanValue();
            if (readFlag(conditions, "terminating")) {
                if (ready) throw invalid();
                continue;
            }
            if (ready && conditions.hasNonNull("serving") && !readFlag(conditions, "serving")) throw invalid();
            JsonNode ref = endpoint.path("targetRef");
            if (!"Pod".equals(ref.path("kind").asText()) || !key.namespace().equals(ref.path("namespace").asText(key.namespace()))
                    || !"v1".equals(ref.path("apiVersion").asText("v1"))) throw invalid();
            String uid = token(ref.path("uid"), 128);
            String name = token(ref.path("name"), 253);
            JsonNode addresses = endpoint.path("addresses");
            if (!addresses.isArray() || addresses.isEmpty() || addresses.size() > 10) throw invalid();
            Set<String> ips = new TreeSet<>();
            for (JsonNode address : addresses) ips.add(ip(address, family));
            SliceMemberBO previous = members.get(uid);
            if (previous != null) {
                if (previous.ready() != ready || !previous.name().equals(name)) throw invalid();
                ips.addAll(previous.addresses());
            }
            if (members.size() >= MAX_ENDPOINTS_PER_SERVICE && previous == null) throw invalid();
            members.put(uid, new SliceMemberBO(name, uid, ready, List.copyOf(ips)));
        }
    }

    private EndpointInstanceBO currentProcess(ServiceKey service, Map<String, String> selectors, SliceMemberBO member) {
        JsonNode pod = kubernetes.getTenantIngressPod(service, member.name(), member.uid());
        JsonNode metadata = pod.path("metadata");
        if (!service.namespace().equals(metadata.path("namespace").asText()) || !member.uid().equals(metadata.path("uid").asText())
                || !member.name().equals(metadata.path("name").asText()) || metadata.hasNonNull("deletionTimestamp")
                || !selectors.entrySet().stream().allMatch(label -> label.getValue().equals(metadata.path("labels").path(label.getKey()).asText()))) {
            throw invalid();
        }
        JsonNode status = pod.path("status");
        Set<String> podAddresses = new TreeSet<>();
        for (JsonNode podIp : status.path("podIPs")) podAddresses.add(ip(podIp.path("ip"), null));
        if (status.hasNonNull("podIP")) podAddresses.add(ip(status.path("podIP"), null));
        if (!podAddresses.containsAll(member.addresses())) throw invalid();
        String container = null;
        int restartCount = 0;
        JsonNode main = exact(status.path("containerStatuses"), "name", APP_CONTAINER);
        if (main != null) {
            JsonNode count = main.path("restartCount");
            if (!count.isIntegralNumber() || !count.canConvertToInt() || count.intValue() < 0) throw invalid();
            restartCount = count.intValue();
            if (main.at("/state/running").isObject()) {
                container = token(main.path("containerID"), 256);
                if (!container.matches("[a-z][a-z0-9-]*://[A-Za-z0-9._-]+")) throw invalid();
            }
        }
        JsonNode condition = exact(status.path("conditions"), "type", "Ready");
        boolean podReady = "Running".equals(status.path("phase").asText()) && container != null
                && condition != null && "True".equals(condition.path("status").asText());
        // A still-ready EndpointSlice can receive gateway traffic even when the fresher Pod says otherwise.
        if (member.ready() && !podReady) throw invalid();
        return new EndpointInstanceBO(service.namespace(), member.name(), member.uid(), container,
                restartCount, member.addresses().getFirst(), member.ready());
    }

    private static JsonNode exact(JsonNode values, String field, String expected) {
        JsonNode found = null;
        for (JsonNode item : values) {
            if (!expected.equals(item.path(field).asText())) continue;
            if (found != null) throw invalid();
            found = item;
        }
        return found;
    }

    private static boolean tcpHttp(JsonNode port) {
        return "TCP".equals(port.path("protocol").asText("TCP"))
                && (!port.hasNonNull("appProtocol") || "http".equals(port.path("appProtocol").asText()));
    }

    private static boolean integer(JsonNode node, int expected) {
        return node.isIntegralNumber() && node.canConvertToInt() && node.intValue() == expected;
    }

    private static boolean readFlag(JsonNode conditions, String key) {
        var value = conditions.path(key);
        if (value.isMissingNode() || value.isNull()) return false;
        if (!value.isBoolean()) throw invalid();
        return value.booleanValue();
    }

    private static String ip(JsonNode node, String family) {
        String value = token(node, 64);
        if (value.contains("%") || value.contains("[") || value.contains("]")) throw invalid();
        InetAddress address = InetAddress.ofLiteral(value);
        if (family != null && ("IPv4".equals(family) != (address instanceof Inet4Address))) throw invalid();
        return address.getHostAddress();
    }

    private static String token(JsonNode node, int limit) {
        String value = node.textValue();
        if (value == null || value.isEmpty() || value.length() > limit || !value.chars().allMatch(c -> c >= 0x21 && c <= 0x7e)) throw invalid();
        return value;
    }

    private String digest(JsonNode canonical) {
        try { return sha256(json.writeValueAsBytes(canonical)); }
        catch (IOException serialization) { throw new IllegalStateException("TENANT_INGRESS_ENDPOINT_DIGEST_UNAVAILABLE"); }
    }

    private static IllegalArgumentException invalid() { return new IllegalArgumentException("TENANT_INGRESS_ENDPOINT_OBSERVATION_INVALID"); }

    public record EndpointInventoryBO(String digest, boolean ready, Map<ServiceKey, List<EndpointInstanceBO>> receivers,
            Map<ServiceKey, EndpointServiceBO> services) {
        public EndpointInventoryBO {
            Map<ServiceKey, List<EndpointInstanceBO>> copy = new LinkedHashMap<>();
            receivers.forEach((service, members) -> copy.put(service, List.copyOf(members)));
            receivers = Map.copyOf(copy);
            services = Map.copyOf(services);
        }
    }

    public record EndpointServiceBO(String uid, String resourceVersion, Map<String, String> selector, String endpointSetDigest) {
        public EndpointServiceBO { selector = Map.copyOf(selector); }
    }

    public record EndpointInstanceBO(String namespace, String podName, String podUid, String containerId,
            int restartCount, String address, boolean ready) { }

    private record SliceMemberBO(String name, String uid, boolean ready, List<String> addresses) { }
    private record ServiceViewBO(EndpointServiceBO evidence, List<EndpointInstanceBO> receivers, boolean ready) { }
}
