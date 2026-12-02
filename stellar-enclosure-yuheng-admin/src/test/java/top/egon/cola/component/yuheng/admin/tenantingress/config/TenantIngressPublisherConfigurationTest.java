package top.egon.cola.component.yuheng.admin.tenantingress.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.web.bind.annotation.RestController;
import top.egon.cola.component.yuheng.admin.bootstrap.GatewayAdminApplication;
import top.egon.cola.component.yuheng.admin.bootstrap.TenantIngressPublisherApplication;
import top.egon.cola.component.yuheng.admin.config.GatewayPersistenceMigrationCli;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayKubernetesClient;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressAuthorityClient;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressPublisherServiceTokens;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressReconciler;
import top.egon.cola.platform.tianquan.shoubing.starter.ingress.TenantIngressReceiverEnum;

import javax.sql.DataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

class TenantIngressPublisherConfigurationTest {
    private static final String IDP = "egon.cola.platform.tianquan.shoubing.";
    private static final String PUBLISHER = TenantIngressPublisherProperties.PREFIX + ".";
    private static final String ISSUER = "https://issuer.fixture.invalid/tenants/123";
    private static final String AUTHORITY = "tianshu-authority";
    private static final String PROFILE = "tenant-entry-publisher";
    private static Path credentials;
    private static Path certificate;
    private static Path kubeToken;

    @BeforeAll
    static void fixture(@TempDir Path directory) throws Exception {
        credentials = directory.resolve("service-credentials.json");
        certificate = directory.resolve("authority.pem");
        kubeToken = directory.resolve("kube-token");
        Files.writeString(kubeToken, "local-fixture-token");
        var store = directory.resolve("authority.p12");
        keytool("-genkeypair", "-alias", "root", "-dname", "CN=fixture.invalid", "-keyalg", "RSA", "-keysize", "2048",
                "-storetype", "PKCS12", "-keystore", store.toString(), "-storepass", "fixture-local",
                "-validity", "2", "-noprompt");
        keytool("-exportcert", "-rfc", "-alias", "root", "-keystore", store.toString(),
                "-storepass", "fixture-local", "-file", certificate.toString());
        var json = new ObjectMapper();
        var root = json.createObjectNode();
        var registrations = root.putArray("registrations");
        Stream.concat(Stream.of(AUTHORITY), Arrays.stream(TenantIngressReceiverEnum.values())
                .map(TenantIngressPublisherConfigurationTest::receiver)).forEach(id ->
                registrations.addObject().put("registrationId", id).put("issuer", ISSUER)
                        .put("tokenUri", ISSUER + "/oauth2/token").put("clientId", "fixture-publisher")
                        .put("clientSecret", "local-fixture-credential").put("credentialVersion", 1));
        json.writeValue(credentials.toFile(), root);
    }

