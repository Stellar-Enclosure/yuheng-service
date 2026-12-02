package top.egon.cola.component.yuheng.admin.tenantingress.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayKubernetesClient.ServiceKey;
import top.egon.cola.component.yuheng.admin.tenantingress.config.TenantIngressPublisherProperties;
import top.egon.cola.component.yuheng.admin.tenantingress.config.TenantIngressPublisherProperties.ServiceEndpointBO;
import top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO;
import top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.InstanceAckDTO;
import top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.ServiceEvidenceDTO;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressEndpointService.EndpointInstanceBO;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressEndpointService.EndpointInventoryBO;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressEndpointService.EndpointServiceBO;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressRouteRenderer.BackendBO;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressRouteRenderer.RenderedReleaseBO;
import top.egon.cola.platform.tianquan.shoubing.starter.ingress.TenantIngressFormats;
import top.egon.cola.platform.tianquan.shoubing.starter.ingress.TenantIngressReceiverEnum;
import top.egon.cola.platform.tianquan.shoubing.starter.ingress.TenantIngressSnapshotStateEnum;
import top.egon.cola.platform.tianquan.shoubing.starter.ingress.dto.TenantIngressPreloadAckQueryDTO;
import top.egon.cola.platform.tianquan.shoubing.starter.ingress.dto.TenantIngressPreloadAckResult;
import top.egon.cola.platform.tianquan.shoubing.starter.ingress.dto.TenantIngressSnapshotKnownDTO;

