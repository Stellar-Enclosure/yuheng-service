package top.egon.cola.component.yuheng.admin.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Typed validation limits for OpenAPI 3.1 push ingestion in Gateway Admin.
 */
@Validated
@ConfigurationProperties(prefix = "yuheng.admin.openapi")
public class GatewayAdminOpenApiProperties {

    private int maximumDocumentBytes = 5 * 1024 * 1024;

    private int maximumOperations = 5_000;

    private int maximumSchemaNodes = 50_000;

    private int maximumRefDepth = 64;

    public void validate() {
        requireRange(
                maximumDocumentBytes,
                1,
                5 * 1024 * 1024,
                "maximum-document-bytes"
        );
        requireRange(maximumOperations, 1, 5_000, "maximum-operations");
        requireRange(
                maximumSchemaNodes,
                1,
                50_000,
                "maximum-schema-nodes"
        );
        requireRange(maximumRefDepth, 1, 64, "maximum-ref-depth");
    }

    public int getMaximumDocumentBytes() {
        return maximumDocumentBytes;
    }

    public void setMaximumDocumentBytes(int maximumDocumentBytes) {
        this.maximumDocumentBytes = maximumDocumentBytes;
    }

    public int getMaximumOperations() {
        return maximumOperations;
    }

    public void setMaximumOperations(int maximumOperations) {
        this.maximumOperations = maximumOperations;
    }

    public int getMaximumSchemaNodes() {
        return maximumSchemaNodes;
    }

    public void setMaximumSchemaNodes(int maximumSchemaNodes) {
        this.maximumSchemaNodes = maximumSchemaNodes;
    }

    public int getMaximumRefDepth() {
        return maximumRefDepth;
    }

    public void setMaximumRefDepth(int maximumRefDepth) {
        this.maximumRefDepth = maximumRefDepth;
    }

    private static void requireRange(
            int value,
            int minimum,
            int maximum,
            String field) {
        if (value < minimum || value > maximum) {
            throw new IllegalArgumentException(
                    field + " must be between " + minimum + " and " + maximum
            );
        }
    }
}
