package top.egon.cola.component.yuheng.admin.openapi.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import top.egon.cola.component.common.id.snowflake.SnowflakeIdGenerator;
import top.egon.cola.component.yuheng.admin.application.domain.bo.GatewayApplicationBO;
import top.egon.cola.component.yuheng.admin.application.repository.GatewayApplicationRepository;
import top.egon.cola.component.yuheng.admin.openapi.converter.GatewayOpenApi31ContractAdapter;
import top.egon.cola.component.yuheng.admin.openapi.domain.bo.GatewayOpenApiSnapshotBO;
import top.egon.cola.component.yuheng.admin.openapi.domain.bo.GatewayOpenApiSyncBO;
import top.egon.cola.component.yuheng.admin.openapi.domain.dto.GatewayOpenApiAggregateDTO;
import top.egon.cola.component.yuheng.admin.openapi.domain.dto.GatewayOpenApiDocumentDTO;
import top.egon.cola.component.yuheng.admin.openapi.domain.dto.GatewayOpenApiPushSourceDTO;
import top.egon.cola.component.yuheng.admin.openapi.domain.enums.GatewayOpenApiSyncStateEnum;
import top.egon.cola.component.yuheng.admin.openapi.repository.GatewayOpenApiSnapshotRepository;
import top.egon.cola.component.yuheng.admin.openapi.repository.GatewayOpenApiSyncRepository;
import top.egon.cola.component.yuheng.admin.openapi.validation.GatewayOpenApiValidationChain;
import top.egon.cola.component.yuheng.admin.openapi.validation.GatewayOpenApiValidationResult;
import top.egon.cola.component.yuheng.admin.reporting.service.GatewayReportAuthentication;
import top.egon.cola.component.yuheng.admin.shared.domain.bo.IdempotencyBO;
import top.egon.cola.component.yuheng.admin.shared.domain.exception.GatewayAdminIdempotencyConflictException;
import top.egon.cola.component.yuheng.admin.shared.repository.IdempotencyRepository;
import top.egon.cola.component.yuheng.contract.reporting.GatewayInterfaceDefinitionReport;
import top.egon.cola.component.yuheng.contract.reporting.GatewayInterfaceDefinitionReportResult;
import top.egon.cola.component.yuheng.contract.reporting.openapi.GatewayOpenApiPushReportDTO;
import top.egon.cola.component.yuheng.contract.reporting.openapi.GatewayOpenApiPushReportResultDTO;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Transactional push-ingestion service accepting signed OpenAPI 3.1 group
 * documents pushed by Provider services at startup.
 */
@Slf4j
@Service("gatewayOpenApiReportService")
public class GatewayOpenApiReportService {

    private static final String IDEMPOTENCY_SCOPE =
            "YUHENG_OPENAPI_PUSH_REPORT";

    private static final TypeReference<Map<String, Object>> MAP_TYPE =
            new TypeReference<>() {
            };

