package top.egon.cola.component.yuheng.admin.tenantingress.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.http.HttpHeaders;
import top.egon.cola.component.yuheng.admin.tenantingress.config.TenantIngressPublisherProperties;
import top.egon.cola.component.yuheng.admin.tenantingress.config.TenantIngressPublisherProperties.ProbeProperties;
import top.egon.cola.component.yuheng.admin.tenantingress.config.TenantIngressPublisherProperties.ServiceEndpointBO;
import top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.CurrentTargetResult;
import top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.ProbeEvidenceDTO;
import top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.ProbeKindEnum;
import top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.SnapshotResult;
import top.egon.cola.platform.tianquan.shoubing.starter.ingress.TenantIngressMaterialCodec;
import top.egon.cola.platform.tianquan.shoubing.starter.ingress.TenantIngressReceiverEnum;

import java.io.IOException;
import java.lang.reflect.Modifier;
import java.math.BigInteger;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressHttpsClientTest.*;

class TenantIngressProbeServiceTest {
    private static final String APP = "demo" + TenantIngressRouteRenderer.HOST_SUFFIX;
    private static final String AUTH = "auth-" + APP;
    private static final String ISSUER = "https://" + AUTH;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TenantIngressMaterialCodec CODEC = new TenantIngressMaterialCodec(JSON);
    private static final String DISCOVERY = "/.well-known/openid-configuration";
    private static final String JWKS = "/.well-known/jwks.json";
    private static final String CONFIG = "/portal/config.js";
    private static final Duration TARGET_BUDGET = Duration.ofSeconds(15);
    private static final List<RequestVO> REQUESTS = new CopyOnWriteArrayList<>();
    private static TlsFixtureBO fixture;
    private static JsonNode material;
    private static String digest;
    private static String actualScript;
    private static ObjectNode jwks;
    private static volatile ScenarioEnum scenario = ScenarioEnum.GOOD;

    @BeforeAll static void open(@TempDir Path directory) throws Exception {
        material = material();
        digest = CODEC.digest(material);
        actualScript = "window.__STELLAR_CONFIG__ = Object.freeze(" + CODEC.decode(material).configJson("portal") + ");";
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        RSAPublicKey key = (RSAPublicKey) generator.generateKeyPair().getPublic();
        jwks = JSON.createObjectNode();
        jwks.putArray("keys").addObject().put("kty", "RSA").put("kid", "fixture-key").put("alg", "RS256").put("use", "sig")
                .put("n", encoded(key.getModulus())).put("e", encoded(key.getPublicExponent()));
        fixture = TlsFixtureBO.start(directory, List.of(APP, AUTH), TenantIngressProbeServiceTest::respond);
    }
    @AfterAll static void close() { if (fixture != null) fixture.close(); }
    @BeforeEach void reset() { scenario = ScenarioEnum.GOOD; REQUESTS.clear(); }

    @Test void generatedInjectionConstructorsPinEveryDependency() throws Exception {
        for (Class<?> service : List.of(TenantIngressReplicaAckService.class, TenantIngressProbeService.class)) {
            var constructor = service.getConstructor(TenantIngressPublisherProperties.class, TenantIngressHttpsClient.class,
                    TenantIngressPublisherTokenProvider.class, ObjectMapper.class, Clock.class);
            assertThat(Arrays.stream(service.getDeclaredConstructors())
                    .filter(candidate -> candidate.isAnnotationPresent(Autowired.class)).toList())
                    .as(service.getSimpleName()).containsExactly(constructor);
            assertThat(Arrays.stream(constructor.getParameters()).map(parameter -> parameter.getAnnotation(Qualifier.class))
                    .map(value -> value == null ? null : value.value()).toList())
                    .containsExactly("tenantIngressPublisherProperties", "tenantIngressHttpsClient",
                            "tenantIngressPublisherServiceTokens", "jacksonObjectMapper", "tenantIngressPublisherClock");
            assertThat(Arrays.stream(service.getDeclaredConstructors()).filter(candidate -> !candidate.equals(constructor)).toList())
                    .singleElement().satisfies(fixtureConstructor -> {
                        assertThat(Modifier.isPublic(fixtureConstructor.getModifiers())).isFalse();
                        assertThat(fixtureConstructor.isAnnotationPresent(Autowired.class)).isFalse();
                    });
        }
    }

