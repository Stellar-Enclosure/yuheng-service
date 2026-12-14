package top.egon.cola.component.yuheng.admin.reporting.controller.openapi;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import top.egon.cola.component.common.id.snowflake.SnowflakeIdGenerator;
import top.egon.cola.component.yuheng.admin.application.domain.bo.GatewayApplicationBO;
import top.egon.cola.component.yuheng.admin.application.repository.GatewayApplicationRepository;
import top.egon.cola.component.yuheng.admin.credential.repository.GatewayCredentialRepository;
import top.egon.cola.component.yuheng.admin.reporting.repository.GatewayHmacNonceRepository;
import top.egon.cola.component.yuheng.admin.reporting.service.GatewayReportAuthentication;
import top.egon.cola.component.yuheng.contract.reporting.GatewayCanonicalRequest;
import top.egon.cola.component.yuheng.contract.reporting.GatewayRequestSigner;
import top.egon.cola.component.yuheng.contract.reporting.openapi.GatewayOpenApiPushReportDTO;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GatewayReportHmacBootstrapTest {

    private static final Instant NOW = Instant.parse("2026-12-14T12:00:00Z");

    @BeforeAll
    static void initSnowflake() {
        SnowflakeIdGenerator.initialize(0L, Duration.ofMillis(5));
    }

    @Test
    void bootstrapHmacVerifiesSignatureAndAutoRegistersMissingApplication() throws Exception {
        GatewayCredentialRepository credentials = mock(GatewayCredentialRepository.class);
        GatewayApplicationRepository applications = mock(GatewayApplicationRepository.class);
        GatewayHmacNonceRepository nonces = mock(GatewayHmacNonceRepository.class);
        AtomicReference<GatewayApplicationBO> saved = new AtomicReference<>();

        when(applications.findByBizCodeAndApplicationCodeAndEnvAndDeletedFalse(
                "xingyuan", "tianxuan-service", "test"
        )).thenAnswer(invocation -> Optional.ofNullable(saved.get()));
        when(applications.save(any())).thenAnswer(invocation -> {
            GatewayApplicationBO bo = invocation.getArgument(0);
            saved.set(bo);
            return bo;
        });
        when(nonces.claim(any(), any(), any(), any())).thenReturn(true, false);

        GatewayReportHmacFilter filter = new GatewayReportHmacFilter(
                credentials,
                applications,
                nonces,
                null,
                new ObjectMapper().findAndRegisterModules(),
                Duration.ofMinutes(5),
                Clock.fixed(NOW, ZoneOffset.UTC),
                true,
                "bootstrap-ak-test",
                "bootstrap-sk-test"
        );

        byte[] body = "{\"reportId\":\"r-1\"}".getBytes(StandardCharsets.UTF_8);
        GatewayRequestSigner signer = new GatewayRequestSigner();
        GatewayCanonicalRequest canonical = new GatewayCanonicalRequest(
                "POST",
                GatewayOpenApiPushReportDTO.REPORT_PATH,
                Map.of(),
                NOW.toEpochMilli(),
                "nonce-1",
                body
        );

        MockHttpServletRequest request = buildSignedRequest(canonical, body, signer.sign(canonical, "bootstrap-sk-test"));
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<GatewayReportAuthentication> captured = new AtomicReference<>();
        MockFilterChain chain = new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
                captured.set((GatewayReportAuthentication) req.getAttribute(
                        GatewayReportAuthentication.REQUEST_ATTRIBUTE
                ));
            }
        };

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(saved.get()).isNotNull();
        assertThat(captured.get()).isNotNull();
        assertThat(captured.get().bizCode()).isEqualTo("xingyuan");
        assertThat(captured.get().applicationCode()).isEqualTo("tianxuan-service");
        assertThat(captured.get().env()).isEqualTo("test");
        assertThat(captured.get().namespace()).isEqualTo("ziwei-test");

        MockHttpServletRequest replayRequest = buildSignedRequest(canonical, body, signer.sign(canonical, "bootstrap-sk-test"));
        MockHttpServletResponse replayResponse = new MockHttpServletResponse();
        filter.doFilter(replayRequest, replayResponse, new MockFilterChain());
        assertThat(replayResponse.getStatus()).isEqualTo(409);
    }

    private static MockHttpServletRequest buildSignedRequest(
            GatewayCanonicalRequest canonical,
            byte[] body,
            String signature) {
        MockHttpServletRequest request = new MockHttpServletRequest(
                "POST",
                GatewayOpenApiPushReportDTO.REPORT_PATH
        );
        request.setContentType("application/json");
        request.setContent(body);
        request.addHeader(GatewayRequestSigner.ACCESS_KEY_HEADER, "bootstrap-ak-test");
        request.addHeader(GatewayRequestSigner.TIMESTAMP_HEADER, Long.toString(canonical.timestamp()));
        request.addHeader(GatewayRequestSigner.NONCE_HEADER, canonical.nonce());
        request.addHeader(GatewayRequestSigner.CONTENT_SHA256_HEADER, canonical.contentSha256());
        request.addHeader(GatewayRequestSigner.SIGNATURE_HEADER, signature);
        request.addHeader("X-Yuheng-Biz-Code", "xingyuan");
        request.addHeader("X-Yuheng-Application-Code", "tianxuan-service");
        request.addHeader("X-Yuheng-Env", "test");
        request.addHeader("X-Yuheng-Namespace", "ziwei-test");
        return request;
    }
}
