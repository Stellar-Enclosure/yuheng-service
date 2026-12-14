package top.egon.cola.component.yuheng.openapi.webflux;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;
import top.egon.cola.component.yuheng.openapi.annotation.EgonApiCatalog;
import top.egon.cola.component.yuheng.openapi.annotation.EgonGatewayPolicy;
import top.egon.cola.component.yuheng.openapi.reporting.GatewayOpenApiDocumentGenerator;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class GatewayOpenApiWebFluxContractTest {

    private final ReactiveWebApplicationContextRunner runner =
            new ReactiveWebApplicationContextRunner()
                    .withUserConfiguration(TestApplication.class)
                    .withPropertyValues(
                            "egon.cola.component.yuheng.openapi.enabled=true",
                            "egon.cola.component.yuheng.openapi.biz-code=trade",
                            "egon.cola.component.yuheng.openapi.application-code=inventory-service",
                            "egon.cola.component.yuheng.openapi.artifact-version=1.0.0",
                            "egon.cola.component.yuheng.openapi.build-id=build-1",
                            "egon.cola.component.yuheng.openapi.published-groups[0]=inventory",
                            "springdoc.api-docs.version=OPENAPI_3_1"
                    );

    @Test
    void generatesReactiveOpenApi31DocumentInMemory() {
        runner.run(context -> {
            GatewayOpenApiDocumentGenerator generator =
                    context.getBean(GatewayOpenApiDocumentGenerator.class);
            Map<String, String> docs = generator.generate(List.of("inventory"));

            assertThat(docs).containsKey("inventory");
            assertThat(docs.get("inventory"))
                    .contains("\"openapi\":\"3.1.")
                    .contains("\"openapiGroup\":\"inventory\"")
                    .contains("inventory.reactive.list");
        });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    static class TestApplication {

        @Bean
        ReactiveInventoryController reactiveInventoryController() {
            return new ReactiveInventoryController();
        }
    }

    @RestController
    @Tag(name = "inventory")
    @EgonApiCatalog(
            businessDomainCode = "trade",
            entityDomainCode = "inventory",
            interfaceGroupCode = "inventory"
    )
    static class ReactiveInventoryController {

        @GetMapping("/inventory")
        @Operation(operationId = "inventory.reactive.list")
        @EgonGatewayPolicy(exposure = EgonGatewayPolicy.Exposure.EXTERNAL)
        Mono<Map<String, String>> list() {
            return Mono.just(Map.of("status", "ok"));
        }
    }
}