import java.net.InetAddress;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Read exact per-process acknowledgements, batching all requested targets on each observed ready Pod. */
@Slf4j
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public final class TenantIngressReplicaAckService {
    private static final String PATH = "/internal/v1/tenant-ingress/preload-acks:resolve";
    private static final String SCOPE = "service:tenant-ingress:ack";
    private static final int CONTROL_PORT = 18_129;
    private static final int MAX_BODY = 256 * 1024;
    private static final int MAX_TUPLES = 1000;
    private static final int MAX_READY_MEMBERS = 128;
    private static final int MAX_CONCURRENT_ACKS = 8;
    private static final long MAX_LEASE_MILLIS = 15_000;
    private static final long SINGLE_REQUEST_NANOS = Duration.ofSeconds(5).toNanos();
    private static final Pattern DIGEST = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern UID = Pattern.compile(TenantIngressPreloadAckQueryDTO.POD_UID_PATTERN);
    private static final Pattern EPOCH = Pattern.compile(TenantIngressPreloadAckQueryDTO.UUID_PATTERN);
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]+(?:[.][A-Za-z0-9_-]+){2}");
    private static final Map<String, TenantIngressReceiverEnum> RECEIVERS = Map.of(
            "tianshu-admin-tenant-entry", TenantIngressReceiverEnum.TIANSHU,
            "tianquan-jianshen-tenant-entry", TenantIngressReceiverEnum.JIANSHEN,
            "tianquan-shoubing-tenant-entry", TenantIngressReceiverEnum.SHOUBING,
            "yaoguang-tenant-entry", TenantIngressReceiverEnum.YAOGUANG,
            "yuheng-admin-tenant-entry", TenantIngressReceiverEnum.YUHENG);

    @Qualifier("tenantIngressPublisherProperties") private final TenantIngressPublisherProperties properties;
    @Qualifier("tenantIngressHttpsClient") private final TenantIngressHttpsClient https;
    @Qualifier("tenantIngressPublisherServiceTokens") private final TenantIngressPublisherTokenProvider tokens;
    @Qualifier("jacksonObjectMapper") private final ObjectMapper objectMapper;
    @Qualifier("tenantIngressPublisherClock") private final Clock clock;

    @Getter(value = AccessLevel.PRIVATE, lazy = true)
    private final ObjectMapper strictJson = TenantIngressPublicationDTO.strictMapper(objectMapper);
    private int controlPort = CONTROL_PORT;

    TenantIngressReplicaAckService(TenantIngressPublisherProperties properties, TenantIngressHttpsClient https,
            TenantIngressPublisherTokenProvider tokens, ObjectMapper json, Clock clock, int controlPort) {
        this(properties, https, tokens, json, clock);
        this.controlPort = controlPort;
        initialize();
    }

    @PostConstruct
    void initialize() { getStrictJson(); }

    public AckObservationBO acknowledge(RenderedReleaseBO rendered, EndpointInventoryBO inventory, Duration remaining) {
        String code = rendered.release().bindingCode();
        return acknowledgeAll(List.of(rendered), Map.of(code, inventory), remaining).get(code);
    }

    public Map<String, AckObservationBO> acknowledgeAll(List<RenderedReleaseBO> rendered,
            Map<String, EndpointInventoryBO> inventoryByCode, Duration remaining) {
        if (remaining == null || !remaining.isPositive() || remaining.compareTo(Duration.ofSeconds(60)) > 0
                || rendered.isEmpty() || rendered.size() > 100) throw invalid();
        long deadline = System.nanoTime() + remaining.toNanos();
        var batches = new LinkedHashMap<PodRequestBO, Set<TenantIngressSnapshotKnownDTO>>();
        Map<String, TargetRequestBO> targets = group(rendered, inventoryByCode, batches);
        Map<PodRequestBO, PodAckBO> acknowledgements = collect(batches, deadline);
        var evidence = new LinkedHashMap<String, AckObservationBO>();
        targets.forEach((code, target) -> evidence.put(code, project(target, acknowledgements)));
        if (evidence.values().stream().anyMatch(proof -> !proof.isFresh())) throw invalid();
        return Map.copyOf(evidence);
    }

    private Map<String, TargetRequestBO> group(List<RenderedReleaseBO> rendered,
            Map<String, EndpointInventoryBO> inventoryByCode,
            Map<PodRequestBO, Set<TenantIngressSnapshotKnownDTO>> batches) {
        var targets = new LinkedHashMap<String, TargetRequestBO>();
        var latestServices = new LinkedHashMap<ServiceKey, EndpointServiceBO>();
        var latestPods = new LinkedHashMap<String, PodRequestBO>();
        for (var target : rendered) {
            var release = target.release();
            String code = release.bindingCode();
            if (targets.containsKey(code)) throw invalid();
            if (!release.enabled()) {
                targets.put(code, new TargetRequestBO(null, List.of()));
                continue;
            }
            var inventory = inventoryByCode.get(code);
            if (inventory == null || !inventory.ready() || target.leaseServices().isEmpty()) throw invalid();
            String host = code + TenantIngressRouteRenderer.HOST_SUFFIX;
            if (!TenantIngressFormats.appHost(host) || release.revision() < 1 || release.fence() < 1
                    || release.digest() == null || !DIGEST.matcher(release.digest()).matches()) throw invalid();
            var known = new TenantIngressSnapshotKnownDTO(host, Long.toString(release.revision()), release.digest(),
                    Long.toString(release.fence()));
            var serviceRequests = new ArrayList<ServiceRequestBO>();
            for (BackendBO backend : target.leaseServices().stream().sorted(Comparator.comparing(BackendBO::name)).toList()) {
                var service = new ServiceKey(backend.namespace(), backend.name());
                var facts = inventory.services().get(service);
                var receiver = RECEIVERS.get(service.name());
                if (backend.port() != TenantIngressRouteRenderer.LEASE_PORT || receiver == null || facts == null
                        || differs(latestServices.putIfAbsent(service, facts), facts)) throw invalid();
                var endpoints = inventory.receivers().getOrDefault(service, List.of()).stream()
                        .filter(EndpointInstanceBO::ready).sorted(Comparator.comparing(EndpointInstanceBO::podUid)).toList();
                if (endpoints.isEmpty() || endpoints.size() > MAX_READY_MEMBERS) throw invalid();
                var pods = new LinkedHashSet<PodRequestBO>();
                for (EndpointInstanceBO endpoint : endpoints) {
                    var pod = new PodRequestBO(service, receiver, endpoint);
                    if (endpoint.containerId() == null || endpoint.containerId().isBlank() || endpoint.restartCount() < 0
                            || !service.namespace().equals(endpoint.namespace()) || endpoint.podUid() == null
                            || !UID.matcher(endpoint.podUid()).matches() || !pods.add(pod)
                            || differs(latestPods.putIfAbsent(endpoint.podUid(), pod), pod)) throw invalid();
                    batches.computeIfAbsent(pod, ignored -> new LinkedHashSet<>()).add(known);
                }
                serviceRequests.add(new ServiceRequestBO(service, facts, List.copyOf(pods)));
            }
            targets.put(code, new TargetRequestBO(known, serviceRequests));
        }
        return targets;
    }

    private Map<PodRequestBO, PodAckBO> collect(Map<PodRequestBO, Set<TenantIngressSnapshotKnownDTO>> batches, long deadline) {
        if (batches.isEmpty()) return Map.of();
        var requests = batches.entrySet().stream().<Callable<PodAckBO>>map(entry -> () -> call(entry.getKey(),
                entry.getValue(), deadline)).toList();
        var result = new LinkedHashMap<PodRequestBO, PodAckBO>();
        try (var workers = Executors.newFixedThreadPool(MAX_CONCURRENT_ACKS,
                Thread.ofVirtual().name("tenant-ingress-ack-", 0).factory())) {
            for (var response : workers.invokeAll(requests, timeLeft(deadline).toNanos(), TimeUnit.NANOSECONDS)) {
                var entry = response.get();
                result.put(entry.pod(), entry);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw invalid();
        } catch (Exception unavailable) {
            log.debug("Tenant ingress publisher ACK batch unavailable: {}", unavailable.getClass().getSimpleName());
            throw invalid();
        }
        return result;
    }

    private PodAckBO call(PodRequestBO pod, Set<TenantIngressSnapshotKnownDTO> known, long batchDeadline) throws Exception {
        if (known.size() > MAX_TUPLES) throw invalid();
        var controlled = properties.getReceivers().get(pod.receiver());
        if (controlled == null || !TenantIngressHttpsClient.isDnsName(controlled.getControlHost())) throw invalid();
        long requestDeadline = System.nanoTime() + Math.min(SINGLE_REQUEST_NANOS, timeLeft(batchDeadline).toNanos());
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(boundToken(controlled, requestDeadline));
        String nonce = UUID.randomUUID().toString();
        ObjectMapper json = getStrictJson();
        byte[] bytes = json.writeValueAsBytes(new TenantIngressPreloadAckQueryDTO(nonce,
                pod.endpoint().podUid(), List.copyOf(known)));
        if (bytes.length > MAX_BODY) throw invalid();
        var host = controlled.getControlHost();
        URI uri = URI.create("https://" + host + ":" + controlPort + PATH);
        long requestedAt = System.nanoTime();
        var response = https.exchange(uri, InetAddress.ofLiteral(pod.endpoint().address()), controlled.getSslBundle(),
                HttpMethod.POST, headers, bytes, timeLeft(requestDeadline), MAX_BODY);
        if (response.status() == 401) tokens.invalidate(controlled, SCOPE, timeLeft(requestDeadline));
        if (response.status() != 200 || response.headers().getContentType() == null
                || !MediaType.APPLICATION_JSON.isCompatibleWith(response.headers().getContentType())) throw invalid();
        var raw = json.readTree(response.body());
        if (!raw.isObject() || raw.size() != 5 || !raw.path("remainingMillis").isIntegralNumber()
                || !raw.path("remainingMillis").canConvertToLong() || !raw.path("entries").isArray()
                || raw.path("entries").size() > MAX_TUPLES) throw invalid();
        var reply = json.treeToValue(raw, TenantIngressPreloadAckResult.class);
        String prefix = pod.endpoint().podUid() + ":";
        if (!nonce.equals(reply.nonce()) || !pod.receiver().name().equals(reply.receiver()) || reply.instanceId() == null
                || !reply.instanceId().startsWith(prefix) || !EPOCH.matcher(reply.instanceId().substring(prefix.length())).matches()
                || reply.remainingMillis() < 1 || reply.remainingMillis() > MAX_LEASE_MILLIS) throw invalid();
        requireEntries(reply, known);
        long expiresAt = requestedAt + TimeUnit.MILLISECONDS.toNanos(reply.remainingMillis());
        return new PodAckBO(pod, reply, expiresAt);
    }

    private String boundToken(ServiceEndpointBO controlled, long deadline) {
        String token = tokens.bearer(controlled, SCOPE, timeLeft(deadline));
        if (token == null || token.length() > 8192 || !TOKEN.matcher(token).matches()) throw invalid();
        return token;
    }

    private static void requireEntries(TenantIngressPreloadAckResult reply, Set<TenantIngressSnapshotKnownDTO> known) {
        var missing = new LinkedHashSet<>(known);
        for (var entry : reply.entries()) {
            if (entry.state() != TenantIngressSnapshotStateEnum.PREPARED && entry.state() != TenantIngressSnapshotStateEnum.SERVING
                    || !missing.remove(new TenantIngressSnapshotKnownDTO(entry.host(), entry.revision(), entry.digest(),
                            entry.fence()))) throw invalid();
        }
        if (!missing.isEmpty()) throw invalid();
    }

    private AckObservationBO project(TargetRequestBO target, Map<PodRequestBO, PodAckBO> acknowledgements) {
        var projections = new ArrayList<ServiceEvidenceDTO>();
        var instanceIds = new LinkedHashMap<String, String>();
        long expiresAt = Long.MAX_VALUE;
        var time = clock.instant();
        long observedAtNanos = System.nanoTime();
        for (var service : target.services()) {
            var acks = new ArrayList<InstanceAckDTO>();
            for (var pod : service.pods()) {
                var proof = acknowledgements.get(pod);
                if (proof == null) throw invalid();
                expiresAt = earliest(expiresAt, proof.expiresAtNanos(), observedAtNanos);
                long remaining = TimeUnit.NANOSECONDS.toMillis(proof.expiresAtNanos() - observedAtNanos);
                if (remaining < 1 || instanceIds.putIfAbsent(pod.endpoint().podUid(), proof.reply().instanceId()) != null) {
                    throw invalid();
                }
                var known = target.tuple();
                acks.add(new InstanceAckDTO(proof.reply().nonce(), proof.reply().instanceId(), proof.reply().receiver(),
                        known.host(), known.revision(), known.digest(), known.fence(), remaining, time));
            }
            projections.add(new ServiceEvidenceDTO(service.key().name(), service.info().uid(), service.info().resourceVersion(),
                    service.info().endpointSetDigest(), acks.stream().map(InstanceAckDTO::instanceId).toList(), acks));
        }
        return new AckObservationBO(projections, instanceIds, expiresAt);
    }

    private static boolean differs(Object previous, Object next) { return previous != null && !Objects.equals(previous, next); }

    private static long earliest(long left, long right, long now) {
        return left == Long.MAX_VALUE || right - now < left - now ? right : left;
    }

    private static Duration timeLeft(long deadline) {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) throw invalid();
        return Duration.ofNanos(remaining);
    }

    private static IllegalStateException invalid() { return new IllegalStateException("TENANT_INGRESS_ACK_INVALID"); }

    public record AckObservationBO(List<ServiceEvidenceDTO> services, Map<String, String> instanceIdsByPodUid,
            long expiresAtNanos) {
        public AckObservationBO {
            services = List.copyOf(services);
            instanceIdsByPodUid = Map.copyOf(instanceIdsByPodUid);
        }
        public boolean isFresh() { return expiresAtNanos == Long.MAX_VALUE || expiresAtNanos - System.nanoTime() > 0; }
    }

    private record PodRequestBO(ServiceKey service, TenantIngressReceiverEnum receiver, EndpointInstanceBO endpoint) { }
    private record PodAckBO(PodRequestBO pod, TenantIngressPreloadAckResult reply, long expiresAtNanos) { }
    private record ServiceRequestBO(ServiceKey key, EndpointServiceBO info, List<PodRequestBO> pods) { }
    private record TargetRequestBO(TenantIngressSnapshotKnownDTO tuple, List<ServiceRequestBO> services) { }
}
