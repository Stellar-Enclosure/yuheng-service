package top.egon.cola.component.yuheng.contract.reporting.openapi;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Acknowledgement receipt returned by Gateway Admin when accepting an OpenAPI
 * 3.1 push report.
 */
public record GatewayOpenApiPushReportResultDTO(
        String reportId,
        String applicationId,
        String definitionSetId,
        Status status,
        int groupCount,
        int operationCount,
        int createdCount,
        int updatedCount,
        Map<String, String> snapshotIds,
        Instant receivedAt
) {

    public GatewayOpenApiPushReportResultDTO {
        reportId = required(reportId, "reportId");
        applicationId = required(applicationId, "applicationId");
        definitionSetId = required(definitionSetId, "definitionSetId");
        status = Objects.requireNonNull(status, "status");
        snapshotIds = snapshotIds == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(snapshotIds));
        receivedAt = Objects.requireNonNull(receivedAt, "receivedAt");
    }

    private static String required(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        return value.trim();
    }

    public enum Status {
        ACCEPTED,
        ACCEPTED_WITH_WARNINGS
    }
}
