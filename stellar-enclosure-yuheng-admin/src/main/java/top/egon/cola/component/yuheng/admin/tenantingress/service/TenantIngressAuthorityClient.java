package top.egon.cola.component.yuheng.admin.tenantingress.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import top.egon.cola.component.common.core.validation.ValidationUtils;
import top.egon.cola.component.yuheng.admin.tenantingress.config.TenantIngressPublisherProperties;
import top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO;
import top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.CurrentTargetResult;
import top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.ReportCommand;
import top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.ReportResult;
import top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.ResolveResult;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressHttpsClient.ResponseBO;
import top.egon.cola.platform.tianquan.shoubing.starter.ingress.TenantIngressFormats;
import top.egon.cola.platform.tianquan.shoubing.starter.ingress.TenantIngressMaterialCodec;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import static top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressPublisherServiceTokens.ROUTE_READ;
import static top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressPublisherServiceTokens.ROUTE_REPORT;

@Slf4j
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public final class TenantIngressAuthorityClient {
    private static final String RESOLVE = "/internal/v1/tenant-ingress/route-publications:resolve";
    private static final String REPORT = "/internal/v1/tenant-ingress/route-publications:report";
    private static final byte[] EMPTY_OBJECT = "{}".getBytes(StandardCharsets.UTF_8);
    private static final int MAX_BYTES = 32 * 1024 * 1024;
    private static final Duration REQUEST_LIMIT = Duration.ofSeconds(5);
    private static final Duration MAX_AGE = Duration.ofSeconds(10);
    private static final Duration CLOCK_TOLERANCE = Duration.ofSeconds(2);
    private static final Duration DRAIN = Duration.ofSeconds(18);
    private static final Pattern REPORT_ID = Pattern.compile("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    private static final Pattern DIGEST = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern BINDING_CODE = Pattern.compile("[a-z][a-z0-9-]{1,30}[a-z0-9]");
    private static final Set<String> WEB_APPS = Set.of("portal", "tianquan-jianshen", "yuheng", "tianshu");
    private static final Set<String> HEAD_STATES = Set.of("PUBLISHING", "FAILED", "SUCCESS");
    private static final Set<String> PRIOR_STATES = Set.of("PREPARED", "SERVING", "REVOKED");
    private static final Set<String> CONFLICTS = Set.of("TENANT_INGRESS_ROUTE_REPORT_STALE",
            "TENANT_INGRESS_ROUTE_DRAIN_INCOMPLETE", "TENANT_INGRESS_ROUTE_EVIDENCE_INVALID");

    private final TenantIngressPublisherProperties props;
    @Qualifier("tenantIngressHttpsClient") private final TenantIngressHttpsClient https;
    @Qualifier("tenantIngressPublisherServiceTokens") private final TenantIngressPublisherTokenProvider tokens;
    @Qualifier("jacksonObjectMapper") private final ObjectMapper json;
    @Qualifier("tenantIngressPublisherClock") private final Clock clock;
    @Qualifier("egonColaValidationUtils") private final ValidationUtils validation;

    public ResolveResult resolve(Duration budget) {
        var call = CallBudgetBO.start(budget);
        var strict = TenantIngressPublicationDTO.strictMapper(json);
        try {
            var raw = readJson(strict, exchange(RESOLVE, ROUTE_READ, EMPTY_OBJECT, call));
            verifyResolveShape(raw);
            var resolved = validation.validate(strict.treeToValue(raw, ResolveResult.class));
            verifyCurrentHead(resolved);
            call.remaining();
            return resolved;
        } catch (AuthorityException failure) {
            throw failure;
        } catch (IOException | RuntimeException malformed) {
            log.debug("Tenant ingress authority resolve invalid: {}", malformed.getClass().getSimpleName());
            throw invalid();
        }
    }

    public ReportResult report(ReportCommand command, Duration budget) {
        var call = CallBudgetBO.start(budget);
        var strict = TenantIngressPublicationDTO.strictMapper(json);
        try {
            verifyCommand(validation.validate(command));
            byte[] request = strict.writeValueAsBytes(command);
            var raw = readJson(strict, exchange(REPORT, ROUTE_REPORT, request, call));
            requireFields(raw, "reportId", "state", "drainNotBefore");
            if (!raw.get("drainNotBefore").isNull()) requireUtc(raw.get("drainNotBefore"));
            var reply = validation.validate(strict.treeToValue(raw, ReportResult.class));
            verifyReport(command, reply);
            call.remaining();
            return reply;
        } catch (AuthorityException failure) {
            throw failure;
        } catch (IOException | RuntimeException malformed) {
            log.debug("Tenant ingress authority report invalid: {}", malformed.getClass().getSimpleName());
            throw invalid();
        }
    }

    private ResponseBO exchange(String path, String scope, byte[] body, CallBudgetBO call) {
        var endpoint = props.getAuthority();
        URI resolve = endpoint.getUrl();
        require(resolve != null && "https".equals(resolve.getScheme()) && TenantIngressHttpsClient.isDnsName(resolve.getHost())
                && RESOLVE.equals(resolve.getRawPath()) && resolve.getRawQuery() == null
                && resolve.getRawUserInfo() == null && resolve.getRawFragment() == null && resolve.equals(resolve.normalize()));
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setAccept(List.of(MediaType.APPLICATION_JSON));
        ResponseBO reply;
        try {
            headers.setBearerAuth(tokens.bearer(endpoint, scope, call.remaining()));
            reply = https.exchange(resolve.resolve(path), null, endpoint.getSslBundle(), HttpMethod.POST, headers,
                    body, call.remaining(), MAX_BYTES);
        } catch (RuntimeException failure) {
            log.debug("Tenant ingress authority request unavailable: {}", failure.getClass().getSimpleName());
            throw unavailable();
        }
        if (reply.status() == 200) return reply;
        if (reply.status() == 401) {
            try {
                tokens.invalidate(endpoint, scope, call.remaining());
            } catch (RuntimeException failure) {
                log.debug("Tenant ingress authority token could not be evicted: {}", failure.getClass().getSimpleName());
            }
        }
        throw failure(reply);
    }

    private AuthorityException failure(ResponseBO reply) {
        if (reply.status() == 409) {
            try {
                var raw = readJson(TenantIngressPublicationDTO.strictMapper(json), reply);
                String code = raw.path("code").textValue();
                if (code != null && CONFLICTS.contains(code)) return new AuthorityException(409, code);
            } catch (IOException | RuntimeException ignored) {
                // Only the known, safe conflict codes are propagated to the reconciliation loop.
            }
        }
        return new AuthorityException(reply.status(), switch (reply.status()) {
            case 401 -> "TENANT_INGRESS_AUTHORITY_UNAUTHENTICATED";
            case 403 -> "TENANT_INGRESS_AUTHORITY_FORBIDDEN";
            case 409 -> "TENANT_INGRESS_AUTHORITY_CONFLICT";
            default -> "TENANT_INGRESS_AUTHORITY_UNAVAILABLE";
        });
    }

    private static JsonNode readJson(ObjectMapper strict, ResponseBO reply) throws IOException {
        var contentTypes = reply.headers().get(HttpHeaders.CONTENT_TYPE);
        require(contentTypes != null && contentTypes.size() == 1);
        var contentType = MediaType.parseMediaType(contentTypes.getFirst());
        require("application".equals(contentType.getType()) && "json".equals(contentType.getSubtype())
                && (contentType.getCharset() == null || StandardCharsets.UTF_8.equals(contentType.getCharset())));
        try (var body = new InputStreamReader(new ByteArrayInputStream(reply.body()), StandardCharsets.UTF_8.newDecoder())) {
            var raw = strict.readTree(body);
            require(raw != null && raw.isObject());
            return raw;
        }
    }

    private static void verifyResolveShape(JsonNode raw) {
        requireFields(raw, "issuedAt", "environment", "changeId", "revision", "attempt", "state", "requestDigest", "targets");
        requireUtc(raw.get("issuedAt"));
        require(raw.get("attempt").isNull() || raw.get("attempt").isIntegralNumber());
        require(raw.get("targets").isArray() && raw.get("targets").size() <= 100);
        for (var target : raw.get("targets")) {
            requireFields(target, "code", "host", "authHost", "enabled", "fence", "applications", "snapshot", "prior");
            require(target.get("enabled").isBoolean());
            var snapshot = target.get("snapshot");
            if (!snapshot.isNull()) requireFields(snapshot, "revision", "digest", "state", "material");
            require(target.get("prior").isArray() && target.get("prior").size() <= 1_000);
            for (var prior : target.get("prior")) {
                requireFields(prior, "revision", "fence", "digest", "state", "drainObservedAt", "drainNotBefore");
                if (!prior.get("drainObservedAt").isNull()) requireUtc(prior.get("drainObservedAt"));
                if (!prior.get("drainNotBefore").isNull()) requireUtc(prior.get("drainNotBefore"));
            }
        }
    }

    private void verifyCurrentHead(ResolveResult resolved) {
        Instant now = clock.instant();
        require(props.getEnvironment().equals(resolved.environment()) && resolved.issuedAt() != null
                && !resolved.issuedAt().isBefore(now.minus(MAX_AGE)) && !resolved.issuedAt().isAfter(now.plus(CLOCK_TOLERANCE)));
        if (resolved.changeId() == null) {
            require(resolved.targets().isEmpty() && resolved.revision() == null && resolved.attempt() == null
                    && resolved.requestDigest() == null && resolved.state() == null);
            return;
        }
        TenantIngressFormats.positiveLong(resolved.changeId());
        long revision = TenantIngressFormats.positiveLong(resolved.revision());
        require(resolved.attempt() != null && resolved.attempt() > 0 && contained(HEAD_STATES, resolved.state())
                && digest(resolved.requestDigest()));
        var codes = new HashSet<String>();
        var identities = new HashSet<String>();
        var codec = new TenantIngressMaterialCodec(json);
        require(!resolved.targets().isEmpty());
        int retained = 0;
        for (var target : resolved.targets()) {
            retained += target.prior().size() + (target.snapshot() == null ? 0 : 1);
            if ("SUCCESS".equals(resolved.state()) && target.enabled()) {
                require(target.snapshot() != null && "SERVING".equals(target.snapshot().state()));
            }
            verifyTarget(target, revision, codes, identities, codec);
        }
        require(retained <= 1_000);
    }

    private static void verifyTarget(CurrentTargetResult target, long revision, Set<String> codes, Set<String> identities,
            TenantIngressMaterialCodec codec) {
        require(target.code() != null && BINDING_CODE.matcher(target.code()).matches() && !target.code().startsWith("auth-")
                && codes.add(target.code()) && TenantIngressFormats.appHost(target.host())
                && (target.code() + TenantIngressRouteRenderer.HOST_SUFFIX).equals(target.host())
                && ("auth-" + target.host()).equals(target.authHost()));
        long fence = TenantIngressFormats.positiveLong(target.fence());
        var apps = new HashSet<>(target.applications());
        require(apps.size() == target.applications().size() && WEB_APPS.containsAll(apps)
                && (!target.enabled() || apps.contains("portal")));
        var snapshot = target.snapshot();
        if (snapshot != null) {
            require(target.enabled() && TenantIngressFormats.positiveLong(snapshot.revision()) == revision
                    && contained(Set.of("PREPARED", "SERVING"), snapshot.state()) && digest(snapshot.digest()));
            var material = snapshot.material();
            var decoded = codec.decode(material);
            require(codec.digest(material).equals(snapshot.digest()) && target.host().equals(decoded.host())
                    && target.authHost().equals(decoded.authHost()) && snapshot.revision().equals(decoded.revision())
                    && apps.equals(decoded.configs().keySet()) && identities.add(decoded.identityTenantId()));
        }
        var priorRevisions = new HashSet<Long>();
        for (var prior : target.prior()) {
            long older = TenantIngressFormats.positiveLong(prior.revision());
            long olderFence = TenantIngressFormats.positiveLong(prior.fence());
            require(older < revision && priorRevisions.add(older) && olderFence <= fence
                    && contained(PRIOR_STATES, prior.state()) && digest(prior.digest())
                    && (olderFence == fence && target.enabled() || "REVOKED".equals(prior.state())));
            if (prior.drainObservedAt() == null) {
                require(prior.drainNotBefore() == null);
            } else {
                require("REVOKED".equals(prior.state()) && prior.drainObservedAt().plus(DRAIN).equals(prior.drainNotBefore()));
            }
        }
    }

    private static void verifyCommand(ReportCommand command) {
        require(command.reportId() != null && REPORT_ID.matcher(command.reportId()).matches() && command.action() != null
                && command.observedAt() != null && command.attempt() != null && command.attempt() > 0);
        TenantIngressFormats.positiveLong(command.changeId());
        TenantIngressFormats.positiveLong(command.revision());
        boolean historical = switch (command.action()) {
            case STOP_RENEWAL, RETIRE -> true;
            case FINALIZE, OBSERVE -> false;
        };
        require(historical == (command.history() != null)
                && !command.targets().isEmpty() && command.targets().size() <= (historical ? 1 : 100));
    }

    private static void verifyReport(ReportCommand command, ReportResult reply) {
        require(command.reportId().equals(reply.reportId()) && reply.state() != null);
        boolean acceptable = switch (command.action()) {
            case FINALIZE -> contained(Set.of("SUCCESS", "FAILED"), reply.state());
            case OBSERVE -> "FAILED".equals(reply.state());
            case STOP_RENEWAL -> contained(Set.of("REVOKED", "DRAINING", "RETIRED"), reply.state());
            case RETIRE -> "RETIRED".equals(reply.state());
        };
        boolean drained = "DRAINING".equals(reply.state()) || "RETIRED".equals(reply.state());
        require(acceptable && drained == (reply.drainNotBefore() != null));
    }

    private static void requireFields(JsonNode node, String... names) {
        require(node.isObject() && node.size() == names.length);
        for (String name : names) require(node.has(name));
    }

    private static void requireUtc(JsonNode node) {
        require(node.isTextual() && node.textValue().endsWith("Z"));
    }

    private static boolean digest(String value) {
        return value != null && DIGEST.matcher(value).matches();
    }

    private static boolean contained(Set<String> values, String value) { return value != null && values.contains(value); }

    private static void require(boolean valid) { if (!valid) throw invalid(); }

    private static AuthorityException invalid() { return new AuthorityException(502, "TENANT_INGRESS_AUTHORITY_EVIDENCE_INVALID"); }

    private static AuthorityException unavailable() { return new AuthorityException(503, "TENANT_INGRESS_AUTHORITY_UNAVAILABLE"); }

    public static final class AuthorityException extends RuntimeException {
        private final int status;

        AuthorityException(int status, String code) {
            super(code);
            this.status = status;
        }

        public int status() { return status; }
        public String code() { return getMessage(); }
    }

    private record CallBudgetBO(long started, Duration budget) {
        static CallBudgetBO start(Duration requested) {
            if (requested == null || !requested.isPositive()) throw unavailable();
            return new CallBudgetBO(System.nanoTime(), requested.compareTo(REQUEST_LIMIT) > 0 ? REQUEST_LIMIT : requested);
        }

        Duration remaining() {
            long left = budget.toNanos() - (System.nanoTime() - started);
            if (left <= 0) throw unavailable();
            return Duration.ofNanos(left);
        }
    }
}
