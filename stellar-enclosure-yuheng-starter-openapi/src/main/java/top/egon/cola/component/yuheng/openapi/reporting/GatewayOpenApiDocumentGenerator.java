package top.egon.cola.component.yuheng.openapi.reporting;

import java.util.List;
import java.util.Map;

/**
 * Generates OpenAPI 3.1 JSON documents in memory for the configured groups.
 */
@FunctionalInterface
public interface GatewayOpenApiDocumentGenerator {

    Map<String, String> generate(List<String> groups);
}
