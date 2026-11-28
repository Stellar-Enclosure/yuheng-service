package top.egon.cola.component.yuheng.admin.config;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.micrometer.metrics.autoconfigure.MetricsAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.export.prometheus.PrometheusMetricsExportAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.jvm.JvmMetricsAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import top.egon.cola.component.yuheng.admin.exposure.config.GatewayUrlExposurePublisherConfiguration.RoleEnum;

class GatewayPublisherPrometheusEndpointTest {
    private static final String ENDPOINT = "gatewayPublisherPrometheusEndpoint";
    private static final String ENABLED = "stellar.worker.prometheus.enabled=true";
    private static final String PUBLISHER = "spring.profiles.active=publisher";
    private static final String ACTUATOR_PATH = "/actuator/prometheus";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(MetricsAutoConfiguration.class,
                    PrometheusMetricsExportAutoConfiguration.class, JvmMetricsAutoConfiguration.class))
            .withUserConfiguration(GatewayPublisherPrometheusConfiguration.class)
            .withPropertyValues("management.server.address=127.0.0.1", "management.server.port=0");

    @Test
    void keepsTheListenerClosedForAnUnconfiguredPublisherAndOptedInAdmin() {
        runner.withPropertyValues(PUBLISHER).run(context -> assertThat(context).doesNotHaveBean(ENDPOINT));
        runner.withPropertyValues(ENABLED).run(context -> assertThat(context).doesNotHaveBean(ENDPOINT));
    }

    @Test
    void anOptedInPublisherMustPassItsRoleValidationBeforeOpeningTheListener() {
        runner.withPropertyValues(PUBLISHER, ENABLED)
                .run(context -> assertThat(context).hasFailed());
        runner.withPropertyValues(PUBLISHER, ENABLED)
                .withBean("gatewayUrlExposureRole", RoleEnum.class, () -> RoleEnum.ADMIN)
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void neverStartsTheWorkerListenerInAServletContext() {
        new WebApplicationContextRunner()
                .withUserConfiguration(GatewayPublisherPrometheusConfiguration.class)
                .withPropertyValues(PUBLISHER, ENABLED)
                .run(context -> assertThat(context).doesNotHaveBean(ENDPOINT));
    }

    @Test
    void servesOnlyPrometheusGetFromTheExistingNonWebApplicationRegistry() {
        runner.withPropertyValues(PUBLISHER, ENABLED)
                .withBean("gatewayUrlExposureRole", RoleEnum.class, () -> RoleEnum.PUBLISHER)
                .run(context -> {
                    assertThat(context).hasBean(ENDPOINT);
                    var registry = context.getBean("prometheusMeterRegistry", PrometheusMeterRegistry.class);
                    registry.counter("test.yuheng.publisher.registry").increment();
                    var endpoint = context.getBean(ENDPOINT, GatewayPublisherPrometheusEndpoint.class);
                    String base = "http://127.0.0.1:" + endpoint.port();
                    try (var client = HttpClient.newHttpClient()) {
                        var scrape = client.send(HttpRequest.newBuilder(URI.create(base + ACTUATOR_PATH)).build(),
                                HttpResponse.BodyHandlers.ofString());
                        assertThat(scrape.statusCode()).isEqualTo(200);
                        assertThat(scrape.headers().firstValue("Content-Type")).hasValueSatisfying(
                                mime -> assertThat(mime).startsWith("text/plain"));
                        assertThat(scrape.body()).contains("jvm_memory_used_bytes", "test_yuheng_publisher_registry_total");

                        for (String path : new String[]{ACTUATOR_PATH + "/suffix", "/actuator/health", "/api/v1/yuheng/apps"}) {
                            var missing = client.send(HttpRequest.newBuilder(URI.create(base + path)).build(),
                                    HttpResponse.BodyHandlers.discarding());
                            assertThat(missing.statusCode()).isEqualTo(404);
                        }
                        var rejected = client.send(HttpRequest.newBuilder(URI.create(base + ACTUATOR_PATH))
                                        .POST(HttpRequest.BodyPublishers.noBody()).build(),
                                HttpResponse.BodyHandlers.discarding());
                        assertThat(rejected.statusCode()).isEqualTo(405);
                        assertThat(rejected.headers().firstValue("Allow")).contains("GET");
                    }
                });
    }
}
