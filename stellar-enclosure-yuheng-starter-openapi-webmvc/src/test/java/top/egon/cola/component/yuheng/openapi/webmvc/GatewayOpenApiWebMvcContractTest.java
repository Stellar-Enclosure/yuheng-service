package top.egon.cola.component.yuheng.openapi.webmvc;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springdoc.core.models.GroupedOpenApi;
import top.egon.cola.component.yuheng.openapi.annotation.EgonApiCatalog;
import top.egon.cola.component.yuheng.openapi.annotation.EgonGatewayPolicy;
import top.egon.cola.component.yuheng.openapi.reporting.GatewayOpenApiDocumentGenerator;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class GatewayOpenApiWebMvcContractTest {

    private final WebApplicationContextRunner runner =
            new WebApplicationContextRunner()
                    .withUserConfiguration(TestApplication.class)
                    .withPropertyValues(
                            "egon.cola.component.yuheng.openapi.enabled=true",
                            "egon.cola.component.yuheng.openapi.biz-code=trade",
                            "egon.cola.component.yuheng.openapi.application-code=order-service",
                            "egon.cola.component.yuheng.openapi.artifact-version=1.0.0",
                            "egon.cola.component.yuheng.openapi.build-id=build-1",
                            "egon.cola.component.yuheng.openapi.published-groups[0]=orders",
                            "egon.cola.component.yuheng.openapi.published-groups[1]=inventory",
                            "springdoc.api-docs.version=OPENAPI_3_1"
                    );

    @Test
    void generatesOpenApi31DocumentsInMemoryForExplicitAndAutoRegisteredGroups() {
        runner.run(context -> {
            GatewayOpenApiDocumentGenerator generator =
                    context.getBean(GatewayOpenApiDocumentGenerator.class);
            Map<String, String> docs = generator.generate(
                    List.of("orders", "inventory")
            );

            assertThat(docs).containsKeys("orders", "inventory");
            assertThat(docs.get("orders"))
                    .contains("\"openapi\":\"3.1.")
                    .contains("\"openapiGroup\":\"orders\"")
                    .contains("orders.list")
                    .doesNotContain("unannotated.internal");
            assertThat(docs.get("inventory"))
                    .contains("\"openapi\":\"3.1.")
                    .contains("\"openapiGroup\":\"inventory\"")
                    .contains("inventory.list")
                    .doesNotContain("orders.list")
                    .doesNotContain("unannotated.internal");
        });
    }

    @Test
    void generatesOpenApi31DocumentsInMemoryWithZeroExplicitGroupedOpenApiBeans() {
        new WebApplicationContextRunner()
                .withUserConfiguration(ZeroGroupBeanApplication.class)
                .withPropertyValues(
                        "egon.cola.component.yuheng.openapi.enabled=true",
                        "egon.cola.component.yuheng.openapi.biz-code=trade",
                        "egon.cola.component.yuheng.openapi.application-code=inventory-only",
                        "egon.cola.component.yuheng.openapi.artifact-version=1.0.0",
                        "egon.cola.component.yuheng.openapi.build-id=build-1",
                        "egon.cola.component.yuheng.openapi.published-groups[0]=inventory",
                        "springdoc.api-docs.version=OPENAPI_3_1"
                )
                .run(context -> {
                    GatewayOpenApiDocumentGenerator generator =
                            context.getBean(GatewayOpenApiDocumentGenerator.class);
                    Map<String, String> docs = generator.generate(List.of("inventory"));
                    assertThat(docs.get("inventory"))
                            .contains("\"openapi\":\"3.1.")
                            .contains("\"openapiGroup\":\"inventory\"")
                            .contains("inventory.list");
                });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    static class ZeroGroupBeanApplication {

        @Bean("inventoryController")
        InventoryController inventoryController() {
            return new InventoryController();
        }
    }

    @Slf4j
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    static class TestApplication {

        @Bean("orders")
        GroupedOpenApi orders() {
            return GroupedOpenApi.builder()
                    .group("orders")
                    .pathsToMatch("/orders/**")
                    .build();
        }

        @Bean("orderController")
        OrderController orderController() {
            return new OrderController();
        }

        @Bean("inventoryController")
        InventoryController inventoryController() {
            return new InventoryController();
        }

        @Bean("internalController")
        InternalController internalController() {
            return new InternalController();
        }
    }

    @RestController("orderController")
    @Tag(name = "orders")
    @EgonApiCatalog(
            businessDomainCode = "trade",
            entityDomainCode = "order",
            interfaceGroupCode = "orders"
    )
    static class OrderController {

        @GetMapping("/orders")
        @Operation(operationId = "orders.list")
        @EgonGatewayPolicy(exposure = EgonGatewayPolicy.Exposure.EXTERNAL)
        Map<String, String> list() {
            return Map.of("status", "ok");
        }
    }

    @RestController("inventoryController")
    @Tag(name = "inventory")
    @EgonApiCatalog(
            businessDomainCode = "trade",
            entityDomainCode = "inventory",
            interfaceGroupCode = "inventory"
    )
    static class InventoryController {

        @GetMapping("/inventory")
        @Operation(operationId = "inventory.list")
        @EgonGatewayPolicy(exposure = EgonGatewayPolicy.Exposure.EXTERNAL)
        Map<String, String> list() {
            return Map.of("status", "ok");
        }
    }

    @RestController("internalController")
    static class InternalController {

        @GetMapping("/internal/ping")
        Map<String, String> ping() {
            return Map.of("unannotated.internal", "ok");
        }
    }
}