    @Test void springRunsProbeConfigurationValidationBeforeServing() throws Exception {
        var valid = new TenantIngressPublisherProperties().setEnabled(true)
                .setProbe(new ProbeProperties().setSslBundle(BUNDLE).setGatewayAddresses(List.of(LOOPBACK.getHostAddress())));
        try (var context = serviceContext(valid)) {
            context.refresh();
            assertThat(context.getBean("tenantIngressProbeService")).isInstanceOf(TenantIngressProbeService.class);
            assertThat(context.getBean("tenantIngressReplicaAckService")).isInstanceOf(TenantIngressReplicaAckService.class);
        }
        var invalid = new TenantIngressPublisherProperties().setEnabled(true).setProbe(new ProbeProperties()
                .setSslBundle(BUNDLE).setGatewayAddresses(List.of(LOOPBACK.getHostAddress(), LOOPBACK.getHostAddress())));
        try (var context = serviceContext(invalid)) {
            assertThatThrownBy(context::refresh).hasRootCauseMessage("TENANT_INGRESS_PROBE_INVALID");
        }
    }

    private static AnnotationConfigApplicationContext serviceContext(TenantIngressPublisherProperties properties) throws Exception {
        var context = new AnnotationConfigApplicationContext();
        var https = new TenantIngressHttpsClient(fixture.bundles());
        context.registerBean("tenantIngressPublisherProperties", TenantIngressPublisherProperties.class, () -> properties);
        context.registerBean("tenantIngressHttpsClient", TenantIngressHttpsClient.class, () -> https);
        context.registerBean("tenantIngressPublisherServiceTokens", TenantIngressPublisherTokenProvider.class,
                () -> (endpoint, scope, remaining) -> "fixture.claims.signature");
        context.registerBean("jacksonObjectMapper", ObjectMapper.class, () -> JSON);
        context.registerBean("tenantIngressPublisherClock", Clock.class, Clock::systemUTC);
        context.registerBean("otherClock", Clock.class, Clock::systemUTC);
        context.registerBean("tenantIngressReplicaAckService", TenantIngressReplicaAckService.class);
        context.registerBean("tenantIngressProbeService", TenantIngressProbeService.class);
        return context;
    }

    @Test void publicProbeValidatesExactConfiguredBytesAndOidcAcrossTheRealGatewayPaths() throws Exception {
        var client = client(List.of(LOOPBACK.getHostAddress()), (host, timeout) -> Set.of(LOOPBACK), new AtomicInteger());
        var result = client.probe("1", target(), TARGET_BUDGET);
        assertThat(result).hasSize(10);
        assertThat(result).extracting(ProbeEvidenceDTO::nonce).doesNotHaveDuplicates();
        assertThat(result.stream().filter(item -> item.kind() == ProbeKindEnum.CONFIG).findFirst().orElseThrow().proofDigest())
                .isEqualTo(TenantIngressHttpsClient.sha256(actualScript.getBytes(StandardCharsets.UTF_8)));
        assertThat(result.stream().filter(item -> item.kind() == ProbeKindEnum.APP_TLS).findFirst().orElseThrow().statusCode()).isZero();
        assertThat(REQUESTS).extracting(RequestVO::path).containsExactly(CONFIG, "/jianshen/config.js", "/yuheng/config.js",
                "/tianshu/config.js", DISCOVERY, JWKS);
        var positives = REQUESTS.stream().filter(probe -> probe.authorization() != null).toList();
        assertThat(positives).extracting(RequestVO::authorization).containsExactly("Bearer config.claims.signature",
                "Bearer auth.claims.signature", "Bearer auth.claims.signature");
        for (var sent : positives) {
            assertThat(sent.nonce()).matches("[0-9a-f-]{36}");
            assertThat(sent.digest()).isEqualTo(digest);
            assertThat(sent.expiresAt()).isAfter(sent.observedAt());
            assertThat(Duration.between(sent.observedAt(), sent.expiresAt())).isLessThanOrEqualTo(Duration.ofSeconds(5));
        }
    }

