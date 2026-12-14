package top.egon.cola.component.yuheng.contract.reporting.openapi;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Signed startup push payload carrying in-process generated OpenAPI 3.1 group
 * documents from a Provider service to Gateway Admin.
 */
public record GatewayOpenApiPushReportDTO(
        @NotBlank String contractVersion,
        @NotBlank @Size(max = 128) String reportId,
        @NotNull Instant reportedAt,
        @NotBlank @Size(max = 128) String bizCode,
        @NotBlank @Size(max = 128) String applicationCode,
        @NotBlank @Size(max = 256) String applicationName,
        @NotBlank @Size(max = 64) String env,
        @NotBlank @Size(max = 128) String namespace,
        @NotBlank @Size(max = MAX_ARTIFACT_VERSION_LENGTH) String artifactVersion,
        @NotBlank @Size(max = MAX_BUILD_ID_LENGTH) String buildId,
        @NotBlank @Size(max = 256) String instanceId,
        @NotEmpty @Size(max = MAX_GROUPS) Map<String, String> groupDocuments
) {

    public static final String CONTRACT_VERSION = "v1";

    public static final String REPORT_PATH =
            "/api/v1/yuheng/openapi/interface-definitions/openapi-reports";

    public static final String GROUP_PATTERN = "[a-z][a-z0-9-]{0,63}";

    public static final int MAX_GROUPS = 16;

    public static final int MAX_GROUP_CSV_BYTES = 512;

    public static final int MAX_ARTIFACT_VERSION_LENGTH = 128;

    public static final int MAX_BUILD_ID_LENGTH = 256;

    public GatewayOpenApiPushReportDTO {
        contractVersion = bounded(contractVersion, "contractVersion", 16);
        if (!CONTRACT_VERSION.equals(contractVersion)) {
            throw new IllegalArgumentException(
                    "unsupported OpenAPI push contractVersion: " + contractVersion
            );
        }
        reportId = bounded(reportId, "reportId", 128);
        reportedAt = Objects.requireNonNull(reportedAt, "reportedAt");
        bizCode = bounded(bizCode, "bizCode", 128);
        applicationCode = bounded(applicationCode, "applicationCode", 128);
        applicationName = bounded(applicationName, "applicationName", 256);
        env = bounded(env, "env", 64);
        namespace = bounded(namespace, "namespace", 128);
        artifactVersion = bounded(
                artifactVersion,
                "artifactVersion",
                MAX_ARTIFACT_VERSION_LENGTH
        );
        buildId = bounded(buildId, "buildId", MAX_BUILD_ID_LENGTH);
        instanceId = bounded(instanceId, "instanceId", 256);
        if (groupDocuments == null || groupDocuments.isEmpty()
                || groupDocuments.size() > MAX_GROUPS) {
            throw new IllegalArgumentException(
                    "groupDocuments must contain between 1 and "
                            + MAX_GROUPS + " groups"
            );
        }
        TreeMap<String, String> normalized = new TreeMap<>();
        groupDocuments.forEach((group, json) -> {
            String groupCode = required(group, "group");
            if (!groupCode.matches(GROUP_PATTERN)) {
                throw new IllegalArgumentException(
                        "invalid OpenAPI group code: " + groupCode
                );
            }
            String content = required(json, "groupDocument");
            if (normalized.putIfAbsent(groupCode, content) != null) {
                throw new IllegalArgumentException(
                        "duplicate OpenAPI group: " + groupCode
                );
            }
        });
        int csvBytes = String.join(",", normalized.keySet())
                .getBytes(StandardCharsets.UTF_8)
                .length;
        if (csvBytes > MAX_GROUP_CSV_BYTES) {
            throw new IllegalArgumentException(
                    "groups CSV exceeds " + MAX_GROUP_CSV_BYTES + " bytes"
            );
        }
        groupDocuments = Collections.unmodifiableMap(normalized);
    }

    public static List<String> normalizeGroups(List<String> values) {
        if (values == null || values.isEmpty() || values.size() > MAX_GROUPS) {
            throw new IllegalArgumentException(
                    "groups must contain between 1 and " + MAX_GROUPS + " values"
            );
        }
        List<String> normalized = values.stream()
                .map(value -> required(value, "group"))
                .peek(value -> {
                    if (!value.matches(GROUP_PATTERN)) {
                        throw new IllegalArgumentException(
                                "invalid OpenAPI group code: " + value
                        );
                    }
                })
                .sorted(Comparator.naturalOrder())
                .toList();
        if (normalized.stream().distinct().count() != normalized.size()) {
            throw new IllegalArgumentException("groups must be unique");
        }
        int csvBytes = String.join(",", normalized)
                .getBytes(StandardCharsets.UTF_8)
                .length;
        if (csvBytes > MAX_GROUP_CSV_BYTES) {
            throw new IllegalArgumentException(
                    "groups CSV exceeds " + MAX_GROUP_CSV_BYTES + " bytes"
            );
        }
        return List.copyOf(normalized);
    }

    private static String bounded(String value, String field, int maxLength) {
        String normalized = required(value, field);
        if (normalized.length() > maxLength) {
            throw new IllegalArgumentException(
                    field + " exceeds " + maxLength + " characters"
            );
        }
        return normalized;
    }

    private static String required(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        return value.trim();
    }
}
