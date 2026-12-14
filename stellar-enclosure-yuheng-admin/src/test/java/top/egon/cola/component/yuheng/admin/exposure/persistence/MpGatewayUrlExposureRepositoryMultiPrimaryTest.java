package top.egon.cola.component.yuheng.admin.exposure.persistence;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import top.egon.cola.component.common.core.exception.CommonException;
import top.egon.cola.component.common.mybatis.autoconfigure.EgonColaMybatisPlusProperties;
import top.egon.cola.component.common.mybatis.business.EgonColaTenantIdProvider;
import top.egon.cola.component.common.mybatis.routing.EgonColaTransactionWriteTarget;
import top.egon.cola.component.common.mybatis.sharding.EgonColaShardingProperties;
import top.egon.cola.component.common.mybatis.sharding.EgonColaShardingProperties.DataSourceRoleEnum;
import top.egon.cola.component.common.mybatis.sharding.EgonColaShardingProperties.PhysicalDataSourceProperties;
import top.egon.cola.component.outbox.persistence.OutboxShardContext;
import top.egon.cola.component.yuheng.admin.config.GatewayPersistenceContextComponent;
import top.egon.cola.component.yuheng.admin.config.GatewayPersistenceProperties;
import top.egon.cola.component.yuheng.admin.exposure.config.GatewayUrlExposurePublisherConfiguration;
import top.egon.cola.component.yuheng.admin.exposure.converter.GatewayUrlExposurePersistenceConverter;
import top.egon.cola.component.yuheng.admin.exposure.domain.enums.GatewayUrlExposureStateEnum;
import top.egon.cola.component.yuheng.admin.exposure.domain.po.GatewayUrlExposurePO;
import top.egon.cola.component.yuheng.admin.exposure.repository.GatewayUrlExposureRepository.BindingVO;
import top.egon.cola.component.yuheng.admin.exposure.repository.GatewayUrlExposureRepository.PublicationDomainResolver;
import top.egon.cola.component.yuheng.admin.exposure.repository.GatewayUrlExposureRepository.PublicationDomainVO;
import top.egon.cola.component.yuheng.admin.exposure.repository.impl.MpGatewayUrlExposureRepository;
import top.egon.cola.component.yuheng.admin.exposure.repository.mp.GatewayUrlExposurePersistenceRepository;
import top.egon.cola.component.yuheng.admin.shared.controller.GatewayAdminExceptionHandler;

import javax.sql.DataSource;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

/**
 * Verifies multi-primary transaction isolation between tenant shards and {@code controlPrimary},
 * plus PostgreSQL-safe VARCHAR casts in {@code GatewayAuditLogDAO.xml}.
 */
class MpGatewayUrlExposureRepositoryMultiPrimaryTest {

    private static final long OWNER = 1001L;

