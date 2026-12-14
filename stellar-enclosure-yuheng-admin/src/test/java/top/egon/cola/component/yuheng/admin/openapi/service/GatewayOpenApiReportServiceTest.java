package top.egon.cola.component.yuheng.admin.openapi.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import top.egon.cola.component.yuheng.admin.application.domain.bo.GatewayApplicationBO;
import top.egon.cola.component.yuheng.admin.application.repository.GatewayApplicationRepository;
import top.egon.cola.component.yuheng.admin.openapi.converter.GatewayOpenApi31ContractAdapter;
import top.egon.cola.component.yuheng.admin.openapi.domain.bo.GatewayOpenApiSnapshotBO;
import top.egon.cola.component.yuheng.admin.openapi.domain.bo.GatewayOpenApiSyncBO;
import top.egon.cola.component.yuheng.admin.openapi.domain.enums.GatewayOpenApiSyncStateEnum;
import top.egon.cola.component.yuheng.admin.openapi.repository.GatewayOpenApiSnapshotRepository;
import top.egon.cola.component.yuheng.admin.openapi.repository.GatewayOpenApiSyncRepository;
import top.egon.cola.component.yuheng.admin.openapi.validation.GatewayOpenApiValidationChain;
import top.egon.cola.component.yuheng.admin.openapi.validation.GatewayOpenApiValidationResult;
import top.egon.cola.component.yuheng.admin.reporting.service.GatewayReportAuthentication;
import top.egon.cola.component.yuheng.admin.shared.domain.bo.IdempotencyBO;
import top.egon.cola.component.yuheng.admin.shared.domain.exception.GatewayAdminIdempotencyConflictException;
import top.egon.cola.component.yuheng.admin.shared.repository.IdempotencyRepository;
import top.egon.cola.component.yuheng.contract.reporting.GatewayInterfaceDefinitionReportResult;
import top.egon.cola.component.yuheng.contract.reporting.openapi.GatewayOpenApiPushReportDTO;
import top.egon.cola.component.yuheng.contract.reporting.openapi.GatewayOpenApiPushReportResultDTO;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GatewayOpenApiReportServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-14T12:00:00Z");

    private GatewayApplicationRepository applications;
    private GatewayOpenApiValidationChain validation;
    private GatewayOpenApi31ContractAdapter adapter;
    private GatewayOpenApiSnapshotRepository snapshots;
    private GatewayOpenApiSyncRepository syncStates;
    private GatewayOpenApiAggregateCoordinator coordinator;
    private IdempotencyRepository idempotency;
    private ObjectMapper objectMapper;
    private GatewayOpenApiReportService service;
    private final Map<String, IdempotencyBO> storedIdempotency = new HashMap<>();

    @BeforeEach
    void setUp() {
        applications = mock(GatewayApplicationRepository.class);
        validation = mock(GatewayOpenApiValidationChain.class);
        adapter = mock(GatewayOpenApi31ContractAdapter.class);
        snapshots = mock(GatewayOpenApiSnapshotRepository.class);
        syncStates = mock(GatewayOpenApiSyncRepository.class);
        coordinator = mock(GatewayOpenApiAggregateCoordinator.class);
        idempotency = mock(IdempotencyRepository.class);
        objectMapper = new ObjectMapper().findAndRegisterModules();

        when(idempotency.find(any(), any(), any())).thenAnswer(invocation -> {
            String key = invocation.getArgument(0) + ":"
                    + invocation.getArgument(1) + ":"
                    + invocation.getArgument(2);
            return Optional.ofNullable(storedIdempotency.get(key));
        });
        doAnswer(invocation -> {
            IdempotencyBO bo = invocation.getArgument(0);
            storedIdempotency.put(
                    bo.getScopeType() + ":" + bo.getScopeId() + ":" + bo.getKey(),
                    bo
            );
            return null;
        }).when(idempotency).save(any());

        service = new GatewayOpenApiReportService(
                applications,
                validation,
                adapter,
                snapshots,
                syncStates,
                coordinator,
                idempotency,
                objectMapper,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void acceptsValidPushReportPersistsSnapshotsUpdatesSyncStateAndReplaysIdempotently() {
        GatewayApplicationBO app = new GatewayApplicationBO(
                "1001",
                "xingyuan",
                "tianshu-admin",
                "tianshu-admin",
                "test",
                "ziwei-test",
                "Auto-registered via OpenAPI startup push",
                "system:openapi-bootstrap",
                NOW
        );
        when(applications.findByIdAndDeletedFalse("1001")).thenReturn(Optional.of(app));
        when(applications.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(validation.validate(any())).thenReturn(GatewayOpenApiValidationResult.passed());
        when(adapter.canonicalSha256(any())).thenReturn("a".repeat(64));
        when(snapshots.insertOrReuse(any())).thenAnswer(invocation -> {
            GatewayOpenApiSnapshotBO bo = invocation.getArgument(0);
            bo.setId("2001");
            return bo;
        });
        when(coordinator.aggregateAndIngest(
                any(),
                any(top.egon.cola.component.yuheng.contract.reporting.GatewayInterfaceDefinitionReport.Application.class)
        )).thenReturn(
                new GatewayInterfaceDefinitionReportResult(
                        "report-1",
                        "b".repeat(64),
                        GatewayInterfaceDefinitionReportResult.Status.ACCEPTED,
                        "1001",
                        new GatewayInterfaceDefinitionReportResult.Counts(1, 1, 1, 3, 3, 0, 0),
                        List.of(),
                        List.of(),
                        NOW
                )
        );
        when(syncStates.upsertDiscovered(any())).thenAnswer(invocation -> {
            GatewayOpenApiSyncBO bo = invocation.getArgument(0);
            bo.setId("3001");
            return bo;
        });
        when(syncStates.claim(eq("3001"), anyLong(), any())).thenReturn(true);
        when(syncStates.transition(eq("3001"), anyLong(), any(), any(), any())).thenReturn(true);
        when(syncStates.setValid(eq("3001"), anyLong(), eq("2001"), eq("b".repeat(64)), any()))
                .thenReturn(true);

        GatewayReportAuthentication auth = new GatewayReportAuthentication(
                "1001",
                "xingyuan",
                "tianshu-admin",
                "test",
                "ziwei-test",
                "bootstrap-ak"
        );
        String openApiJson = """
                {
                  "openapi":"3.1.0",
                  "info":{"title":"Tianshu","version":"0.0.1"},
                  "paths":{"/api/v1/tianshu/ping":{"get":{"operationId":"tianshu.ping","responses":{"200":{"description":"ok"}}}}},
                  "x-egon-service":{"version":1,"bizCode":"xingyuan","applicationCode":"tianshu-admin","artifactVersion":"0.0.1","buildId":"b1","openapiGroup":"tianshu"}
                }
                """;
        GatewayOpenApiPushReportDTO report = new GatewayOpenApiPushReportDTO(
                GatewayOpenApiPushReportDTO.CONTRACT_VERSION,
                "report-1",
                NOW,
                "xingyuan",
                "tianshu-admin",
                "Tianshu Admin",
                "test",
                "ziwei-test",
                "0.0.1",
                "b1",
                "pod-1",
                Map.of("tianshu", openApiJson)
        );

        GatewayOpenApiPushReportResultDTO first = service.accept(
                auth,
                report,
                "report-1",
                GatewayOpenApiPushReportDTO.CONTRACT_VERSION
        );

        assertThat(first.status()).isEqualTo(GatewayOpenApiPushReportResultDTO.Status.ACCEPTED);
        assertThat(first.groupCount()).isEqualTo(1);
        assertThat(first.operationCount()).isEqualTo(3);
        assertThat(first.createdCount()).isEqualTo(3);
        assertThat(first.snapshotIds()).containsEntry("tianshu", "2001");
        assertThat(app.getDisplayName()).isEqualTo("Tianshu Admin");
        verify(syncStates).setValid("3001", 3L, "2001", "b".repeat(64), NOW);

        GatewayOpenApiPushReportResultDTO replay = service.accept(
                auth,
                report,
                "report-1",
                GatewayOpenApiPushReportDTO.CONTRACT_VERSION
        );
        assertThat(replay).isEqualTo(first);

        GatewayOpenApiPushReportDTO mutatedSameReportId = new GatewayOpenApiPushReportDTO(
                GatewayOpenApiPushReportDTO.CONTRACT_VERSION,
                "report-1",
                NOW,
                "xingyuan",
                "tianshu-admin",
                "Tianshu Admin",
                "test",
                "ziwei-test",
                "0.0.2",
                "b2",
                "pod-1",
                Map.of("tianshu", openApiJson)
        );
        assertThatThrownBy(() -> service.accept(
                auth,
                mutatedSameReportId,
                "report-1",
                GatewayOpenApiPushReportDTO.CONTRACT_VERSION
        )).isInstanceOf(GatewayAdminIdempotencyConflictException.class);
    }

    @Test
    void rejectsInvalidOpenApiDocumentBeforeCatalogIngestion() {
        GatewayApplicationBO app = new GatewayApplicationBO(
                "1001",
                "xingyuan",
                "tianshu-admin",
                "Tianshu Admin",
                "test",
                "ziwei-test",
                "desc",
                "actor",
                NOW
        );
        when(applications.findByIdAndDeletedFalse("1001")).thenReturn(Optional.of(app));
        when(validation.validate(any())).thenReturn(
                GatewayOpenApiValidationResult.invalid(
                        "OPENAPI_VERSION_UNSUPPORTED",
                        "OpenAPI 3.1.x is required"
                )
        );

        GatewayReportAuthentication auth = new GatewayReportAuthentication(
                "1001",
                "xingyuan",
                "tianshu-admin",
                "test",
                "ziwei-test",
                "bootstrap-ak"
        );
        GatewayOpenApiPushReportDTO report = new GatewayOpenApiPushReportDTO(
                GatewayOpenApiPushReportDTO.CONTRACT_VERSION,
                "report-bad",
                NOW,
                "xingyuan",
                "tianshu-admin",
                "Tianshu Admin",
                "test",
                "ziwei-test",
                "0.0.1",
                "b1",
                "pod-1",
                Map.of("tianshu", "{\"openapi\":\"3.0.1\"}")
        );

        assertThatThrownBy(() -> service.accept(
                auth,
                report,
                "report-bad",
                GatewayOpenApiPushReportDTO.CONTRACT_VERSION
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("OPENAPI_VERSION_UNSUPPORTED");
    }

    @Test
    void reusesExistingSnapshotByContractWithoutIssuingDuplicateInsertInTransaction() {
        GatewayApplicationBO app = new GatewayApplicationBO(
                "1001",
                "xingyuan",
                "model-access-service",
                "玉衡模型接入服务",
                "test",
                "ziwei-test",
                "desc",
                "actor",
                NOW
        );
        when(applications.findByIdAndDeletedFalse("1001")).thenReturn(Optional.of(app));
        when(validation.validate(any())).thenReturn(GatewayOpenApiValidationResult.passed());
        when(adapter.canonicalSha256(any())).thenReturn("a".repeat(64));

        String openApiJson = """
                {
                  "openapi":"3.1.0",
                  "info":{"title":"Model","version":"0.0.1"},
                  "paths":{"/v1/models":{"get":{"operationId":"llm.models","responses":{"200":{"description":"ok"}}}}},
                  "x-egon-service":{"version":1,"bizCode":"xingyuan","applicationCode":"model-access-service","artifactVersion":"0.0.1","buildId":"b1","openapiGroup":"yuheng-llm"}
                }
                """;
        @SuppressWarnings("unchecked")
        Map<String, Object> docMap = assertDoesNotThrow(() -> objectMapper.readValue(openApiJson, Map.class));
        GatewayOpenApiSnapshotBO existing = GatewayOpenApiSnapshotBO.builder()
                .id("2999")
                .applicationId("1001")
                .definitionSetId("123456")
                .buildId("b1")
                .artifactVersion("0.0.1")
                .openapiGroup("yuheng-llm")
                .openapiVersion("3.1.0")
                .documentSha256("c".repeat(64))
                .canonicalSha256("a".repeat(64))
                .documentJson(docMap)
                .validationStatus("VALID")
                .validationMessages(List.of())
                .operationCount(1)
                .schemaCount(0)
                .fetchedFromInstanceId("pod-0")
                .fetchedAt(NOW)
                .validatedAt(NOW)
                .createdAt(NOW)
                .build();
        when(snapshots.findByContract("1001", "b1", "yuheng-llm", "a".repeat(64)))
                .thenReturn(Optional.of(existing));
        when(coordinator.aggregateAndIngest(
                any(),
                any(top.egon.cola.component.yuheng.contract.reporting.GatewayInterfaceDefinitionReport.Application.class)
        )).thenReturn(
                new GatewayInterfaceDefinitionReportResult(
                        "report-2",
                        "b".repeat(64),
                        GatewayInterfaceDefinitionReportResult.Status.ACCEPTED_WITH_WARNINGS,
                        "1001",
                        new GatewayInterfaceDefinitionReportResult.Counts(1, 1, 1, 1, 0, 0, 0),
                        List.of(),
                        List.of(),
                        NOW
                )
        );
        GatewayOpenApiSyncBO validSync = new GatewayOpenApiSyncBO(
                "3999",
                "1001",
                "b1",
                "0.0.1",
                "yuheng-llm",
                "model-access-service",
                "default",
                "0.0.1",
                GatewayOpenApiSyncStateEnum.VALID,
                "2999",
                "123456",
                "pod-1",
                1,
                null,
                null,
                NOW,
                NOW,
                NOW,
                null,
                4L,
                NOW
        );
        when(syncStates.upsertDiscovered(any())).thenReturn(validSync);

        GatewayReportAuthentication auth = new GatewayReportAuthentication(
                "1001",
                "xingyuan",
                "model-access-service",
                "test",
                "ziwei-test",
                "bootstrap-ak"
        );
        GatewayOpenApiPushReportDTO report = new GatewayOpenApiPushReportDTO(
                GatewayOpenApiPushReportDTO.CONTRACT_VERSION,
                "report-2",
                NOW,
                "xingyuan",
                "model-access-service",
                "玉衡模型接入服务",
                "test",
                "ziwei-test",
                "0.0.1",
                "b1",
                "pod-1",
                Map.of("yuheng-llm", openApiJson)
        );

        GatewayOpenApiPushReportResultDTO result = service.accept(
                auth,
                report,
                "report-2",
                GatewayOpenApiPushReportDTO.CONTRACT_VERSION
        );

        assertThat(result.status()).isEqualTo(
                GatewayOpenApiPushReportResultDTO.Status.ACCEPTED_WITH_WARNINGS
        );
        assertThat(result.snapshotIds()).containsEntry("yuheng-llm", "2999");
        org.mockito.Mockito.verify(snapshots, org.mockito.Mockito.never()).insertOrReuse(any());
    }

    private static <T> T assertDoesNotThrow(org.junit.jupiter.api.function.ThrowingSupplier<T> supplier) {
        return org.junit.jupiter.api.Assertions.assertDoesNotThrow(supplier);
    }
}