    @Test void rejectsDiscoveryThatReplies200ForTheWrongIssuerAndRejectsWrongEchoBytesAndPrivateJwk() throws Exception {
        var client = client(List.of(LOOPBACK.getHostAddress()), (host, timeout) -> Set.of(LOOPBACK), new AtomicInteger());
        for (var failure : List.of(ScenarioEnum.WRONG_ISSUER, ScenarioEnum.WRONG_NONCE, ScenarioEnum.WRONG_CONFIG,
                ScenarioEnum.PRIVATE_JWK, ScenarioEnum.BAD_JWK, ScenarioEnum.REDIRECT, ScenarioEnum.WRONG_NEGATIVE_STATUS)) {
            scenario = failure;
            assertThatThrownBy(() -> client.probe("1", target(), TARGET_BUDGET)).as(failure.name())
                    .hasMessage("TENANT_INGRESS_PROBE_INVALID");
        }
    }

    @Test void phaseFourRequiresAnExactDnsAllowlistAndActuallyTriesEachApprovedAddress() throws Exception {
        var second = InetAddress.ofLiteral("::1");
        var allowlist = List.of(LOOPBACK.getHostAddress(), second.getHostAddress());
        assertThatThrownBy(() -> client(allowlist, (host, timeout) -> Set.of(LOOPBACK), new AtomicInteger())
                .probe("1", target(), TARGET_BUDGET)).hasMessage("TENANT_INGRESS_PROBE_INVALID");
        assertThat(REQUESTS).isEmpty();
        assertThatThrownBy(() -> client(allowlist, (host, timeout) -> Set.of(LOOPBACK, second), new AtomicInteger())
                .probe("1", target(), TARGET_BUDGET)).hasMessage("TENANT_INGRESS_PROBE_INVALID");
    }

    @Test void aDisabledBindingReportsActual404WithoutCredentialOrInventedRevisionHeaders() throws Exception {
        scenario = ScenarioEnum.DISABLED;
        var client = client(List.of(LOOPBACK.getHostAddress()), (host, timeout) -> Set.of(LOOPBACK), new AtomicInteger());
        List<ProbeEvidenceDTO> proof = client.probe("2", new CurrentTargetResult("demo", APP, AUTH, false, "2",
                List.of("portal", "tianshu"), null, List.of()), TARGET_BUDGET);
        assertThat(proof).extracting(ProbeEvidenceDTO::kind).containsExactly(ProbeKindEnum.DISABLED_HOST, ProbeKindEnum.DISABLED_AUTH);
        assertThat(proof).extracting(ProbeEvidenceDTO::statusCode).containsOnly(404);
        assertThat(proof).extracting(ProbeEvidenceDTO::revision).containsOnly("2");
        assertThat(REQUESTS).extracting(RequestVO::path).containsExactly("/", DISCOVERY);
        assertThat(REQUESTS).extracting(RequestVO::authorization).containsOnlyNulls();
        assertThat(REQUESTS).extracting(RequestVO::nonce).containsOnlyNulls();
        assertThat(REQUESTS).extracting(RequestVO::digest).containsOnlyNulls();
        assertThat(REQUESTS).extracting(RequestVO::expiresAt).containsOnlyNulls();
    }

    @Test void disabledBindingRejectsUnknownOrRepeatedApplicationsBeforeOutboundRequests() throws Exception {
        var resolutions = new AtomicInteger();
        var client = client(List.of(LOOPBACK.getHostAddress()), (host, timeout) -> {
            resolutions.incrementAndGet();
            return Set.of(LOOPBACK);
        }, new AtomicInteger());
        for (var applications : List.of(List.of("portal", "other"), List.of("portal", "portal"))) {
            var target = new CurrentTargetResult("demo", APP, AUTH, false, "2", applications, null, List.of());
            assertThatThrownBy(() -> client.probe("2", target, TARGET_BUDGET)).hasMessage("TENANT_INGRESS_PROBE_INVALID");
        }
        assertThat(resolutions).hasValue(0);
        assertThat(REQUESTS).isEmpty();
    }