    @Test
    void startsTheNarrowContextWithActualProjectedMetadataAndTrustWithoutScheduling() {
        context(settings(), true).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(TenantIngressReconciler.class)
                    .hasSingleBean(TenantIngressAuthorityClient.class)
                    .hasSingleBean(TenantIngressPublisherServiceTokens.class).doesNotHaveBean(DataSource.class);
            assertThat(context.getBeanNamesForAnnotation(RestController.class)).isEmpty();
            assertThat(context.getBeanDefinitionNames()).noneMatch(name -> name.toLowerCase(Locale.ROOT).contains("outbox")
                    || name.equals("gatewayUrlExposurePublisher") || name.equals("gatewayAdminApplication"));
            var scope = context.getBean("tenantIngressGatewayKubernetesClient", GatewayKubernetesClient.class).scope();
            assertThat(scope.routeNamespace()).isEqualTo("stellar-tenant-entry-test");
            assertThat(scope.gateways()).containsExactly(new GatewayKubernetesClient.GatewayKey(
                    "stellar-web-test", "stellar-test-gw", "tenant-entry-https"));
            assertThat(scope.services()).isNotEmpty();
            assertThat(context.getBean("tenantIngressPublisherScheduler", ScheduledThreadPoolExecutor.class).getTaskCount()).isZero();
            var pool = context.getBean("tenantIngressPublisherProbeExecutor", ThreadPoolExecutor.class);
            assertThat(pool.getMaximumPoolSize()).isEqualTo(3);
            assertThat(pool.getQueue().remainingCapacity()).isEqualTo(100);
        });
    }

    @Test
    void rejectsMissingRequiredSettingOrUnknownPublisherProperty() {
        Map<String, Object> missing = settings();
        missing.remove(PUBLISHER + "authority.url");
        context(missing, true).run(context -> assertThat(context).hasFailed());
        Map<String, Object> unknown = settings();
        unknown.put(PUBLISHER + "authority.unrecognized", "reject-me");
        context(unknown, true).run(context -> assertThat(context).hasFailed());
    }

    @Test
    void rejectsMissingProjectionUnknownTlsAndADifferentConfiguredIssuer() {
        Map<String, Object> noProjection = settings();
        noProjection.remove(IDP + "projection.service-credentials-file");
        context(noProjection, true).run(context -> assertThat(context).hasFailed());
        Map<String, Object> wrongBundle = settings();
        wrongBundle.put(PUBLISHER + "authority.ssl-bundle", "not-present");
        context(wrongBundle, true).run(context -> assertThat(context).hasFailed());
        Map<String, Object> wrongIssuer = settings();
        wrongIssuer.put(PUBLISHER + "authority.issuer", "https://other.fixture.invalid/tenants/123");
        context(wrongIssuer, true).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasRootCauseMessage("TENANT_INGRESS_SERVICE_BINDING_INVALID");
        });
    }

    @Test
    void ordinaryContextAndWebContextCannotConstructThePublisher() {
        context(settings(), false).run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(TenantIngressReconciler.class));
        new WebApplicationContextRunner().withUserConfiguration(TenantIngressPublisherConfiguration.class)
                .withInitializer(context -> context.getEnvironment().setActiveProfiles(PROFILE))
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(TenantIngressReconciler.class));
    }

    @Test
    void onlyTheExactFirstArgumentDelegatesAndTheExistingMigrationRemainsReachable() {
        try (var publisher = mockStatic(TenantIngressPublisherApplication.class);
             var regular = mockStatic(SpringApplication.class);
             var migration = mockStatic(GatewayPersistenceMigrationCli.class)) {
            GatewayAdminApplication.main(new String[]{PROFILE, "--spring.config.location=file:/fixture.yml"});
            publisher.verify(() -> TenantIngressPublisherApplication.run("--spring.config.location=file:/fixture.yml"));
            GatewayAdminApplication.main(new String[]{"other", PROFILE});
            regular.verify(() -> SpringApplication.run(GatewayAdminApplication.class, "other", PROFILE));
            GatewayAdminApplication.main(new String[]{"migrate-only", "fixture"});
            migration.verify(() -> GatewayPersistenceMigrationCli.run(new String[]{"migrate-only", "fixture"}));
        }
    }

    @Test
    void privateBootstrapNamesItsNonWebContextAndStartsOnlyAfterRunReturns() {
        var springContext = mock(ConfigurableApplicationContext.class);
        var reconciler = mock(TenantIngressReconciler.class);
        String argument = "--spring.config.location=file:/fixture.yml";
        when(springContext.getBean(TenantIngressReconciler.class)).thenReturn(reconciler);
        try (var boot = mockConstruction(SpringApplication.class, (application, construction) ->
                when(application.run(argument)).thenReturn(springContext))) {
            TenantIngressPublisherApplication.run(argument);
            assertThat(boot.constructed()).hasSize(1);
            var application = boot.constructed().getFirst();
            var sequence = inOrder(application, springContext, reconciler);
            sequence.verify(application).setWebApplicationType(WebApplicationType.NONE);
            sequence.verify(application).setAdditionalProfiles(PROFILE);
            sequence.verify(application).setDefaultProperties(Map.of("spring.config.name", PROFILE));
            sequence.verify(application).run(argument);
            sequence.verify(springContext).getBean(TenantIngressReconciler.class);
            sequence.verify(reconciler).start();
        }
    }

    private static ApplicationContextRunner context(Map<String, Object> properties, boolean active) {
        return new ApplicationContextRunner().withUserConfiguration(TenantIngressPublisherConfiguration.class)
                .withInitializer(context -> {
                    if (active) context.getEnvironment().setActiveProfiles(PROFILE);
                    context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("ingress-fixture", properties));
                });
    }

    private static Map<String, Object> settings() {
        var map = new LinkedHashMap<String, Object>();
        map.put(PUBLISHER + "enabled", "true");
        map.put(PUBLISHER + "environment", "test");
        map.put(PUBLISHER + "route-namespace", "stellar-tenant-entry-test");
        map.put(PUBLISHER + "kubernetes.api-server", "https://127.0.0.1:1");
        map.put(PUBLISHER + "kubernetes.ca-file", certificate.toString());
        map.put(PUBLISHER + "kubernetes.token-file", kubeToken.toString());
        map.put(PUBLISHER + "probe.ssl-bundle", "fixture-ca");
        map.put(PUBLISHER + "probe.gateway-addresses[0]", "127.0.0.1");
        map.put(PUBLISHER + "probe.max-concurrency", "3");
        map.put("spring.ssl.bundle.pem.fixture-ca.truststore.certificate", certificate.toUri().toString());
        map.put(IDP + "enabled", "true");
        map.put(IDP + "issuer", ISSUER);
        map.put(IDP + "service-client.app-id", "publisher-fixture-app");
        map.put(IDP + "service-client.registration-id", AUTHORITY);
        map.put(IDP + "projection.service-credentials-file", credentials.toString());
        endpoint(map, PUBLISHER + "authority.", AUTHORITY);
        map.put(PUBLISHER + "authority.url",
                "https://authority.fixture.invalid/internal/v1/tenant-ingress/route-publications:resolve");
        for (TenantIngressReceiverEnum receiver : TenantIngressReceiverEnum.values()) {
            String name = receiver(receiver);
            String prefix = PUBLISHER + "receivers." + receiver.name() + ".";
            endpoint(map, prefix, name);
            map.put(prefix + "control-host", name + ".fixture.invalid");
        }
        return map;
    }

    private static void endpoint(Map<String, Object> map, String prefix, String registration) {
        String audience = "https://" + registration + ".fixture.invalid/api";
        map.put(prefix + "ssl-bundle", "fixture-ca");
        map.put(prefix + "registration-id", registration);
        map.put(prefix + "issuer", ISSUER);
        map.put(prefix + "audience", audience);
        map.put(prefix + "app-id", "publisher-fixture-app");
        map.put(prefix + "context", "TENANT");
        map.put(prefix + "control-tenant-id", "123");
        var transport = IDP + "transport.bindings." + registration + ".";
        map.put(transport + "version", "1");
        map.put(transport + "canonical-issuer", ISSUER);
        map.put(transport + "canonical-endpoint", ISSUER + "/oauth2/token");
        map.put(transport + "registration-id", registration);
        map.put(transport + "resource", audience);
        map.put(transport + "operation", "TOKEN");
        map.put(transport + "method", "POST");
        map.put(transport + "path", "/tenants/123/oauth2/token");
        map.put(transport + "namespace", "fixture-namespace");
        map.put(transport + "service", "fixture-token-service");
        map.put(transport + "port", "18120");
        map.put(transport + "transport", "HTTP");
    }

    private static String receiver(TenantIngressReceiverEnum receiver) {
        return receiver.name().toLowerCase(Locale.ROOT);
    }

    private static void keytool(String... arguments) throws Exception {
        String executable = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
        String[] command = Stream.concat(Stream.of(executable), Arrays.stream(arguments)).toArray(String[]::new);
        var process = new ProcessBuilder(command).redirectErrorStream(true).start();
        if (!process.waitFor(12, TimeUnit.SECONDS) || process.exitValue() != 0) {
            process.destroyForcibly();
            throw new IllegalStateException("could not generate isolated publisher trust");
        }
    }
}
