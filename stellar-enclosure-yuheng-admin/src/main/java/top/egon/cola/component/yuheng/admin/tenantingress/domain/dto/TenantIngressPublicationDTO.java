package top.egon.cola.component.yuheng.admin.tenantingress.domain.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonValue;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.type.LogicalType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

/** Consumer-side mirror of the one private TianShu publication wire. */
public final class TenantIngressPublicationDTO {
    private static final String ID = "[1-9][0-9]{0,18}";
    private static final String CODE = "[a-z][a-z0-9-]{1,30}[a-z0-9]";
    private static final String DIGEST = "[0-9a-f]{64}";
    private static final String UUID = "[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}";
    private TenantIngressPublicationDTO() { }

    public static ObjectMapper strictMapper(ObjectMapper mapper) {
        ObjectMapper strict = mapper.copy()
                .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                        DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS, DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
        strict.coercionConfigFor(LogicalType.Textual)
                .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail);
        return strict;
    }

    public enum ActionEnum {
        FINALIZE("FINALIZE"), OBSERVE("OBSERVE"), STOP_RENEWAL("STOP_RENEWAL"), RETIRE("RETIRE");
        private final String code;
        ActionEnum(String code) { this.code = code; }
        @JsonValue public String code() { return code; }
    }

    public enum OutcomeEnum {
        PASSED("PASSED"), FAILED("FAILED");
        private final String code;
        OutcomeEnum(String code) { this.code = code; }
        @JsonValue public String code() { return code; }
    }

    public enum ProbeKindEnum {
        APP_DNS("APP_DNS"), APP_TLS("APP_TLS"), AUTH_DNS("AUTH_DNS"), AUTH_TLS("AUTH_TLS"), CONFIG("CONFIG"),
        OIDC_DISCOVERY("OIDC_DISCOVERY"), OIDC_JWKS("OIDC_JWKS"), DISABLED_APP("DISABLED_APP"),
        DISABLED_HOST("DISABLED_HOST"), DISABLED_AUTH("DISABLED_AUTH");
        private final String code;
        ProbeKindEnum(String code) { this.code = code; }
        @JsonValue public String code() { return code; }
    }

    public record ResolveResult(@NotNull @JsonFormat(shape = JsonFormat.Shape.STRING) Instant issuedAt,
            @NotBlank @Pattern(regexp = "test") String environment, @Size(max = 64) String changeId,
            @Pattern(regexp = ID) String revision, @Positive Integer attempt,
            @Pattern(regexp = "PUBLISHING|SUCCESS|FAILED") String state,
            @Pattern(regexp = DIGEST) String requestDigest,
            @NotNull @Size(max = 100) List<@NotNull @Valid CurrentTargetResult> targets) {
        public ResolveResult { targets = List.copyOf(targets); }

        @JsonIgnore @AssertTrue
        public boolean isHeadShapeValid() {
            if (changeId == null) {
                return revision == null && attempt == null && state == null && requestDigest == null && targets.isEmpty();
            }
            return !changeId.isBlank() && revision != null && attempt != null && state != null && requestDigest != null;
        }
    }

    public record CurrentTargetResult(@NotNull @Pattern(regexp = CODE) String code,
            @NotBlank @Size(max = 64) String host, @NotBlank @Size(max = 69) String authHost, boolean enabled,
            @NotNull @Pattern(regexp = ID) String fence,
            @NotNull @Size(max = 4) List<@NotBlank @Pattern(regexp = "portal|tianquan-jianshen|yuheng|tianshu") String> applications,
            @Valid SnapshotResult snapshot, @NotNull @Size(max = 1000) List<@NotNull @Valid PriorRevisionResult> prior) {
        public CurrentTargetResult {
            applications = List.copyOf(applications);
            prior = List.copyOf(prior);
        }
    }

    public record SnapshotResult(@NotNull @Pattern(regexp = ID) String revision,
            @NotNull @Pattern(regexp = DIGEST) String digest, @NotNull @Pattern(regexp = "PREPARED|SERVING") String state,
            @NotNull JsonNode material) {
        public SnapshotResult { material = material.deepCopy(); }
        @Override public JsonNode material() { return material.deepCopy(); }

        @JsonIgnore @AssertTrue
        public boolean isMaterialObject() { return material.isObject(); }
    }

    public record PriorRevisionResult(@NotNull @Pattern(regexp = ID) String revision,
            @NotNull @Pattern(regexp = ID) String fence, @NotNull @Pattern(regexp = DIGEST) String digest,
            @NotNull @Pattern(regexp = "PREPARED|SERVING|REVOKED") String state,
            @JsonFormat(shape = JsonFormat.Shape.STRING) Instant drainObservedAt,
            @JsonFormat(shape = JsonFormat.Shape.STRING) Instant drainNotBefore) { }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record ReportCommand(String reportId, String changeId, String revision, Integer attempt,
            @JsonFormat(shape = JsonFormat.Shape.STRING) Instant observedAt, ActionEnum action,
            List<TargetReportDTO> targets, HistoryDTO history) {
        public ReportCommand { targets = List.copyOf(targets); }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record TargetReportDTO(String code, String host, String fence, String digest, OutcomeEnum outcome,
            String reasonCode, List<RouteEvidenceDTO> routes, List<ServiceEvidenceDTO> services, List<ProbeEvidenceDTO> probes) {
        public TargetReportDTO {
            routes = List.copyOf(routes);
            services = List.copyOf(services);
            probes = List.copyOf(probes);
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record RouteEvidenceDTO(String name, Boolean present, String uid, String revision, String fence,
            String digest, String resourceVersion, Long generation, Long observedGeneration) { }

    public record ServiceEvidenceDTO(String service, String serviceUid, String resourceVersion, String endpointSetDigest,
            List<String> readyInstanceIds, List<InstanceAckDTO> acks) {
        public ServiceEvidenceDTO {
            readyInstanceIds = List.copyOf(readyInstanceIds);
            acks = List.copyOf(acks);
        }
    }

    public record InstanceAckDTO(String nonce, String instanceId, String receiver, String host, String revision,
            String digest, String fence, Long remainingMillis, @JsonFormat(shape = JsonFormat.Shape.STRING) Instant observedAt) { }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record ProbeEvidenceDTO(ProbeKindEnum kind, String host, String app, String revision, String digest,
            String nonce, @JsonFormat(shape = JsonFormat.Shape.STRING) Instant observedAt, OutcomeEnum outcome,
            Integer statusCode, String proofDigest) { }

    public record HistoryDTO(String code, String host, String revision, String fence, String digest) { }

    public record ReportResult(@NotNull @Pattern(regexp = UUID) String reportId,
            @NotNull @Pattern(regexp = "SUCCESS|FAILED|REVOKED|DRAINING|RETIRED") String state,
            @JsonFormat(shape = JsonFormat.Shape.STRING) Instant drainNotBefore) { }
}
