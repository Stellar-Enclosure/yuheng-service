package top.egon.cola.component.yuheng.admin.tenantingress.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.sun.net.httpserver.HttpExchange;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpHeaders;
import top.egon.cola.component.common.core.validation.ValidationUtils;
import top.egon.cola.component.yuheng.admin.tenantingress.config.TenantIngressPublisherProperties;
import top.egon.cola.component.yuheng.admin.tenantingress.config.TenantIngressPublisherProperties.ServiceEndpointBO;
import top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.ActionEnum;
import top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.OutcomeEnum;
import top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.ReportCommand;
import top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.TargetReportDTO;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressAuthorityClient.AuthorityException;
import top.egon.cola.platform.tianquan.shoubing.starter.ingress.TenantIngressMaterialCodec;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TenantIngressAuthorityClientTest {
    private static final String RESOLVE = "/internal/v1/tenant-ingress/route-publications:resolve";
    private static final String REPORT = "/internal/v1/tenant-ingress/route-publications:report";
    private static final String HOST = "alpha.stellar.k8s.internal.egon.top";
    private static final String REPORT_ID = "498d9449-a297-4d75-b6e9-4ecc1f821766";
    private static final Instant NOW = Instant.parse("2026-12-02T14:13:49Z");
    private static final Duration BUDGET = Duration.ofSeconds(5);
    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private static final AtomicReference<ExchangeResultBO> RESPONSE = new AtomicReference<>();
    private static final AtomicReference<ExchangeRequestBO> REQUEST = new AtomicReference<>();
    private static TenantIngressHttpsClientTest.TlsFixtureBO fixture;
    private static ValidatorFactory validationFactory;
    private ServiceEndpointBO endpoint;
    private TenantIngressPublisherTokenProvider tokens;
    private TenantIngressAuthorityClient authority;

    @BeforeAll
    static void open(@TempDir Path directory) throws Exception {
        fixture = TenantIngressHttpsClientTest.TlsFixtureBO.start(directory, List.of("localhost"),
                TenantIngressAuthorityClientTest::reply);
        validationFactory = Validation.buildDefaultValidatorFactory();
    }

    @AfterAll
    static void close() {
        validationFactory.close();
        fixture.close();
    }

    @BeforeEach
    void prepare() throws Exception {
        endpoint = new ServiceEndpointBO().setUrl(fixture.uri("localhost", RESOLVE))
                .setSslBundle(TenantIngressHttpsClientTest.BUNDLE);
        var props = new TenantIngressPublisherProperties().setEnvironment("test").setAuthority(endpoint);
        tokens = mock(TenantIngressPublisherTokenProvider.class);
        when(tokens.bearer(eq(endpoint), startsWith("service:tenant-ingress:route-"), any())).thenReturn("fixture-bearer");
        authority = new TenantIngressAuthorityClient(props, new TenantIngressHttpsClient(fixture.bundles()), tokens,
                JSON, Clock.fixed(NOW, ZoneOffset.UTC), new ValidationUtils(validationFactory.getValidator()));
        RESPONSE.set(null);
        REQUEST.set(null);
    }

    @Test
    void resolvesExactCurrentMaterialOverRealTlsAndPostsOnlyAFixedEmptyObject() throws Exception {
        response(200, "application/json;charset=UTF-8", validResolve());
        var resolved = authority.resolve(BUDGET);
        assertThat(resolved.revision()).isEqualTo("7");
        assertThat(resolved.targets()).singleElement().satisfies(target -> {
            assertThat(target.host()).isEqualTo(HOST);
            assertThat(target.snapshot().material().path("identityTenantId").textValue()).isEqualTo("123");
        });
        assertThat(REQUEST.get()).isEqualTo(new ExchangeRequestBO("POST", RESOLVE, "Bearer fixture-bearer", "{}"));
        verify(tokens).bearer(eq(endpoint), eq("service:tenant-ingress:route-read"), any());
    }

    @Test
    void rejectsMalformedOrStaleResolveAndMislabelledContent() throws Exception {
        String valid = validResolve();
        for (String bad : List.of(valid.replace("\"revision\":\"7\"", "\"revision\":7"),
                valid.replace("\"environment\":\"test\"", "\"environment\":\"test\",\"environment\":\"test\""),
                valid.replaceFirst("\\{", "{\"unknown\":0,"),
                valid + "{}",
                valid.replace(NOW.toString(), NOW.minusSeconds(11).toString()),
                valid.replace(NOW.toString(), "2026-12-02T15:13:49+01:00"),
                valid.replace(HOST, "foreign.stellar.k8s.internal.egon.top"),
                valid.replace("\"digest\":\"", "\"digest\":\"0"))) {
            response(200, "application/json", bad);
            assertThatThrownBy(() -> authority.resolve(BUDGET)).isInstanceOf(AuthorityException.class);
        }
        for (String type : List.of("text/plain", "application/*", "application/json;charset=UTF-16")) {
            response(200, type, valid);
            assertThatThrownBy(() -> authority.resolve(BUDGET)).isInstanceOf(AuthorityException.class);
        }
    }

    @Test
    void distinguishesEmptyCurrentHeadFromAMissingRequiredField() {
        String empty = """
                {"issuedAt":"%s","environment":"test","changeId":null,"revision":null,"attempt":null,
                 "state":null,"requestDigest":null,"targets":[]}
                """.formatted(NOW);
        response(200, "application/json", empty);
        assertThat(authority.resolve(BUDGET).targets()).isEmpty();
        response(200, "application/json", empty.replace("\"revision\":null,", ""));
        assertThatThrownBy(() -> authority.resolve(BUDGET)).isInstanceOf(AuthorityException.class);
    }

    @Test
    void reportsTheSameIdempotentCommandToItsFixedPathAndRejectsMismatchedEcho() throws Exception {
        var command = command();
        response(200, "application/json", completeReport(REPORT_ID));
        for (int call = 0; call < 2; call++) {
            assertThat(authority.report(command, BUDGET).reportId()).isEqualTo(REPORT_ID);
            var request = REQUEST.get();
            assertThat(request.path()).isEqualTo(REPORT);
            assertThat(JSON.readTree(request.body()).path("reportId").textValue()).isEqualTo(REPORT_ID);
            assertThat(JSON.readTree(request.body()).path("action").textValue()).isEqualTo("FINALIZE");
        }
        response(200, "application/json", completeReport("40de7e48-a917-4666-8692-1192fb3b01eb"));
        assertThatThrownBy(() -> authority.report(command, BUDGET)).isInstanceOf(AuthorityException.class);
    }

    @Test
    void distinguishesConflictAndEvictsOnlyTheUnauthorizedScope() {
        response(409, "application/json", "{\"code\":\"TENANT_INGRESS_ROUTE_DRAIN_INCOMPLETE\"}");
        assertThatThrownBy(() -> authority.report(command(), BUDGET)).isInstanceOfSatisfying(AuthorityException.class,
                failure -> {
                    assertThat(failure.status()).isEqualTo(409);
                    assertThat(failure.code()).isEqualTo("TENANT_INGRESS_ROUTE_DRAIN_INCOMPLETE");
                });
        verify(tokens, never()).invalidate(any(), any(), any());
        response(401, "application/json", "{}");
        assertThatThrownBy(() -> authority.resolve(BUDGET)).isInstanceOfSatisfying(AuthorityException.class,
                failure -> assertThat(failure.status()).isEqualTo(401));
        verify(tokens).invalidate(eq(endpoint), eq("service:tenant-ingress:route-read"), any());
        verify(tokens, never()).invalidate(eq(endpoint), eq("service:tenant-ingress:route-report"), any());
    }

    private static ReportCommand command() {
        var proof = new TargetReportDTO("alpha", HOST, "4", null, OutcomeEnum.FAILED,
                "TENANT_INGRESS_ROUTE_DRIFT", List.of(), List.of(), List.of());
        return new ReportCommand(REPORT_ID, "9", "7", 1, NOW, ActionEnum.FINALIZE, List.of(proof), null);
    }

    private static String completeReport(String id) {
        return "{\"reportId\":\"" + id + "\",\"state\":\"FAILED\",\"drainNotBefore\":null}";
    }

    private static String validResolve() throws IOException {
        JsonNode material = JSON.readTree("""
                {"identityTenantId":"123","host":"@HOST@","authHost":"auth-@HOST@","revision":"7",
                 "apps":[{"appCode":"portal","enabled":true,"routes":["/internal/public/tenant-ingress/config/portal.js"]},
                         {"appCode":"tianquan-shoubing","enabled":true,"routes":["/login"]}],
                 "configs":{"portal":{"oauthConfig":{"activeResource":"portal-path-v1","registrations":[{
                    "id":"portal-path-v1","tenantId":"123","issuer":"https://auth-@HOST@","clientId":"portal-fixture",
                    "resource":"https://@HOST@/portal/api","apiBaseUrl":"https://@HOST@/portal","scopes":["openid"],
                    "authorizationEndpoint":"https://auth-@HOST@/oauth2/authorize",
                    "tokenEndpoint":"https://auth-@HOST@/oauth2/token","jwksUri":"https://auth-@HOST@/.well-known/jwks.json",
                    "redirectUri":"https://@HOST@/portal/auth/oidc/callback/portal-path-v1","browserBound":false}]},
                    "childBindings":{},"portalManifest":{},"portalEnvironment":"test"}},
                 "issuerBindings":{"portal":{"issuer":"https://auth-@HOST@","audience":"https://@HOST@/portal/api",
                                            "clientId":"portal-fixture"}}}
                """.replace("@HOST@", HOST));
        String digest = new TenantIngressMaterialCodec(JSON).digest(material);
        return """
                {"issuedAt":"%s","environment":"test","changeId":"9","revision":"7","attempt":1,
                 "state":"PUBLISHING","requestDigest":"%s","targets":[{"code":"alpha","host":"%s","authHost":"auth-%s",
                 "enabled":true,"fence":"4","applications":["portal"],"prior":[],
                 "snapshot":{"revision":"7","digest":"%s","state":"PREPARED","material":%s}}]}
                """.formatted(NOW, "a".repeat(64), HOST, HOST, digest, material);
    }

    private static void response(int status, String type, String body) {
        RESPONSE.set(new ExchangeResultBO(status, type, body));
    }

    private static void reply(HttpExchange exchange) throws IOException {
        try (exchange) {
            REQUEST.set(new ExchangeRequestBO(exchange.getRequestMethod(), exchange.getRequestURI().getRawPath(),
                    exchange.getRequestHeaders().getFirst(HttpHeaders.AUTHORIZATION),
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            var next = RESPONSE.get();
            exchange.getResponseHeaders().set(HttpHeaders.CONTENT_TYPE, next.type());
            byte[] bytes = next.body().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(next.status(), bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }

    private record ExchangeResultBO(int status, String type, String body) { }
    private record ExchangeRequestBO(String method, String path, String authorization, String body) { }
}
