package top.egon.cola.component.yuheng.admin.config;

import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnNotWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import top.egon.cola.component.yuheng.admin.exposure.config.GatewayUrlExposurePublisherConfiguration.RoleEnum;

@Configuration(value = "gatewayPublisherPrometheusConfiguration", proxyBeanMethods = false)
@Profile("publisher")
@ConditionalOnNotWebApplication
@ConditionalOnProperty(prefix = "stellar.worker.prometheus", name = "enabled", havingValue = "true")
class GatewayPublisherPrometheusConfiguration {
    @Bean(name = "gatewayPublisherPrometheusEndpoint", destroyMethod = "close")
    GatewayPublisherPrometheusEndpoint prometheusEndpoint(
            @Qualifier("gatewayUrlExposureRole") RoleEnum role,
            @Qualifier("prometheusMeterRegistry") PrometheusMeterRegistry registry,
            @Value("${management.server.address:0.0.0.0}") String address,
            @Value("${management.server.port:9090}") int port) throws IOException {
        if (role != RoleEnum.PUBLISHER) {
            throw new IllegalStateException("Prometheus listener requires the validated Yuheng publisher role");
        }
        return new GatewayPublisherPrometheusEndpoint(registry, new InetSocketAddress(address, port));
    }
}