    private final GatewayApplicationRepository applications;
    private final GatewayOpenApiValidationChain validation;
    private final GatewayOpenApi31ContractAdapter adapter;
    private final GatewayOpenApiSnapshotRepository snapshots;
    private final GatewayOpenApiSyncRepository syncStates;
    private final GatewayOpenApiAggregateCoordinator coordinator;
    private final IdempotencyRepository idempotency;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public GatewayOpenApiReportService(
            GatewayApplicationRepository applications,
            GatewayOpenApiValidationChain validation,
            GatewayOpenApi31ContractAdapter adapter,
            GatewayOpenApiSnapshotRepository snapshots,
            GatewayOpenApiSyncRepository syncStates,
            GatewayOpenApiAggregateCoordinator coordinator,
            IdempotencyRepository idempotency,
            @Qualifier("gatewayOpenApiObjectMapper") ObjectMapper objectMapper,
            @Qualifier("gatewayOpenApiClock") Clock clock) {
        this.applications = Objects.requireNonNull(applications, "applications");
        this.validation = Objects.requireNonNull(validation, "validation");
        this.adapter = Objects.requireNonNull(adapter, "adapter");
        this.snapshots = Objects.requireNonNull(snapshots, "snapshots");
        this.syncStates = Objects.requireNonNull(syncStates, "syncStates");
        this.coordinator = Objects.requireNonNull(coordinator, "coordinator");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Transactional
    public GatewayOpenApiPushReportResultDTO accept(
            GatewayReportAuthentication authentication,
            GatewayOpenApiPushReportDTO report,
            String headerReportId,
            String headerContractVersion) {
        Objects.requireNonNull(authentication, "authentication");
        Objects.requireNonNull(report, "report");
        validateEnvelope(authentication, report, headerReportId, headerContractVersion);

        String payloadSha = sha256(serialize(report));
        IdempotencyBO previous = idempotency.find(
                        IDEMPOTENCY_SCOPE,
                        authentication.applicationId(),
                        report.reportId()
                )
                .orElse(null);
        if (previous != null) {
            if (!previous.getPayloadSha256().equals(payloadSha)) {
                throw new GatewayAdminIdempotencyConflictException();
            }
            return objectMapper.convertValue(
                    previous.getResponse(),
                    GatewayOpenApiPushReportResultDTO.class
            );
        }

        Instant now = clock.instant();
        GatewayApplicationBO application = refreshDisplayNameIfDefault(
                authentication.applicationId(),
                report.applicationName(),
                now
        );

        List<String> groups = List.copyOf(report.groupDocuments().keySet());
        Map<String, GatewayOpenApiDocumentDTO> documents = new LinkedHashMap<>();
        Map<String, String> snapshotIds = new LinkedHashMap<>();

        for (String group : groups) {
            String rawJson = report.groupDocuments().get(group);
            byte[] rawBytes = rawJson.getBytes(StandardCharsets.UTF_8);
            JsonNode tree = parseJson(group, rawBytes);
            GatewayOpenApiPushSourceDTO source = GatewayOpenApiPushSourceDTO.of(
                    authentication.applicationId(),
                    report.bizCode(),
                    report.applicationCode(),
                    report.buildId(),
                    report.artifactVersion(),
                    group,
                    report.instanceId()
            );
            GatewayOpenApiDocumentDTO document = new GatewayOpenApiDocumentDTO(
                    source,
                    rawBytes,
                    sha256(rawBytes),
                    tree,
                    "application/json",
                    200,
                    report.reportedAt()
            );
            GatewayOpenApiValidationResult validationResult =
                    validation.validate(document);
            if (!validationResult.valid()) {
                throw new IllegalArgumentException(
                        "OpenAPI group '" + group + "' failed validation ["
                                + validationResult.code() + "]: "
                                + validationResult.message()
                );
            }
            GatewayOpenApiSnapshotBO snapshot = persistValidSnapshot(
                    document,
                    report,
                    group,
                    now
            );
            documents.put(group, document);
            snapshotIds.put(group, snapshot.getId());
        }

        GatewayOpenApiAggregateDTO aggregate = GatewayOpenApiAggregateDTO.of(
                authentication.applicationId(),
                report.buildId(),
                groups,
                documents,
                snapshotIds
        );
        GatewayInterfaceDefinitionReportResult ingested =
                coordinator.aggregateAndIngest(
                        aggregate,
                        new GatewayInterfaceDefinitionReport.Application(
                                application.getBizCode(),
                                application.getApplicationCode(),
                                application.getDisplayName(),
                                application.getEnv(),
                                application.getNamespace()
                        )
                );

        for (String group : groups) {
            recordValidSyncState(
                    authentication.applicationId(),
                    report,
                    group,
                    snapshotIds.get(group),
                    ingested.definitionSetId(),
                    now
            );
        }

        GatewayOpenApiPushReportResultDTO.Status status =
                ingested.status() == GatewayInterfaceDefinitionReportResult.Status.ACCEPTED
                        ? GatewayOpenApiPushReportResultDTO.Status.ACCEPTED
                        : GatewayOpenApiPushReportResultDTO.Status.ACCEPTED_WITH_WARNINGS;

        GatewayOpenApiPushReportResultDTO result =
                new GatewayOpenApiPushReportResultDTO(
                        report.reportId(),
                        authentication.applicationId(),
                        ingested.definitionSetId(),
                        status,
                        groups.size(),
                        ingested.counts().operations(),
                        ingested.counts().created(),
                        ingested.counts().updated(),
                        snapshotIds,
                        now
                );

        idempotency.save(new IdempotencyBO(
                IDEMPOTENCY_SCOPE,
                authentication.applicationId(),
                report.reportId(),
                payloadSha,
                ingested.definitionSetId(),
                objectMapper.convertValue(result, MAP_TYPE),
                now,
                null
        ));
        log.info(
                "Accepted OpenAPI 3.1 push report app={}/{} env={} namespace={} groups={} operations={} created={} updated={}",
                report.bizCode(),
                report.applicationCode(),
                report.env(),
                report.namespace(),
                result.groupCount(),
                result.operationCount(),
                result.createdCount(),
                result.updatedCount()
        );
        return result;
    }

    private void validateEnvelope(
            GatewayReportAuthentication authentication,
            GatewayOpenApiPushReportDTO report,
            String headerReportId,
            String headerContractVersion) {
        if (!GatewayOpenApiPushReportDTO.CONTRACT_VERSION.equals(headerContractVersion)
                || !GatewayOpenApiPushReportDTO.CONTRACT_VERSION.equals(report.contractVersion())) {
            throw new IllegalArgumentException(
                    "unsupported OpenAPI push contract version"
            );
        }
        if (!report.reportId().equals(headerReportId)) {
            throw new IllegalArgumentException(
                    "X-Yuheng-Report-Id does not match request body"
            );
        }
        if (!authentication.bizCode().equals(report.bizCode())
                || !authentication.applicationCode().equals(report.applicationCode())
                || !authentication.env().equals(report.env())
                || !authentication.namespace().equals(report.namespace())) {
            throw new IllegalArgumentException(
                    "credential scope does not match OpenAPI push report application"
            );
        }
    }

    private GatewayApplicationBO refreshDisplayNameIfDefault(
            String applicationId,
            String reportedName,
            Instant now) {
        GatewayApplicationBO application = applications
                .findByIdAndDeletedFalse(applicationId)
                .orElseThrow(() -> new IllegalStateException(
                        "Gateway application was not found: " + applicationId
                ));
        if (reportedName != null
                && !reportedName.isBlank()
                && application.getApplicationCode().equals(application.getDisplayName())
                && !reportedName.trim().equals(application.getDisplayName())) {
            application.update(
                    reportedName.trim(),
                    application.getDescription(),
                    "system:openapi-push",
                    now
            );
            return applications.save(application);
        }
        return application;
    }

    private JsonNode parseJson(String group, byte[] rawBytes) {
        try {
            JsonNode node = objectMapper.readTree(rawBytes);
            if (node == null || !node.isObject()) {
                throw new IllegalArgumentException(
                        "OpenAPI group '" + group + "' must be a JSON object"
                );
            }
            return node;
        } catch (Exception failure) {
            throw new IllegalArgumentException(
                    "OpenAPI group '" + group + "' is not valid JSON",
                    failure
            );
        }
    }

    private GatewayOpenApiSnapshotBO persistValidSnapshot(
            GatewayOpenApiDocumentDTO document,
            GatewayOpenApiPushReportDTO report,
            String group,
            Instant now) {
        JsonNode root = document.documentJson();
        String openapiVersion = root.path("openapi").asText("3.1.0");
        String canonicalSha = adapter.canonicalSha256(document);
        int opCount = GatewayOpenApi31ContractAdapter.operationCount(root);
        JsonNode schemas = root.path("components").path("schemas");
        int schemaCount = schemas.isObject() ? schemas.size() : 0;
        Map<String, Object> docMap = objectMapper.convertValue(root, MAP_TYPE);

        GatewayOpenApiSnapshotBO candidate = GatewayOpenApiSnapshotBO.builder()
                .id(SnowflakeIdGenerator.nextId())
                .applicationId(document.candidate().applicationId())
                .definitionSetId(null)
                .buildId(report.buildId())
                .artifactVersion(report.artifactVersion())
                .openapiGroup(group)
                .openapiVersion(openapiVersion)
                .documentSha256(document.documentSha256())
                .canonicalSha256(canonicalSha)
                .documentJson(docMap)
                .validationStatus("VALID")
                .validationMessages(new ArrayList<>())
                .operationCount(opCount)
                .schemaCount(schemaCount)
                .fetchedFromInstanceId(report.instanceId())
                .fetchedAt(report.reportedAt())
                .validatedAt(now)
                .createdAt(now)
                .build();

        GatewayOpenApiSnapshotBO existing = snapshots.findByContract(
                document.candidate().applicationId(),
                report.buildId(),
                group,
                canonicalSha
        ).orElse(null);
        if (existing != null) {
            if (!existing.getArtifactVersion().equals(candidate.getArtifactVersion())
                    || !existing.getOpenapiVersion().equals(candidate.getOpenapiVersion())
                    || !existing.getDocumentJson().equals(candidate.getDocumentJson())
                    || !"VALID".equals(existing.getValidationStatus())
                    || existing.getOperationCount() != candidate.getOperationCount()
                    || existing.getSchemaCount() != candidate.getSchemaCount()) {
                throw new IllegalStateException(
                        "YUHENG_OPENAPI_SNAPSHOT_CONFLICT: immutable contract "
                                + candidate.getApplicationId()
                                + "/"
                                + candidate.getBuildId()
                                + "/"
                                + candidate.getOpenapiGroup()
                );
            }
            return existing;
        }
        return snapshots.insertOrReuse(candidate);
    }

    private void recordValidSyncState(
            String applicationId,
            GatewayOpenApiPushReportDTO report,
            String group,
            String snapshotId,
            String definitionSetId,
            Instant now) {
        GatewayOpenApiSyncBO stored = syncStates.upsertDiscovered(
                new GatewayOpenApiSyncBO(
                        SnowflakeIdGenerator.nextId(),
                        applicationId,
                        report.buildId(),
                        report.artifactVersion(),
                        group,
                        report.applicationCode(),
                        "default",
                        report.artifactVersion(),
                        GatewayOpenApiSyncStateEnum.DISCOVERED,
                        null,
                        null,
                        report.instanceId(),
                        0,
                        null,
                        null,
                        now,
                        null,
                        null,
                        null,
                        0L,
                        now
                )
        );
        if (stored.getStatus() == GatewayOpenApiSyncStateEnum.VALID) {
            return;
        }
        long revision = stored.getRevision();
        if (!syncStates.claim(stored.getId(), revision, now)) {
            return;
        }
        revision++;
        if (!syncStates.transition(
                stored.getId(),
                revision,
                GatewayOpenApiSyncStateEnum.FETCHING,
                GatewayOpenApiSyncStateEnum.VALIDATING,
                now
        )) {
            return;
        }
        revision++;
        if (!syncStates.transition(
                stored.getId(),
                revision,
                GatewayOpenApiSyncStateEnum.VALIDATING,
                GatewayOpenApiSyncStateEnum.INGESTING,
                now
        )) {
            return;
        }
        revision++;
        syncStates.setValid(
                stored.getId(),
                revision,
                snapshotId,
                definitionSetId,
                now
        );
    }

    private byte[] serialize(Object value) {
        try {
            return objectMapper.writeValueAsBytes(value);
        } catch (Exception failure) {
            throw new IllegalArgumentException(
                    "OpenAPI push report cannot be serialized",
                    failure
            );
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(bytes)
            );
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
