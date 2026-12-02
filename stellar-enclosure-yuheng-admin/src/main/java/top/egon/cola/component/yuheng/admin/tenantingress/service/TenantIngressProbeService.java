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
import top.egon.cola.component.yuheng.admin.tenantingress.config.TenantIngressPublisherProperties;
import top.egon.cola.component.yuheng.admin.tenantingress.config.TenantIngressPublisherProperties.ServiceEndpointBO;
import top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO;
import top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.CurrentTargetResult;
import top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.ProbeEvidenceDTO;
import top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.ProbeKindEnum;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressHttpsClient.ResponseBO;
import top.egon.cola.platform.tianquan.shoubing.starter.ingress.TenantIngressFormats;
import top.egon.cola.platform.tianquan.shoubing.starter.ingress.TenantIngressMaterialCodec;
import top.egon.cola.platform.tianquan.shoubing.starter.ingress.TenantIngressReceiverEnum;
import top.egon.cola.platform.tianquan.shoubing.starter.ingress.TenantIngressSnapshotVO;

import java.io.IOException;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.spec.RSAPublicKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.regex.Pattern;

import static top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.OutcomeEnum.PASSED;
import static top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.ProbeKindEnum.APP_DNS;
import static top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.ProbeKindEnum.APP_TLS;
import static top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.ProbeKindEnum.AUTH_DNS;
import static top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.ProbeKindEnum.AUTH_TLS;
import static top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.ProbeKindEnum.CONFIG;
import static top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.ProbeKindEnum.DISABLED_APP;
import static top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.ProbeKindEnum.DISABLED_AUTH;
import static top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.ProbeKindEnum.DISABLED_HOST;
import static top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.ProbeKindEnum.OIDC_DISCOVERY;
import static top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.ProbeKindEnum.OIDC_JWKS;
import static top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressHttpsClient.sha256;

