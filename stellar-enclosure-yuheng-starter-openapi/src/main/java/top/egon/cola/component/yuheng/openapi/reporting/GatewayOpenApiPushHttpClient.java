package top.egon.cola.component.yuheng.openapi.reporting;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import top.egon.cola.component.yuheng.contract.reporting.GatewayCanonicalRequest;
import top.egon.cola.component.yuheng.contract.reporting.GatewayRequestSigner;
import top.egon.cola.component.yuheng.contract.reporting.openapi.GatewayOpenApiPushReportDTO;
import top.egon.cola.component.yuheng.contract.reporting.openapi.GatewayOpenApiPushReportResultDTO;
import top.egon.cola.component.yuheng.openapi.config.GatewayOpenApiProperties;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * HMAC-signed HTTP push client submitting in-memory OpenAPI 3.1 documents to
 * Gateway Admin at startup.
 */
@Slf4j
public final class GatewayOpenApiPushHttpClient {

    private final GatewayOpenApiProperties properties;
    private final RestClient client;
    private final Clock clock;
    private final GatewayRequestSigner signer = new GatewayRequestSigner();
    private final ObjectMapper objectMapper = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .defaultPropertyInclusion(JsonInclude.Value.construct(
                    JsonInclude.Include.NON_NULL,
                    JsonInclude.Include.ALWAYS
            ))
            .build();

    public GatewayOpenApiPushHttpClient(GatewayOpenApiProperties properties) {
        this(properties, buildRestClient(properties), Clock.systemUTC());
    }

    public GatewayOpenApiPushHttpClient(
            GatewayOpenApiProperties properties,
            RestClient client,
            Clock clock) {
        this.properties = properties;
        this.client = client;
        this.clock = clock;
    }

    public GatewayOpenApiPushReportResultDTO submit(
            GatewayOpenApiPushReportDTO report) {
        byte[] payload = serialize(report);
        long timestamp = clock.millis();
        String nonce = UUID.randomUUID().toString().replace("-", "");
        GatewayCanonicalRequest canonical = new GatewayCanonicalRequest(
                "POST",
                GatewayOpenApiPushReportDTO.REPORT_PATH,
                Map.of(),
                timestamp,
                nonce,
                payload
        );
        GatewayOpenApiProperties.Reporting reporting = properties.getReporting();
        try {
            return client.post()
                    .uri(GatewayOpenApiPushReportDTO.REPORT_PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(GatewayRequestSigner.ACCESS_KEY_HEADER, reporting.getAccessKey())
                    .header(GatewayRequestSigner.TIMESTAMP_HEADER, Long.toString(timestamp))
                    .header(GatewayRequestSigner.NONCE_HEADER, nonce)
                    .header(GatewayRequestSigner.CONTENT_SHA256_HEADER, canonical.contentSha256())
                    .header(
                            GatewayRequestSigner.SIGNATURE_HEADER,
                            signer.sign(canonical, reporting.getSecretKey())
                    )
                    .header("X-Yuheng-Contract-Version", GatewayOpenApiPushReportDTO.CONTRACT_VERSION)
                    .header("X-Yuheng-Report-Id", report.reportId())
                    .header("X-Yuheng-Biz-Code", report.bizCode())
                    .header("X-Yuheng-Application-Code", report.applicationCode())
                    .header("X-Yuheng-Env", report.env())
                    .header("X-Yuheng-Namespace", report.namespace())
                    .body(payload)
                    .retrieve()
                    .body(GatewayOpenApiPushReportResultDTO.class);
        } catch (RestClientResponseException failure) {
            throw new GatewayOpenApiPushTransportException(
                    "OpenAPI push report failed with HTTP "
                            + failure.getStatusCode().value()
                            + ": " + failure.getResponseBodyAsString(),
                    failure
            );
        } catch (RuntimeException failure) {
            throw new GatewayOpenApiPushTransportException(
                    "OpenAPI push report transport failed: " + failure.getMessage(),
                    failure
            );
        }
    }

    private byte[] serialize(GatewayOpenApiPushReportDTO report) {
        try {
            return objectMapper.writeValueAsBytes(report);
        } catch (JsonProcessingException failure) {
            throw new IllegalArgumentException(
                    "OpenAPI push report cannot be serialized",
                    failure
            );
        }
    }

    private static RestClient buildRestClient(GatewayOpenApiProperties properties) {
        GatewayOpenApiProperties.Reporting reporting = properties.getReporting();
        String baseUrl = reporting.getAdminBaseUrl();
        if (baseUrl == null || baseUrl.isBlank()) {
            return RestClient.builder().build();
        }
        HttpClient.Builder builder = HttpClient.newBuilder()
                .connectTimeout(reporting.getConnectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER);
        SSLContext sslContext = buildSslContextIfConfigured(reporting.getCaCertFile());
        if (sslContext != null) {
            builder.sslContext(sslContext);
        }
        JdkClientHttpRequestFactory requestFactory =
                new JdkClientHttpRequestFactory(builder.build());
        requestFactory.setReadTimeout(reporting.getReadTimeout());
        return RestClient.builder()
                .baseUrl(baseUrl.trim())
                .requestFactory(requestFactory)
                .build();
    }

    private static SSLContext buildSslContextIfConfigured(String caCertFile) {
        if (caCertFile == null || caCertFile.isBlank()) {
            return null;
        }
        Path path = Path.of(caCertFile.trim());
        if (!Files.isReadable(path)) {
            log.debug("Configured Yuheng OpenAPI CA file {} is not present; using JVM default truststore", path);
            return null;
        }
        try {
            KeyStore keyStore = KeyStore.getInstance(KeyStore.getDefaultType());
            keyStore.load(null, null);

            TrustManagerFactory defaultTmf = TrustManagerFactory.getInstance(
                    TrustManagerFactory.getDefaultAlgorithm()
            );
            defaultTmf.init((KeyStore) null);
            int idx = 0;
            for (TrustManager tm : defaultTmf.getTrustManagers()) {
                if (tm instanceof X509TrustManager x509) {
                    for (X509Certificate cert : x509.getAcceptedIssuers()) {
                        keyStore.setCertificateEntry("jvm-default-" + (idx++), cert);
                    }
                }
            }

            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            try (InputStream in = Files.newInputStream(path)) {
                Collection<? extends Certificate> certs = cf.generateCertificates(in);
                int customIdx = 0;
                for (Certificate cert : certs) {
                    keyStore.setCertificateEntry("yuheng-ca-" + (customIdx++), cert);
                }
            }

            TrustManagerFactory combinedTmf = TrustManagerFactory.getInstance(
                    TrustManagerFactory.getDefaultAlgorithm()
            );
            combinedTmf.init(keyStore);
            SSLContext sslContext = SSLContext.getInstance("TLS");
            sslContext.init(null, combinedTmf.getTrustManagers(), new SecureRandom());
            return sslContext;
        } catch (Exception failure) {
            throw new IllegalStateException(
                    "Failed to initialize SSLContext from caCertFile " + path,
                    failure
            );
        }
    }

    public static final class GatewayOpenApiPushTransportException extends RuntimeException {

        public GatewayOpenApiPushTransportException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