    @Test void probe401InvalidatesOnlyTheConfiguredProbeCredentialAndNeverRetries() throws Exception {
        scenario = ScenarioEnum.UNAUTHORIZED;
        var invalidations = new AtomicInteger();
        var client = client(List.of(LOOPBACK.getHostAddress()), (host, timeout) -> Set.of(LOOPBACK), invalidations);
        assertThatThrownBy(() -> client.probe("1", target(), TARGET_BUDGET)).hasMessage("TENANT_INGRESS_PROBE_INVALID");
        assertThat(invalidations).hasValue(1);
        assertThat(REQUESTS).hasSize(1);
    }

    private static TenantIngressProbeService client(List<String> addresses, BiFunction<String, Duration, Set<InetAddress>> resolver,
            AtomicInteger invalidations) throws Exception {
        var config = new ServiceEndpointBO().setRegistrationId("config");
        var auth = new ServiceEndpointBO().setRegistrationId("auth");
        var properties = new TenantIngressPublisherProperties().setProbe(new ProbeProperties().setGatewayAddresses(addresses)
                .setSslBundle(BUNDLE)).setReceivers(Map.of(TenantIngressReceiverEnum.TIANSHU, config,
                    TenantIngressReceiverEnum.SHOUBING, auth));
        var token = new TenantIngressPublisherTokenProvider() {
            @Override public String bearer(ServiceEndpointBO controlled, String scope, Duration remaining) {
                assertThat(scope).isEqualTo("service:tenant-ingress:probe");
                assertThat(remaining).isPositive().isLessThanOrEqualTo(Duration.ofSeconds(5));
                return controlled.getRegistrationId() + ".claims.signature";
            }
            @Override public void invalidate(ServiceEndpointBO controlled, String scope, Duration remaining) {
                assertThat(controlled).isSameAs(config);
                assertThat(scope).isEqualTo("service:tenant-ingress:probe");
                invalidations.incrementAndGet();
            }
        };
        return new TenantIngressProbeService(properties, new TenantIngressHttpsClient(fixture.bundles()), token, JSON,
                Clock.systemUTC(), fixture.port(), resolver);
    }

    private static CurrentTargetResult target() {
        return new CurrentTargetResult("demo", APP, AUTH, true, "1", List.of("portal"),
                new SnapshotResult("1", digest, "PREPARED", material), List.of());
    }