/** Observes the real fixed Gateway address set and validates each approved public read endpoint. */
@Slf4j
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public final class TenantIngressProbeService {
    private static final String SCOPE = "service:tenant-ingress:probe";
    private static final String DISCOVERY = "/.well-known/openid-configuration";
    private static final String JWKS = "/.well-known/jwks.json";
    private static final List<String> APPLICATIONS = List.of("portal", "tianquan-jianshen", "yuheng", "tianshu");
    private static final Map<String, String> PORTAL_PATHS = Map.of("portal", "/portal/config.js",
            "tianquan-jianshen", "/jianshen/config.js", "yuheng", "/yuheng/config.js", "tianshu", "/tianshu/config.js");
    private static final MediaType JAVASCRIPT = MediaType.parseMediaType("application/javascript");
    private static final Duration CHALLENGE_LIFETIME = Duration.ofSeconds(5);
    private static final int MAX_BODY = 1024 * 1024;
    private static final Set<String> PRIVATE_JWK_FIELDS = Set.of("d", "p", "q", "dp", "dq", "qi", "oth", "k");
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]+(?:[.][A-Za-z0-9_-]+){2}");
    private static final Pattern BASE64URL = Pattern.compile("[0-9A-Za-z_-]{1,2048}");
    private static final Pattern DIGEST = Pattern.compile("[0-9a-f]{64}");

    @Qualifier("tenantIngressPublisherProperties") private final TenantIngressPublisherProperties properties;
    @Qualifier("tenantIngressHttpsClient") private final TenantIngressHttpsClient https;
    @Qualifier("tenantIngressPublisherServiceTokens") private final TenantIngressPublisherTokenProvider tokens;
    @Qualifier("jacksonObjectMapper") private final ObjectMapper objectMapper;
    @Qualifier("tenantIngressPublisherClock") private final Clock clock;

    @Getter(value = AccessLevel.PRIVATE, lazy = true)
    private final ObjectMapper strictJson = TenantIngressPublicationDTO.strictMapper(objectMapper);
    @Getter(value = AccessLevel.PRIVATE, lazy = true)
    private final TenantIngressMaterialCodec codec = new TenantIngressMaterialCodec(objectMapper);
    @Getter(value = AccessLevel.PRIVATE, lazy = true)
    private final Set<InetAddress> approved = readApprovedAddresses();
    private int port = 443;
    private BiFunction<String, Duration, Set<InetAddress>> resolve = TenantIngressHttpsClient::resolveAddresses;

    TenantIngressProbeService(TenantIngressPublisherProperties properties, TenantIngressHttpsClient https,
            TenantIngressPublisherTokenProvider tokens, ObjectMapper json, Clock clock, int port,
            BiFunction<String, Duration, Set<InetAddress>> resolve) {
        this(properties, https, tokens, json, clock);
        this.port = port;
        this.resolve = resolve;
        initialize();
    }

    @PostConstruct
    void initialize() {
        getApproved();
        getStrictJson();
        getCodec();
    }

    private Set<InetAddress> readApprovedAddresses() {
        var probe = properties.getProbe();
        if (probe.getSslBundle() == null || probe.getSslBundle().isBlank() || probe.getRequestBudget() == null
                || !probe.getRequestBudget().isPositive() || probe.getRequestBudget().compareTo(CHALLENGE_LIFETIME) > 0) {
            throw invalid();
        }
        var literals = probe.getGatewayAddresses();
        if (literals == null || literals.isEmpty() || literals.size() > 16) throw invalid();
        var allowed = new HashSet<InetAddress>();
        for (String literal : literals) {
            if (literal == null || !literal.matches("[0-9a-fA-F:.]+")) throw invalid();
            var address = InetAddress.ofLiteral(literal);
            if (address.isAnyLocalAddress() || address.isMulticastAddress() || address.isLinkLocalAddress()
                    || !allowed.add(address)) throw invalid();
        }
        return Set.copyOf(allowed);
    }

    public List<ProbeEvidenceDTO> probe(String revision, CurrentTargetResult target, Duration remaining) {
        try {
            return observe(revision, target, remaining);
        } catch (Exception failure) {
            log.debug("Tenant ingress publisher probe unavailable: {}", failure.getClass().getSimpleName());
            throw invalid();
        }
    }

    private List<ProbeEvidenceDTO> observe(String revision, CurrentTargetResult target, Duration remaining) throws Exception {
        if (remaining == null || !remaining.isPositive() || remaining.compareTo(Duration.ofSeconds(60)) > 0) throw invalid();
        long deadline = System.nanoTime() + remaining.toNanos();
        TenantIngressFormats.positiveLong(revision);
        TenantIngressFormats.positiveLong(target.fence());
        if (!TenantIngressFormats.appHost(target.host()) || !target.host().equals(target.code() + TenantIngressRouteRenderer.HOST_SUFFIX)
                || !target.authHost().equals("auth-" + target.host())) throw invalid();
        var snapshot = target.snapshot();
        String digest = snapshot == null ? null : snapshot.digest();
        if (digest != null && !DIGEST.matcher(digest).matches()) throw invalid();
        Set<String> applications = Set.copyOf(target.applications());
        if (applications.size() != target.applications().size() || !APPLICATIONS.containsAll(applications)) throw invalid();
        TenantIngressSnapshotVO material = target.enabled() ? requireMaterial(revision, target, applications) : null;
        var app = dns(target.host(), deadline);
        var auth = dns(target.authHost(), deadline);
        if (!target.enabled()) {
            return List.of(request(DISABLED_HOST, target.host(), null, "/", revision, digest, app, deadline, null),
                    request(DISABLED_AUTH, target.authHost(), null, DISCOVERY, revision, digest, auth, deadline, null));
        }
        var proofs = new ArrayList<ProbeEvidenceDTO>();
        proofs.add(evidence(APP_DNS, target.host(), null, revision, digest, nonce(), 0, dnsDigest(app)));
        proofs.add(evidence(AUTH_DNS, target.authHost(), null, revision, digest, nonce(), 0, dnsDigest(auth)));
        for (String appCode : APPLICATIONS) {
            ProbeKindEnum kind = applications.contains(appCode) ? CONFIG : DISABLED_APP;
            proofs.add(request(kind, target.host(), appCode, PORTAL_PATHS.get(appCode), revision, digest, app,
                    deadline, material));
        }
        proofs.add(request(OIDC_DISCOVERY, target.authHost(), null, DISCOVERY, revision, digest, auth, deadline, material));
        proofs.add(request(OIDC_JWKS, target.authHost(), null, JWKS, revision, digest, auth, deadline, material));
        proofs.add(evidence(APP_TLS, target.host(), null, revision, digest, nonce(), 0, certificateDigest(app)));
        proofs.add(evidence(AUTH_TLS, target.authHost(), null, revision, digest, nonce(), 0, certificateDigest(auth)));
        timeLeft(deadline);
        return List.copyOf(proofs);
    }

    private TenantIngressSnapshotVO requireMaterial(String revision, CurrentTargetResult target, Set<String> applications) {
        var snapshot = target.snapshot();
        if (snapshot == null || !revision.equals(snapshot.revision())
                || !Set.of("PREPARED", "SERVING").contains(snapshot.state()) || !applications.contains("portal")) throw invalid();
        JsonNode raw = snapshot.material();
        var codec = getCodec();
        if (!codec.digest(raw).equals(snapshot.digest())) throw invalid();
        var material = codec.decode(raw);
        if (!revision.equals(material.revision()) || !target.host().equals(material.host())
                || !target.authHost().equals(material.authHost())
                || !applications.equals(material.configs().keySet())) throw invalid();
        return material;
    }

    private HostObservationBO dns(String host, long deadline) {
        Set<InetAddress> allowed = getApproved();
        Set<InetAddress> actual = resolve.apply(host, timeLeft(requestDeadline(deadline)));
        if (!allowed.equals(actual)) throw invalid();
        return new HostObservationBO(actual.stream().sorted(Comparator.comparing(InetAddress::getHostAddress)).toList(),
                new TreeMap<>());
    }

    private ProbeEvidenceDTO request(ProbeKindEnum kind, String host, String app, String path, String revision, String digest,
            HostObservationBO observed, long deadline, TenantIngressSnapshotVO material) throws Exception {
        var bodies = new ArrayList<String>();
        String firstNonce = null;
        boolean positive = kind == CONFIG || kind == OIDC_DISCOVERY || kind == OIDC_JWKS;
        int expected = positive ? 200 : 404;
        for (InetAddress peer : observed.addresses()) {
            long requestDeadline = requestDeadline(deadline);
            String challenge = nonce();
            if (firstNonce == null) firstNonce = challenge;
            var headers = new HttpHeaders();
            headers.setCacheControl("no-cache");
            ServiceEndpointBO receiver = null;
            if (positive) {
                receiver = properties.getReceivers().get(kind == CONFIG ? TenantIngressReceiverEnum.TIANSHU
                        : TenantIngressReceiverEnum.SHOUBING);
                if (receiver == null) throw invalid();
                String token = tokens.bearer(receiver, SCOPE, timeLeft(requestDeadline));
                if (token == null || token.length() > 8192 || !TOKEN.matcher(token).matches()) throw invalid();
                headers.setBearerAuth(token);
                headers.set("X-Stellar-Entry-Probe", challenge);
                headers.set("X-Stellar-Entry-Probe-Digest", digest);
                headers.set("X-Stellar-Entry-Probe-Expires", clock.instant().plus(CHALLENGE_LIFETIME).toString());
            }
            URI uri = URI.create("https://" + host + (port == 443 ? "" : ":" + port) + path);
            var response = https.exchange(uri, peer, properties.getProbe().getSslBundle(), HttpMethod.GET, headers,
                    null, timeLeft(requestDeadline), MAX_BODY);
            if (response.status() == 401 && positive) tokens.invalidate(receiver, SCOPE, timeLeft(requestDeadline));
            if (response.status() != expected) throw invalid();
            String previous = observed.certificates().putIfAbsent(peer.getHostAddress(), response.certificateDigest());
            if (previous != null && !previous.equals(response.certificateDigest())) throw invalid();
            if (positive) verifyResponse(kind, app, revision, digest, challenge, material, response);
            bodies.add(sha256(response.body()));
        }
        String proof = kind == CONFIG ? bodies.getFirst() : combinedDigest(bodies);
        return evidence(kind, host, app, revision, digest, firstNonce, expected, proof);
    }

    private void verifyResponse(ProbeKindEnum kind, String app, String revision, String digest, String nonce,
            TenantIngressSnapshotVO material, ResponseBO response) throws Exception {
        var headers = response.headers();
        requireHeader(headers, "X-Stellar-Entry-Probe-Nonce", nonce);
        requireHeader(headers, "X-Stellar-Entry-Revision", revision);
        requireHeader(headers, "X-Stellar-Entry-Digest", digest);
        if (headers.containsHeader(HttpHeaders.SET_COOKIE) || headers.containsHeader(HttpHeaders.CONTENT_ENCODING)) throw invalid();
        var contentType = headers.getContentType();
        if (kind == CONFIG) {
            if (contentType == null || !JAVASCRIPT.isCompatibleWith(contentType) || !StandardCharsets.UTF_8.equals(contentType.getCharset())
                    || !containsDirective(headers, HttpHeaders.CACHE_CONTROL, "no-store")
                    || !containsDirective(headers, HttpHeaders.VARY, "Host")) throw invalid();
            requireHeader(headers, "X-Content-Type-Options", "nosniff");
            requireHeader(headers, "Referrer-Policy", "no-referrer");
            String script = "window.__STELLAR_CONFIG__ = Object.freeze(" + material.configJson(app) + ");";
            if (!Arrays.equals(script.getBytes(StandardCharsets.UTF_8), response.body())) throw invalid();
            return;
        }
        if (contentType == null || !MediaType.APPLICATION_JSON.isCompatibleWith(contentType)) throw invalid();
        JsonNode body = readJson(response.body());
        if (kind == OIDC_DISCOVERY) validateDiscovery(body, material.humanIssuer().toASCIIString());
        else validateKeyset(body);
    }

    private JsonNode readJson(byte[] bytes) throws IOException {
        String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        JsonNode node = getStrictJson().readTree(text);
        if (node == null || !node.isObject()) throw invalid();
        return node;
    }

    private static void validateDiscovery(JsonNode body, String issuer) {
        requireString(body, "issuer", issuer);
        requireString(body, "authorization_endpoint", issuer + "/oauth2/authorize");
        requireString(body, "token_endpoint", issuer + "/oauth2/token");
        requireString(body, "jwks_uri", issuer + JWKS);
    }

    private static void validateKeyset(JsonNode root) throws Exception {
        JsonNode keys = root.path("keys");
        if (root.size() != 1 || !keys.isArray() || keys.isEmpty() || keys.size() > 64) throw invalid();
        var ids = new HashSet<String>();
        KeyFactory factory = KeyFactory.getInstance("RSA");
        for (JsonNode key : keys) {
            if (!key.isObject() || PRIVATE_JWK_FIELDS.stream().anyMatch(key::has)) throw invalid();
            requireString(key, "kty", "RSA");
            requireString(key, "alg", "RS256");
            requireString(key, "use", "sig");
            JsonNode id = key.path("kid");
            if (!id.isTextual() || id.textValue().isBlank() || id.textValue().length() > 128 || !ids.add(id.textValue())) throw invalid();
            BigInteger modulus = unsigned(key.path("n"));
            BigInteger exponent = unsigned(key.path("e"));
            if (modulus.bitLength() < 2048 || modulus.bitLength() > 8192 || !modulus.testBit(0) || exponent.bitLength() > 32
                    || exponent.compareTo(BigInteger.valueOf(3)) < 0 || !exponent.testBit(0)) throw invalid();
            factory.generatePublic(new RSAPublicKeySpec(modulus, exponent));
        }
    }

    private static BigInteger unsigned(JsonNode node) {
        if (!node.isTextual() || !BASE64URL.matcher(node.textValue()).matches()) throw invalid();
        byte[] bytes = Base64.getUrlDecoder().decode(node.textValue());
        if (bytes.length == 0 || bytes[0] == 0 || !Base64.getUrlEncoder().withoutPadding().encodeToString(bytes).equals(node.textValue())) {
            throw invalid();
        }
        return new BigInteger(1, bytes);
    }

    private static void requireString(JsonNode object, String name, String expected) {
        JsonNode field = object.path(name);
        if (!field.isTextual() || !expected.equals(field.textValue())) throw invalid();
    }

    private static void requireHeader(HttpHeaders headers, String name, String expected) {
        if (!List.of(expected).equals(headers.get(name))) throw invalid();
    }

    private static boolean containsDirective(HttpHeaders headers, String name, String directive) {
        List<String> content = headers.get(name);
        return content != null && content.stream().flatMap(line -> Arrays.stream(line.split(",")))
                .map(String::strip).anyMatch(directive::equalsIgnoreCase);
    }

    private static String dnsDigest(HostObservationBO host) {
        List<String> addresses = host.addresses().stream().map(InetAddress::getHostAddress).toList();
        return sha256(String.join("\n", addresses).getBytes(StandardCharsets.UTF_8));
    }

    private static String certificateDigest(HostObservationBO host) {
        return combinedDigest(List.copyOf(host.certificates().values()));
    }

    private static String combinedDigest(List<String> digests) {
        return digests.size() == 1 ? digests.getFirst()
                : sha256(String.join("\n", digests).getBytes(StandardCharsets.UTF_8));
    }

    private ProbeEvidenceDTO evidence(ProbeKindEnum kind, String host, String app, String revision, String digest,
            String nonce, int status, String proof) {
        return new ProbeEvidenceDTO(kind, host, app, revision, digest, nonce, clock.instant(), PASSED, status, proof);
    }

    private long requestDeadline(long deadline) {
        return System.nanoTime() + Math.min(timeLeft(deadline).toNanos(), properties.getProbe().getRequestBudget().toNanos());
    }

    private static Duration timeLeft(long deadline) {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) throw invalid();
        return Duration.ofNanos(remaining);
    }

    private static String nonce() { return UUID.randomUUID().toString(); }

    private static IllegalStateException invalid() { return new IllegalStateException("TENANT_INGRESS_PROBE_INVALID"); }

    private record HostObservationBO(List<InetAddress> addresses, Map<String, String> certificates) { }
}
