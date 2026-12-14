package top.egon.cola.component.yuheng.test.http;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import top.egon.cola.component.yuheng.openapi.annotation.EgonApiCatalog;
import top.egon.cola.component.yuheng.openapi.annotation.EgonGatewayPolicy;
import top.egon.cola.component.yuheng.openapi.config.GatewayOpenApiProperties;
import top.egon.cola.component.yuheng.openapi.reporting.GatewayOpenApiDocumentGenerator;

import java.io.InputStream;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(
        classes = GatewayHttpTestProviderApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
@Import(HttpProviderContractTest.ProviderTestConfiguration.class)
class HttpProviderContractTest {

    @Autowired
    private ApplicationContext context;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private GatewayOpenApiDocumentGenerator documentGenerator;

    @Test
    void startsNativeProviderAndKeepsTheOpenApiVersion() {
        var properties = context.getBean(GatewayOpenApiProperties.class);
        assertEquals("1.0.0-live", properties.getArtifactVersion());
        assertEquals(List.of("inventory", "orders"), properties.getPublishedGroups());
        assertTrue(context.getEnvironment().getRequiredProperty("local.server.port", Integer.class) > 0);
        assertFalse(context.getEnvironment().containsProperty("egon.cola.component.tianshu.registry.http.enabled"));
    }

    @Test
    void everyControllerDeclaresItsPublishedApiCatalog() {
        assertEquals("orders", OrderController.class.getAnnotation(
                EgonApiCatalog.class).interfaceGroupCode());
        assertEquals("inventory", InventoryController.class.getAnnotation(
                EgonApiCatalog.class).interfaceGroupCode());
        assertEquals("orders", BehaviorController.class.getAnnotation(
                EgonApiCatalog.class).interfaceGroupCode());
        assertEquals("orders", ProviderIdentityController.class
                .getAnnotation(EgonApiCatalog.class).interfaceGroupCode());
    }

    @Test
    void internalInventoryIsNotExternallyAccessible() throws Exception {
        EgonGatewayPolicy operation = InventoryController.class
                .getMethod("inventory", String.class)
                .getAnnotation(EgonGatewayPolicy.class);

        assertEquals(EgonGatewayPolicy.Exposure.INTERNAL,
                operation.exposure());
    }

    @Test
    void bodyEndpointEchoesBinaryPayload() {
        byte[] body = {0, 1, 2, 127};

        assertArrayEquals(body, new BehaviorController().echo(body));
    }

    @Test
    void sharedProviderEndpointIdentifiesMvcRuntime() {
        var response = new ProviderIdentityController("mvc-provider")
                .identity("request-1");

        assertEquals("request-1", response.requestId());
        assertEquals("mvc-provider", response.providerId());
        assertEquals("mvc", response.framework());
    }

    @Test
    void groupedOpenApiDocumentsAreGeneratedInMemoryScopedAndDisjoint() throws Exception {
        Map<String, String> generated = documentGenerator.generate(
                List.of("orders", "inventory")
        );
        JsonNode orders = objectMapper.readTree(generated.get("orders"));
        JsonNode inventory = objectMapper.readTree(generated.get("inventory"));

        assertGolden(orders, "orders");
        assertGolden(inventory, "inventory");

        assertEquals("3.1.0", orders.path("openapi").asText());
        assertEquals("orders", orders.path("x-egon-service")
                .path("openapiGroup").asText());
        assertEquals("inventory", inventory.path("x-egon-service")
                .path("openapiGroup").asText());
        assertTrue(orders.path("paths").has("/api/orders/{id}"));
        assertTrue(orders.path("paths").has("/api/slow/{millis}"));
        assertTrue(inventory.path("paths")
                .has("/api/internal/inventory/{sku}"));
        assertFalse(orders.path("paths")
                .has("/api/internal/inventory/{sku}"));
        assertTrue(operationIds(orders).stream()
                .noneMatch(operationIds(inventory)::contains));
    }

    private void assertGolden(JsonNode document, String group)
            throws Exception {
        JsonNode golden;
        try (InputStream stream = getClass().getResourceAsStream(
                "/openapi/" + group + "-golden.json")) {
            assertNotNull(stream);
            golden = objectMapper.readTree(stream);
        }
        assertEquals(golden.path("group").asText(),
                document.path("x-egon-service").path("openapiGroup")
                        .asText());
        assertEquals(golden.path("openapi").asText(),
                document.path("openapi").asText());
        assertEquals(golden.path("x-egon-service"),
                document.path("x-egon-service"));
        assertEquals(values(golden.path("paths")), pathNames(document));
        assertEquals(values(golden.path("operationIds")),
                operationIds(document));
    }

    private Set<String> values(JsonNode nodes) {
        Set<String> values = new HashSet<>();
        nodes.elements().forEachRemaining(node -> values.add(node.asText()));
        return values;
    }

    private Set<String> pathNames(JsonNode document) {
        Set<String> paths = new HashSet<>();
        document.path("paths").fieldNames().forEachRemaining(paths::add);
        return paths;
    }

    private Set<String> operationIds(JsonNode document) {
        Set<String> result = new HashSet<>();
        Iterator<JsonNode> paths = document.path("paths").elements();
        while (paths.hasNext()) {
            Iterator<JsonNode> methods = paths.next().elements();
            while (methods.hasNext()) {
                JsonNode operation = methods.next();
                if (operation.has("operationId")) {
                    result.add(operation.path("operationId").asText());
                }
            }
        }
        return result;
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ProviderTestConfiguration {

        @Bean("jacksonObjectMapper")
        ObjectMapper jacksonObjectMapper() {
            return new ObjectMapper().findAndRegisterModules();
        }
    }
}
