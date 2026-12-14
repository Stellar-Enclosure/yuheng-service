package top.egon.cola.component.yuheng.admin.config.properties;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GatewayAdminOpenApiPropertiesTest {

    @Test
    void exposesTheApprovedBoundedPushValidationDefaults() {
        GatewayAdminOpenApiProperties properties =
                new GatewayAdminOpenApiProperties();

        assertThat(properties.getMaximumDocumentBytes()).isEqualTo(5 * 1024 * 1024);
        assertThat(properties.getMaximumOperations()).isEqualTo(5_000);
        assertThat(properties.getMaximumSchemaNodes()).isEqualTo(50_000);
        assertThat(properties.getMaximumRefDepth()).isEqualTo(64);
        properties.validate();
    }

    @Test
    void rejectsOutOfRangeValidationBounds() {
        GatewayAdminOpenApiProperties properties =
                new GatewayAdminOpenApiProperties();
        properties.setMaximumDocumentBytes(0);

        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maximum-document-bytes");
    }

    @Test
    void baseAndLocalProfilesExposeTheSameOpenApiKeyStructure()
            throws Exception {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        Set<String> base = keys(loader.load(
                "base",
                new ClassPathResource("application.yml")
        ));
        Set<String> local = keys(loader.load(
                "local",
                new ClassPathResource("application-local.yml")
        ));

        assertThat(base).containsExactlyInAnyOrder(
                "maximum-document-bytes",
                "maximum-operations",
                "maximum-schema-nodes",
                "maximum-ref-depth"
        );
        assertThat(local).containsExactlyInAnyOrderElementsOf(base);
    }

    private Set<String> keys(List<PropertySource<?>> sources) {
        Set<String> keys = new LinkedHashSet<>();
        for (PropertySource<?> source : sources) {
            if (source instanceof EnumerablePropertySource<?> enumerable) {
                for (String key : enumerable.getPropertyNames()) {
                    if (key.startsWith("yuheng.admin.openapi.")) {
                        keys.add(key.substring(
                                "yuheng.admin.openapi.".length()
                        ));
                    }
                }
            }
        }
        return keys;
    }
}
