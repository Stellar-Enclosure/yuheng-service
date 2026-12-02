package top.egon.cola.component.yuheng.admin.tenantingress.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import jakarta.validation.Validation;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.boot.ssl.SslStoreBundle;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import top.egon.cola.component.yuheng.admin.tenantingress.config.TenantIngressPublisherProperties;
import top.egon.cola.component.yuheng.admin.tenantingress.config.TenantIngressPublisherProperties.Enabled;
import top.egon.cola.component.yuheng.admin.tenantingress.config.TenantIngressPublisherProperties.KubernetesProperties;
import top.egon.cola.component.yuheng.admin.tenantingress.config.TenantIngressPublisherProperties.ProbeProperties;
import top.egon.cola.component.yuheng.admin.tenantingress.config.TenantIngressPublisherProperties.ServiceEndpointBO;
import top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO;
import top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.ActionEnum;
import top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.HistoryDTO;
import top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.ResolveResult;
import top.egon.cola.component.yuheng.admin.tenantingress.domain.dto.TenantIngressPublicationDTO.CurrentTargetResult;
import top.egon.cola.platform.tianquan.shoubing.contract.ServiceTokenContext;
import top.egon.cola.platform.tianquan.shoubing.starter.ingress.TenantIngressReceiverEnum;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TenantIngressHttpsClientTest {
    static final String HOST = "tenant-control.fixture.invalid";
    static final String BUNDLE = "receiver-ca";
    static final InetAddress LOOPBACK = InetAddress.ofLiteral("127.0.0.1");
    static final Duration BUDGET = Duration.ofSeconds(3);
    private static final AtomicInteger REQUESTS = new AtomicInteger();
    private static final AtomicReference<String> AUTHORITY = new AtomicReference<>();
    private static TlsFixtureBO fixture;

    @BeforeAll static void open(@TempDir Path directory) throws Exception {
        fixture = TlsFixtureBO.start(directory, List.of(HOST), request -> {
            REQUESTS.incrementAndGet();
            AUTHORITY.set(request.getRequestHeaders().getFirst(HttpHeaders.HOST));
            try (request) {
                switch (request.getRequestURI().getRawPath()) {
                    case "/redirect" -> {
                        request.getResponseHeaders().set(HttpHeaders.LOCATION, "/resolve");
                        request.sendResponseHeaders(302, -1);
                    }
                    case "/over-limit" -> {
                        byte[] bytes = new byte[8192];
                        request.sendResponseHeaders(200, bytes.length);
                        request.getResponseBody().write(bytes);
                    }
                    case "/slow-body" -> {
                        request.sendResponseHeaders(200, 0);
                        for (int i = 0; i < 15; i++) {
                            request.getResponseBody().write(1);
                            request.getResponseBody().flush();
                            try {
                                Thread.sleep(150);
                            } catch (InterruptedException interrupted) {
                                Thread.currentThread().interrupt();
                                return;
                            }
                        }
                    }
                    default -> {
                        byte[] body = "candidate".getBytes(StandardCharsets.UTF_8);
                        request.sendResponseHeaders(200, body.length);
                        request.getResponseBody().write(body);
                    }
                }
            }
        });
    }

    @AfterAll static void close() { fixture.close(); }

    @Test void pinnedAddressPreservesVirtualHostAndTlsIdentity() throws Exception {
        var reply = get(HOST, BUNDLE, "/resolve", BUDGET, 1024);
        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.certificateDigest()).matches("[0-9a-f]{64}");
        assertThat(AUTHORITY.get()).isEqualTo(HOST + ":" + fixture.port());
        byte[] contents = reply.body();
        contents[0] = 0;
        assertThat(new String(reply.body(), StandardCharsets.UTF_8)).isEqualTo("candidate");
    }

    @Test void rejectsWrongTrustAndDnsSanBeforeAnyHttpRequest() {
        int count = REQUESTS.get();
        assertThatThrownBy(() -> get("wrong.fixture.invalid", BUNDLE, "/resolve", BUDGET, 1024))
                .hasMessage("TENANT_INGRESS_HTTPS_UNAVAILABLE");
        assertThatThrownBy(() -> get(HOST, "wrong-ca", "/resolve", BUDGET, 1024))
                .hasMessage("TENANT_INGRESS_HTTPS_UNAVAILABLE");
        assertThat(REQUESTS.get()).isEqualTo(count);
    }

    @Test void responseDoesNotFollowRedirectAndLimitsBodyAndTotalWallTime() throws Exception {
        int count = REQUESTS.get();
        var redirect = get(HOST, BUNDLE, "/redirect", BUDGET, 1024);
        assertThat(redirect.status()).isEqualTo(302);
        assertThat(redirect.headers().getLocation()).isEqualTo(URI.create("/resolve"));
        assertThat(REQUESTS.get()).isEqualTo(count + 1);
        assertThatThrownBy(() -> get(HOST, BUNDLE, "/over-limit", BUDGET, 1024))
                .hasMessage("TENANT_INGRESS_HTTPS_UNAVAILABLE");
        assertThatThrownBy(() -> get(HOST, BUNDLE, "/slow-body", Duration.ofMillis(700), 1024))
                .hasMessage("TENANT_INGRESS_HTTPS_UNAVAILABLE");
    }

    @Test void strictWireRejectsNonTextIdsAndKeepsFixedActionCode() throws Exception {
        var mapper = TenantIngressPublicationDTO.strictMapper(new ObjectMapper());
        String valid = """
                {"code":"demo","host":"demo.fixture.invalid","revision":"123","fence":"4","digest":"sha"}
                """;
        assertThat(mapper.readValue(valid, HistoryDTO.class).revision()).isEqualTo("123");
        assertThat(mapper.writeValueAsString(ActionEnum.STOP_RENEWAL)).isEqualTo("\"STOP_RENEWAL\"");
        assertThatThrownBy(() -> mapper.readValue(valid.replace("\"123\"", "123"), HistoryDTO.class)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> mapper.readValue(valid.replace("\"revision\"", "\"other\""), HistoryDTO.class)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> mapper.readValue(valid + " {}", HistoryDTO.class)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> mapper.readValue(valid.replace("\"revision\"", "\"code\""), HistoryDTO.class)).isInstanceOf(IOException.class);
        assertThat(new TenantIngressPublisherProperties().isEnabled()).isFalse();
    }

    @Test void approvedTransportSupportsAnExplicit32MiBAuthorityBudgetOnly() throws Exception {
        assertThat(get(HOST, BUNDLE, "/resolve", BUDGET, 32 * 1024 * 1024).status()).isEqualTo(200);
        assertThatThrownBy(() -> get(HOST, BUNDLE, "/resolve", BUDGET, 32 * 1024 * 1024 + 1))
                .hasMessage("TENANT_INGRESS_HTTPS_REQUEST_INVALID");
    }

    @Test void enabledPublisherAndAuthorityWireHaveOwningValidation() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            var missingConfig = new TenantIngressPublisherProperties().setEnabled(true);
            assertThat(validator.validate(missingConfig, Enabled.class)).isNotEmpty();
            var invalid = new ResolveResult(Instant.now(), "test", "chg", "0", 1, "PUBLISHING", "f".repeat(64), List.of());
            assertThat(validator.validate(invalid)).extracting(item -> item.getPropertyPath().toString()).contains("revision");
            var empty = new ResolveResult(Instant.now(), "test", null, null, null, null, null, List.of());
            assertThat(validator.validate(empty)).isEmpty();
            var invalidNested = new CurrentTargetResult("demo", "demo.fixture.invalid", "auth-demo.fixture.invalid", true,
                    "bad", List.of("portal"), null, List.of());
            var head = new ResolveResult(Instant.now(), "test", "chg", "123", 1, "PUBLISHING", "f".repeat(64), List.of(invalidNested));
            assertThat(validator.validate(head)).extracting(item -> item.getPropertyPath().toString()).contains("targets[0].fence");
        }
    }

    @Test void enabledRoleConstraintsDistinguishAuthorityAndReceiversAndBindTheWholeConfiguration() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            var safe = configured();
            assertThat(validator.validate(safe, Enabled.class)).isEmpty();
            safe.getAuthority().setContext(ServiceTokenContext.PLATFORM);
            assertThat(validator.validate(safe, Enabled.class)).extracting(violation -> violation.getPropertyPath().toString())
                    .contains("authority.controlIdentityValid");
            safe.getAuthority().setContext(ServiceTokenContext.TENANT).setUrl(null);
            safe.getReceivers().get(TenantIngressReceiverEnum.SHOUBING).setControlHost(null);
            assertThat(validator.validate(safe, Enabled.class)).extracting(violation -> violation.getPropertyPath().toString())
                    .contains("authority.url", "receivers[SHOUBING].controlHost");
            safe.getReceivers().remove(TenantIngressReceiverEnum.YUHENG);
            safe.getProbe().setRequestBudget(Duration.ofMillis(5_001));
            assertThat(validator.validate(safe, Enabled.class)).extracting(violation -> violation.getPropertyPath().toString())
                    .contains("receiverCoverageExact", "probe.budgetValid");
        }
    }

    private static TenantIngressPublisherProperties configured() {
        var receivers = new EnumMap<TenantIngressReceiverEnum, ServiceEndpointBO>(TenantIngressReceiverEnum.class);
        for (var receiver : TenantIngressReceiverEnum.values()) receivers.put(receiver, configuredEndpoint().setControlHost(HOST));
        return new TenantIngressPublisherProperties().setEnabled(true).setEnvironment("test").setRouteNamespace("stellar-tenant-entry-fixture")
                .setProbe(new ProbeProperties().setGatewayAddresses(List.of("127.0.0.1")).setSslBundle(BUNDLE))
                .setKubernetes(new KubernetesProperties().setApiServer(URI.create("https://api.fixture.invalid"))
                        .setCaFile(Path.of("/fixture/ca.pem")).setTokenFile(Path.of("/fixture/token")))
                .setAuthority(configuredEndpoint().setUrl(URI.create("https://tian.fixture.invalid/internal/v1/tenant-ingress/route-publications:resolve")))
                .setReceivers(receivers);
    }

    private static ServiceEndpointBO configuredEndpoint() {
        return new ServiceEndpointBO().setSslBundle(BUNDLE).setAppId("yuheng.publisher").setRegistrationId("publisher.fixture")
                .setIssuer(URI.create("https://legacy-idp.fixture.invalid/tenants/1001"))
                .setAudience(URI.create("https://resource.fixture.invalid/api")).setContext(ServiceTokenContext.TENANT)
                .setControlTenantId("1001");
    }

    private static TenantIngressHttpsClient.ResponseBO get(String host, String bundle, String path, Duration budget,
            int maxBytes) throws Exception {
        return new TenantIngressHttpsClient(fixture.bundles()).exchange(fixture.uri(host, path), LOOPBACK,
                bundle, HttpMethod.GET, new HttpHeaders(), null, budget, maxBytes);
    }

    static final class TlsFixtureBO implements AutoCloseable {
        private static final char[] PASSWORD = "fixture-local".toCharArray();
        private final HttpsServer server;
        private final ExecutorService executor;
        private final SslBundle trusted;

        private TlsFixtureBO(HttpsServer server, ExecutorService executor, SslBundle trusted) {
            this.server = server;
            this.executor = executor;
            this.trusted = trusted;
        }

        static TlsFixtureBO start(Path directory, List<String> domains, HttpHandler handler) throws Exception {
            var storePath = directory.resolve("fixture.p12");
            var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                    "-genkeypair", "-alias", "fixture", "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=" + domains.getFirst(),
                    "-storetype", "PKCS12", "-keystore", storePath.toString(), "-storepass", new String(PASSWORD),
                    "-validity", "2", "-noprompt"));
            String san = "SAN=" + String.join(",", domains.stream().map(name -> "dns:" + name).toList());
            command.addAll(List.of("-ext", san));
            var process = new ProcessBuilder(command).redirectErrorStream(true).start();
            if (!process.waitFor(10, TimeUnit.SECONDS) || process.exitValue() != 0) {
                process.destroyForcibly();
                throw new IOException("could not create local TLS test certificate");
            }
            var keys = KeyStore.getInstance("PKCS12");
            try (var input = Files.newInputStream(storePath)) { keys.load(input, PASSWORD); }
            var trust = KeyStore.getInstance("PKCS12");
            trust.load(null, null);
            trust.setCertificateEntry("fixture", keys.getCertificate("fixture"));
            var trusted = SslBundle.of(SslStoreBundle.of(null, null, trust));
            var server = HttpsServer.create(new InetSocketAddress(LOOPBACK, 0), 10);
            server.setHttpsConfigurator(new HttpsConfigurator(SslBundle.of(SslStoreBundle.of(keys,
                    new String(PASSWORD), null)).createSslContext()));
            var executor = Executors.newVirtualThreadPerTaskExecutor();
            server.setExecutor(executor);
            server.createContext("/", handler);
            server.start();
            return new TlsFixtureBO(server, executor, trusted);
        }

        int port() { return server.getAddress().getPort(); }
        URI uri(String host, String path) { return URI.create("https://" + host + ":" + port() + path); }
        SslBundle trusted() { return trusted; }

        SslBundles bundles() throws Exception {
            var bundles = mock(SslBundles.class);
            when(bundles.getBundle(BUNDLE)).thenReturn(trusted);
            var empty = KeyStore.getInstance("PKCS12");
            empty.load(null, null);
            when(bundles.getBundle("wrong-ca")).thenReturn(SslBundle.of(SslStoreBundle.of(null, null, empty)));
            return bundles;
        }

        @Override public void close() {
            server.stop(0);
            executor.shutdownNow();
        }
    }
}