    private static void respond(HttpExchange request) throws IOException {
        try (request) {
            String path = request.getRequestURI().getRawPath();
            var incoming = request.getRequestHeaders();
            String nonce = incoming.getFirst("X-Stellar-Entry-Probe");
            String expiry = incoming.getFirst("X-Stellar-Entry-Probe-Expires");
            REQUESTS.add(new RequestVO(path, incoming.getFirst(HttpHeaders.AUTHORIZATION), nonce,
                    incoming.getFirst("X-Stellar-Entry-Probe-Digest"), expiry == null ? null : Instant.parse(expiry), Instant.now()));
            if (scenario == ScenarioEnum.DISABLED || nonce == null) {
                request.sendResponseHeaders(scenario == ScenarioEnum.WRONG_NEGATIVE_STATUS ? 503 : 404, -1);
                return;
            }
            if (scenario == ScenarioEnum.UNAUTHORIZED || scenario == ScenarioEnum.REDIRECT) {
                if (scenario == ScenarioEnum.REDIRECT) request.getResponseHeaders().set(HttpHeaders.LOCATION, CONFIG);
                request.sendResponseHeaders(scenario == ScenarioEnum.REDIRECT ? 302 : 401, -1);
                return;
            }
            var headers = request.getResponseHeaders();
            headers.set("X-Stellar-Entry-Probe-Nonce", scenario == ScenarioEnum.WRONG_NONCE ? "different-nonce" : nonce);
            headers.set("X-Stellar-Entry-Revision", "1");
            headers.set("X-Stellar-Entry-Digest", digest);
            String text;
            if (CONFIG.equals(path)) {
                headers.set(HttpHeaders.CONTENT_TYPE, "application/javascript; charset=utf-8");
                headers.set(HttpHeaders.CACHE_CONTROL, "no-store");
                headers.set(HttpHeaders.VARY, "Host");
                headers.set("X-Content-Type-Options", "nosniff");
                headers.set("Referrer-Policy", "no-referrer");
                text = scenario == ScenarioEnum.WRONG_CONFIG ? actualScript + "\n" : actualScript;
            } else {
                headers.set(HttpHeaders.CONTENT_TYPE, "application/json");
                if (DISCOVERY.equals(path)) {
                    text = JSON.createObjectNode().put("issuer", scenario == ScenarioEnum.WRONG_ISSUER ? "https://wrong.invalid" : ISSUER)
                            .put("authorization_endpoint", ISSUER + "/oauth2/authorize").put("token_endpoint", ISSUER + "/oauth2/token")
                            .put("jwks_uri", ISSUER + JWKS).toString();
                } else {
                    var offered = jwks.deepCopy();
                    if (scenario == ScenarioEnum.PRIVATE_JWK) ((ObjectNode) offered.at("/keys/0")).put("d", "hidden");
                    if (scenario == ScenarioEnum.BAD_JWK) ((ObjectNode) offered.at("/keys/0")).put("n", "AA");
                    text = offered.toString();
                }
            }
            byte[] body = text.getBytes(StandardCharsets.UTF_8);
            request.sendResponseHeaders(200, body.length);
            request.getResponseBody().write(body);
        }
    }

    private static String encoded(BigInteger integer) {
        byte[] bytes = integer.toByteArray();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes[0] == 0 ? Arrays.copyOfRange(bytes, 1, bytes.length) : bytes);
    }

    private static JsonNode material() throws IOException {
        return JSON.readTree("""
                {"identityTenantId":"1001","host":"demo.stellar.k8s.internal.egon.top",
                "authHost":"auth-demo.stellar.k8s.internal.egon.top","revision":"1",
                "apps":[{"appCode":"portal","enabled":true,"routes":["/internal/public/tenant-ingress/config/portal.js"]},
                  {"appCode":"tianquan-shoubing","enabled":true,"routes":["/.well-known/jwks.json","/.well-known/openid-configuration","/login"]}],
                "configs":{"portal":{"childBindings":{},"portalManifest":{},"portalEnvironment":"test",
                  "oauthConfig":{"activeResource":"portal-path-v1","registrations":[
                    {"id":"portal-path-v1","tenantId":"1001","issuer":"https://auth-demo.stellar.k8s.internal.egon.top",
                     "clientId":"browser-app","resource":"https://demo.stellar.k8s.internal.egon.top/portal/api",
                     "apiBaseUrl":"https://demo.stellar.k8s.internal.egon.top/portal","scopes":["openid","portal:entry"],
                     "authorizationEndpoint":"https://auth-demo.stellar.k8s.internal.egon.top/oauth2/authorize",
                     "tokenEndpoint":"https://auth-demo.stellar.k8s.internal.egon.top/oauth2/token",
                     "jwksUri":"https://auth-demo.stellar.k8s.internal.egon.top/.well-known/jwks.json",
                     "redirectUri":"https://demo.stellar.k8s.internal.egon.top/portal/auth/oidc/callback/portal-path-v1",
                     "browserBound":false}]}}},
                "issuerBindings":{"portal":{"issuer":"https://auth-demo.stellar.k8s.internal.egon.top",
                 "audience":"https://demo.stellar.k8s.internal.egon.top/portal/api","clientId":"browser-app"}}}
                """);
    }

    private record RequestVO(String path, String authorization, String nonce, String digest, Instant expiresAt, Instant observedAt) { }
    private enum ScenarioEnum { GOOD, WRONG_ISSUER, WRONG_NONCE, WRONG_CONFIG, PRIVATE_JWK, BAD_JWK, WRONG_NEGATIVE_STATUS,
        DISABLED, REDIRECT, UNAUTHORIZED }
}