    @Test
    void multiPrimaryControlReadsAndWritesIsolateWriteTargetFromOuterShardTransaction() throws Exception {
        DataSource dataSource = Mockito.mock(DataSource.class);
        Connection outerConnection = Mockito.mock(Connection.class);
        Connection innerConnection = Mockito.mock(Connection.class);
        when(outerConnection.getAutoCommit()).thenReturn(true);
        when(innerConnection.getAutoCommit()).thenReturn(true);
        when(dataSource.getConnection()).thenReturn(outerConnection, innerConnection);

        DataSourceTransactionManager txManager = new DataSourceTransactionManager(dataSource);
        TransactionTemplate outerTx = new TransactionTemplate(txManager);

        EgonColaMybatisPlusProperties mpProps = new EgonColaMybatisPlusProperties();
        EgonColaShardingProperties shardingProps = EgonColaShardingProperties.builder()
                .mode(EgonColaShardingProperties.ModeEnum.SHARDING)
                .configStyle(EgonColaShardingProperties.ConfigStyleEnum.STRATEGY)
                .transactionDefaultType("LOCAL")
                .dataSources(List.of(
                        new PhysicalDataSourceProperties("yuheng_single", "yuheng_single", DataSourceRoleEnum.PRIMARY,
                                "org.postgresql.Driver", "jdbc:postgresql://localhost/single", "u", "p"),
                        new PhysicalDataSourceProperties("yuheng_0", "yuheng_0", DataSourceRoleEnum.PRIMARY,
                                "org.postgresql.Driver", "jdbc:postgresql://localhost/s0", "u", "p"),
                        new PhysicalDataSourceProperties("yuheng_1", "yuheng_1", DataSourceRoleEnum.PRIMARY,
                                "org.postgresql.Driver", "jdbc:postgresql://localhost/s1", "u", "p")
                ))
                .build();

        GatewayPersistenceProperties deployment = new GatewayPersistenceProperties(
                OWNER, OWNER, "yuheng-admin", "20261214_001", "0".repeat(64), false);
        GatewayPersistenceContextComponent context = new GatewayPersistenceContextComponent(deployment, mpProps);

        GatewayUrlExposurePersistenceRepository persistence = Mockito.mock(GatewayUrlExposurePersistenceRepository.class);
        GatewayUrlExposurePO existing = GatewayUrlExposurePO.builder()
                .id(8801L)
                .tenantId(0L)
                .ownerTenantId(OWNER)
                .gatewayGroupId(9901L)
                .routeId("yuheng-gw-e2e-healthz")
                .clusterId("pve-test")
                .gatewayNamespace("ziwei-test")
                .gatewayName("stellar-test-gw")
                .gatewayUid("gw-uid-1")
                .listenerName("https")
                .hostname("yuheng-gw-e2e.stellar.k8s.internal.egon.top")
                .httpMethod("GET")
                .pathMatchType("EXACT")
                .pathValue("/healthz")
                .routeKind("HTTPRoute")
                .routeNamespace("ziwei-test")
                .routeName("yuheng-exposure-8801")
                .desiredState(GatewayUrlExposureStateEnum.OPEN)
                .desiredGeneration(1L)
                .observedState("OPEN")
                .observedGeneration(1L)
                .reconcileStatus("SYNCED")
                .releaseId(7701L)
                .contentSha256("a".repeat(64))
                .compilerProfileId("cilium-gateway-api-v1")
                .changeReason("initial")
                .version(0L)
                .build();

        AtomicBoolean readSawActiveTx = new AtomicBoolean(true);
        AtomicReference<String> writeInnerPinnedGroup = new AtomicReference<>();

        when(persistence.findOwned(OWNER, 8801L)).thenAnswer(invocation -> {
            if (!TransactionSynchronizationManager.isActualTransactionActive()) {
                readSawActiveTx.set(false);
            }
            return existing;
        });
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            return null;
        }).when(persistence).requireTransaction();
        when(persistence.changeDesired(any(GatewayUrlExposurePO.class), eq("OPEN"), eq(1L))).thenAnswer(invocation -> {
            var innerState = EgonColaTransactionWriteTarget.capture(dataSource);
            assertThat(innerState).isNotNull();
            innerState.pin("yuheng_single", "factory");
            writeInnerPinnedGroup.set(EgonColaTransactionWriteTarget.currentGroup(dataSource));
            return true;
        });

        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        PublicationDomainResolver domainResolver = (cluster, binding) -> new PublicationDomainVO(
                cluster, "ziwei-test-vip", "1", List.of(new BindingVO("ziwei-test", "stellar-test-gw", "https")), true);
        beans.addBean("gatewayUrlExposurePublicationDomainResolver", domainResolver);
        beans.addBean("gatewayTransactionManager", txManager);
        beans.addBean("egon.cola.component.mybatis-plus.sharding-top.egon.cola.component.common.mybatis.sharding.EgonColaShardingProperties", shardingProps);

        MpGatewayUrlExposureRepository repository = new MpGatewayUrlExposureRepository(
                persistence,
                new GatewayUrlExposurePersistenceConverter(),
                mpProps,
                context,
                beans.getBeanProvider(PublicationDomainResolver.class),
                beans.getBeanProvider(PlatformTransactionManager.class),
                beans.getBeanProvider(EgonColaShardingProperties.class)
        );

        context.call(null, () -> outerTx.execute(status -> {
            var outerState = EgonColaTransactionWriteTarget.capture(dataSource);
            assertThat(outerState).isNotNull();
            outerState.pin("yuheng_1", "factory");

            assertThat(repository.findOwned(OWNER, 8801L)).isPresent();
            assertThat(readSawActiveTx.get()).isFalse();
            assertThat(EgonColaTransactionWriteTarget.currentGroup(dataSource)).isEqualTo("yuheng_1");

            boolean updated = repository.compareAndSetDesired(
                    OWNER, 8801L, 0L, 1L,
                    GatewayUrlExposureStateEnum.OPEN,
                    GatewayUrlExposureStateEnum.CLOSED,
                    "close e2e",
                    Instant.parse("2026-12-14T10:00:00Z")
            );
            assertThat(updated).isTrue();
            assertThat(writeInnerPinnedGroup.get()).isEqualTo("yuheng_single");
            assertThat(EgonColaTransactionWriteTarget.currentGroup(dataSource)).isEqualTo("yuheng_1");
            return null;
        }));
    }

    @Test
    void auditMapperCastsBigintGroupAndReleaseIdsToVarcharBeforeComparingWithStringColumns() throws Exception {
        try (InputStream stream = getClass().getClassLoader()
                .getResourceAsStream("mybatis/mapper/observability/GatewayAuditLogDAO.xml")) {
            assertThat(stream).isNotNull();
            String xml = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            assertThat(xml).contains("CAST(gg.id AS VARCHAR) = a.resource_id");
            assertThat(xml).contains("CAST(r.id AS VARCHAR) = a.release_id");
            assertThat(xml).contains("SELECT count(*) AS total FROM gateway_audit_log a");
            assertThat(xml).doesNotContain("gg.id = a.resource_id");
            assertThat(xml).doesNotContain("r.id = a.release_id");
        }
    }

    @Test
    void exceptionHandlerMapsSixDigitBusinessCodesToHttp500InsteadOfThrowing() {
        GatewayAdminExceptionHandler handler = new GatewayAdminExceptionHandler();
        var response = handler.common(new CommonException(500000, "OUTBOX_STORAGE_ERROR", "Failed to enqueue outbox message"));
        assertThat(response.getStatusCode().value()).isEqualTo(500);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("OUTBOX_STORAGE_ERROR");
    }

    @Test
    void installationOutboxTechnicalContextExecutorBindsInstallationTenantForTenantShardedSlots() {
        EgonColaMybatisPlusProperties mpProps = new EgonColaMybatisPlusProperties();
        GatewayPersistenceProperties deployment = new GatewayPersistenceProperties(
                OWNER, OWNER, "yuheng-publisher", "20261214_001", "0".repeat(64), false);
        GatewayPersistenceContextComponent context = new GatewayPersistenceContextComponent(deployment, mpProps);

        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("egon.cola.component.mybatis-plus-top.egon.cola.component.common.mybatis.autoconfigure.EgonColaMybatisPlusProperties", mpProps);
        beans.addBean("gatewayPersistenceContextComponent", context);

        var executor = GatewayUrlExposurePublisherConfiguration.outboxTechnicalContextExecutor(
                beans.getBeanProvider(EgonColaMybatisPlusProperties.class),
                beans.getBeanProvider(GatewayPersistenceContextComponent.class));

        Long tenantShardedObserved = OutboxShardContext.withSlot(3, false,
                () -> executor.execute(EgonColaTenantIdProvider::currentTenantId));
        Long fixedZeroObserved = OutboxShardContext.withSlot(0, true,
                () -> executor.execute(EgonColaTenantIdProvider::currentTenantId));

        assertThat(tenantShardedObserved).isEqualTo(OWNER);
        assertThat(fixedZeroObserved).isEqualTo(0L);
    }
}
