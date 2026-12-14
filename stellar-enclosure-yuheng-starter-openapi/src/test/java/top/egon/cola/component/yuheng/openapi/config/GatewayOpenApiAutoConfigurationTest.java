package top.egon.cola.component.yuheng.openapi.config;

import io.swagger.v3.oas.models.OpenAPI;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import top.egon.cola.component.yuheng.openapi.customizer.EgonOpenApiCustomizer;
import top.egon.cola.component.yuheng.openapi.customizer.EgonOperationCustomizer;

import static org.assertj.core.api.Assertions.assertThat;

class GatewayOpenApiAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner()
                    .withUserConfiguration(PropertyBindingFixture.class, GatewayOpenApiAutoConfiguration.class)
                    .withPropertyValues(
                            "egon.cola.component.yuheng.openapi.enabled=true",
                            "egon.cola.component.yuheng.openapi.biz-code=trade",
                            "egon.cola.component.yuheng.openapi.application-code=order-service",
                            "egon.cola.component.yuheng.openapi.artifact-version=1.0.0",
                            "egon.cola.component.yuheng.openapi.build-id=build-1",
                            "egon.cola.component.yuheng.openapi.published-groups[0]=orders"
                    );

    @Test
    void exposesLiveNamedGovernanceWhenEnabled() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(GatewayOpenApiProperties.class);
            assertThat(context).hasSingleBean(EgonOperationCustomizer.class);
            assertThat(context).hasSingleBean(EgonOpenApiCustomizer.class);
            assertThat(context).hasBean("egonOperationCustomizer");
            assertThat(context).hasBean("egonOpenApiCustomizer");
            var document = new OpenAPI().openapi("3.1.0");
            context.getBean("egonOpenApiCustomizer", EgonOpenApiCustomizer.class).customise(document, "orders");
            assertThat(document.getOpenapi()).isEqualTo("3.1.0");
            assertThat(document.getExtensions()).containsKey("x-egon-service");
            assertThat(context.getBean(GatewayOpenApiProperties.class).getPublishedGroups()).containsExactly("orders");
        });
    }

    @Test
    void disabledDocumentationDoesNotContributeAnyGovernanceBeans() {
        contextRunner.withPropertyValues("egon.cola.component.yuheng.openapi.enabled=false").run(context -> {
            assertThat(context).hasNotFailed()
                    .doesNotHaveBean("egonOperationCustomizer")
                    .doesNotHaveBean("egonOpenApiCustomizer");
        });
    }

    @Test
    void retiredPullAndDdcTransportsAreAbsentFromRuntimeClasspath() {
        String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        assertThat(classpath).contains("springdoc-openapi-starter-common", "stellar-enclosure-yuheng-contract")
                .doesNotContain("stellar-enclosure-tianshu-http-registration-starter", "stellar-enclosure-component-rpc-tianshu-adapter");
        assertThat(org.springframework.util.ClassUtils.isPresent(
                "top.egon.cola.component.tianshu.http.registration.DdcHttpRegistrationContributor", getClass().getClassLoader())).isFalse();
    }

    @Configuration(value = "openApiPropertyBindingFixture", proxyBeanMethods = false)
    @EnableConfigurationProperties
    static class PropertyBindingFixture {
    }
}
