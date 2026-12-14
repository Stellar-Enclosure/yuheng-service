package top.egon.cola.component.yuheng.admin.openapi.domain.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import jakarta.validation.groups.Default;
import top.egon.cola.component.yuheng.contract.reporting.openapi.GatewayOpenApiPushReportDTO;

import java.util.Objects;

/**
 * Validated Provider identity metadata attached to one pushed OpenAPI 3.1 group
 * document.
 */
public record GatewayOpenApiPushSourceDTO(
        @NotBlank(groups = {Default.class, GatewayOpenApiIngestionGroup.class})
        @Size(max = 64, groups = {Default.class, GatewayOpenApiIngestionGroup.class})
        String applicationId,
        @NotBlank(groups = {Default.class, GatewayOpenApiIngestionGroup.class})
        @Size(max = 128, groups = {Default.class, GatewayOpenApiIngestionGroup.class})
        String bizCode,
        @NotBlank(groups = {Default.class, GatewayOpenApiIngestionGroup.class})
        @Size(max = 128, groups = {Default.class, GatewayOpenApiIngestionGroup.class})
        String applicationCode,
        @NotBlank(groups = {Default.class, GatewayOpenApiIngestionGroup.class})
        @Size(max = 256, groups = {Default.class, GatewayOpenApiIngestionGroup.class})
        String buildId,
        @NotBlank(groups = {Default.class, GatewayOpenApiIngestionGroup.class})
        @Size(max = 128, groups = {Default.class, GatewayOpenApiIngestionGroup.class})
        String artifactVersion,
        @NotBlank(groups = {Default.class, GatewayOpenApiIngestionGroup.class})
        @Pattern(
                regexp = GatewayOpenApiPushReportDTO.GROUP_PATTERN,
                groups = {Default.class, GatewayOpenApiIngestionGroup.class}
        )
        @Size(max = 64, groups = {Default.class, GatewayOpenApiIngestionGroup.class})
        String openapiGroup,
        @NotBlank(groups = {Default.class, GatewayOpenApiIngestionGroup.class})
        @Size(max = 256, groups = {Default.class, GatewayOpenApiIngestionGroup.class})
        String providerServiceName,
        @NotBlank(groups = {Default.class, GatewayOpenApiIngestionGroup.class})
        @Size(max = 128, groups = {Default.class, GatewayOpenApiIngestionGroup.class})
        String providerGroup,
        @NotBlank(groups = {Default.class, GatewayOpenApiIngestionGroup.class})
        @Size(max = 128, groups = {Default.class, GatewayOpenApiIngestionGroup.class})
        String providerVersion,
        @NotBlank(groups = {Default.class, GatewayOpenApiIngestionGroup.class})
        @Size(max = 256, groups = {Default.class, GatewayOpenApiIngestionGroup.class})
        String instanceId
) {

    public GatewayOpenApiPushSourceDTO {
        applicationId = required(applicationId, "applicationId", 64);
        bizCode = required(bizCode, "bizCode", 128);
        applicationCode = required(applicationCode, "applicationCode", 128);
        buildId = required(buildId, "buildId", 256);
        artifactVersion = required(artifactVersion, "artifactVersion", 128);
        openapiGroup = required(openapiGroup, "openapiGroup", 64);
        if (!openapiGroup.matches(GatewayOpenApiPushReportDTO.GROUP_PATTERN)) {
            throw new IllegalArgumentException(
                    "openapiGroup has an invalid code: " + openapiGroup
            );
        }
        providerServiceName = required(
                providerServiceName,
                "providerServiceName",
                256
        );
        providerGroup = required(providerGroup, "providerGroup", 128);
        providerVersion = required(providerVersion, "providerVersion", 128);
        instanceId = required(instanceId, "instanceId", 256);
    }

    public static GatewayOpenApiPushSourceDTO of(
            String applicationId,
            String bizCode,
            String applicationCode,
            String buildId,
            String artifactVersion,
            String openapiGroup,
            String instanceId) {
        return new GatewayOpenApiPushSourceDTO(
                applicationId,
                bizCode,
                applicationCode,
                buildId,
                artifactVersion,
                openapiGroup,
                applicationCode,
                "default",
                artifactVersion,
                instanceId
        );
    }

    private static String required(String value, String field, int max) {
        String normalized = Objects.requireNonNull(value, field).trim();
        if (normalized.isEmpty() || normalized.length() > max) {
            throw new IllegalArgumentException(
                    field + " is blank or exceeds " + max + " characters"
            );
        }
        return normalized;
    }
}
