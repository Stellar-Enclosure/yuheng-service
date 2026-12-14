package top.egon.cola.component.yuheng.openapi.config;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.util.Map;

/**
 * Ensures Springdoc OpenAPI 3.1 in-memory generation beans are active whenever
 * the single {@code egon.cola.component.yuheng.openapi.enabled=true} switch is
 * turned on.
 */
public final class GatewayOpenApiEnvironmentPostProcessor
        implements EnvironmentPostProcessor, Ordered {

    private static final String PROPERTY_SOURCE_NAME =
            "yuhengOpenApiPushDefaults";

    @Override
    public void postProcessEnvironment(
            ConfigurableEnvironment environment,
            SpringApplication application) {
        boolean enabled = Boolean.parseBoolean(
                environment.getProperty(
                        "egon.cola.component.yuheng.openapi.enabled",
                        "false"
                )
        );
        if (!enabled) {
            return;
        }
        environment.getPropertySources().addFirst(new MapPropertySource(
                PROPERTY_SOURCE_NAME,
                Map.of(
                        "springdoc.api-docs.enabled", "true",
                        "springdoc.api-docs.version", "OPENAPI_3_1"
                )
        ));
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
