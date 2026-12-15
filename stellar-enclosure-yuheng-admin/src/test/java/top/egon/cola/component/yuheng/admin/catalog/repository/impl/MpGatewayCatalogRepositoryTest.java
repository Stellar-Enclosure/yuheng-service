package top.egon.cola.component.yuheng.admin.catalog.repository.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import top.egon.cola.component.yuheng.admin.application.domain.po.GatewayApplicationRecordPO;
import top.egon.cola.component.yuheng.admin.application.repository.mp.GatewayApplicationPersistenceRepository;
import top.egon.cola.component.yuheng.admin.catalog.converter.GatewayOperationDefinitionPersistenceConverter;
import top.egon.cola.component.yuheng.admin.catalog.converter.GatewayOperationPersistenceConverter;
import top.egon.cola.component.yuheng.admin.catalog.domain.bo.GatewayOperationBO;
import top.egon.cola.component.yuheng.admin.catalog.domain.bo.GatewayOperationDefinitionBO;
import top.egon.cola.component.yuheng.admin.catalog.domain.dto.GatewayCatalogQueryDTO;
import top.egon.cola.component.yuheng.admin.catalog.domain.po.GatewayBusinessDomainPO;
import top.egon.cola.component.yuheng.admin.catalog.domain.po.GatewayEntityDomainPO;
import top.egon.cola.component.yuheng.admin.catalog.domain.po.GatewayInterfaceGroupPO;
import top.egon.cola.component.yuheng.admin.catalog.domain.po.GatewayOperationDefinitionRecordPO;
import top.egon.cola.component.yuheng.admin.catalog.domain.po.GatewayOperationRecordPO;
import top.egon.cola.component.yuheng.admin.catalog.domain.vo.GatewayCatalogExportOperationVO;
import top.egon.cola.component.yuheng.admin.catalog.domain.vo.GatewayCatalogOperationVO;
import top.egon.cola.component.yuheng.admin.catalog.domain.vo.GatewayCatalogTreeVO;
import top.egon.cola.component.yuheng.admin.catalog.repository.mp.GatewayBusinessDomainPersistenceRepository;
import top.egon.cola.component.yuheng.admin.catalog.repository.mp.GatewayEntityDomainPersistenceRepository;
import top.egon.cola.component.yuheng.admin.catalog.repository.mp.GatewayInterfaceGroupPersistenceRepository;
import top.egon.cola.component.yuheng.admin.catalog.repository.mp.GatewayOperationDefinitionPersistenceRepository;
import top.egon.cola.component.yuheng.admin.catalog.repository.mp.GatewayOperationPersistenceRepository;
import top.egon.cola.component.yuheng.admin.group.repository.mp.GatewayGroupPersistenceRepository;
import top.egon.cola.component.yuheng.admin.observability.domain.vo.GatewayPageVO;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MpGatewayCatalogRepositoryTest {

    @BeforeAll
    static void initMybatisLambdaCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, GatewayApplicationRecordPO.class);
        TableInfoHelper.initTableInfo(assistant, GatewayBusinessDomainPO.class);
        TableInfoHelper.initTableInfo(assistant, GatewayEntityDomainPO.class);
        TableInfoHelper.initTableInfo(assistant, GatewayInterfaceGroupPO.class);
        TableInfoHelper.initTableInfo(assistant, GatewayOperationRecordPO.class);
        TableInfoHelper.initTableInfo(assistant, GatewayOperationDefinitionRecordPO.class);
    }

    @Test
    void queryOperationsSupportsMultiApplicationFilterKeywordSourceProtocolAndPagination() {
        var operationRepo = mock(GatewayOperationPersistenceRepository.class);
        var definitionRepo = mock(GatewayOperationDefinitionPersistenceRepository.class);
        var groupRepo = mock(GatewayInterfaceGroupPersistenceRepository.class);
        var businessRepo = mock(GatewayBusinessDomainPersistenceRepository.class);
        var entityRepo = mock(GatewayEntityDomainPersistenceRepository.class);
        var appRepo = mock(GatewayApplicationPersistenceRepository.class);
        var gatewayGroupRepo = mock(GatewayGroupPersistenceRepository.class);

        GatewayApplicationRecordPO app1 = GatewayApplicationRecordPO.builder()
                .id(101L)
                .bizCode("xingyuan")
                .applicationCode("yuheng-admin")
                .displayName("玉衡网关管理")
                .env("test")
                .namespace("ziwei-test")
                .build();
        GatewayApplicationRecordPO app2 = GatewayApplicationRecordPO.builder()
                .id(102L)
                .bizCode("xingyuan")
                .applicationCode("yaoguang-admin")
                .displayName("瑶光知识库")
                .env("test")
                .namespace("ziwei-test")
                .build();

        GatewayBusinessDomainPO biz1 = new GatewayBusinessDomainPO();
        biz1.setId(201L);
        biz1.setApplicationId(101L);
        biz1.setCode("xingyuan");
        biz1.setDisplayName("平台治理域");

        GatewayBusinessDomainPO biz2 = new GatewayBusinessDomainPO();
        biz2.setId(202L);
        biz2.setApplicationId(102L);
        biz2.setCode("knowledge");
        biz2.setDisplayName("知识治理域");

        GatewayEntityDomainPO ent1 = new GatewayEntityDomainPO();
        ent1.setId(301L);
        ent1.setBusinessDomainId(201L);
        ent1.setCode("catalog");
        ent1.setDisplayName("目录实体");

        GatewayEntityDomainPO ent2 = new GatewayEntityDomainPO();
        ent2.setId(302L);
        ent2.setBusinessDomainId(202L);
        ent2.setCode("wiki");
        ent2.setDisplayName("知识库实体");

        GatewayInterfaceGroupPO grp1 = new GatewayInterfaceGroupPO();
        grp1.setId(401L);
        grp1.setEntityDomainId(301L);
        grp1.setCode("yuheng-admin");
        grp1.setDisplayName("GatewayCatalogController");
        grp1.setSourceType("OPENAPI31");

        GatewayInterfaceGroupPO grp2 = new GatewayInterfaceGroupPO();
        grp2.setId(402L);
        grp2.setEntityDomainId(302L);
        grp2.setCode("yaoguang-admin");
        grp2.setDisplayName("WikiController");
        grp2.setSourceType("MANUAL");

        GatewayOperationRecordPO op1 = new GatewayOperationRecordPO();
        op1.setId(501L);
        op1.setApplicationId(101L);
        op1.setInterfaceGroupId(401L);
        op1.setOperationKey("yuheng-admin:http:GET:/api/v1/yuheng/admin/catalog");
        op1.setProtocol("HTTP");
        op1.setMethodIdentity("GET /api/v1/yuheng/admin/catalog");
        op1.setExternalAccessible(true);
        op1.setSourceType("OPENAPI31");
        op1.setLifecycleStatus("ACTIVE");
        op1.setRevision(2L);

        GatewayOperationRecordPO op2 = new GatewayOperationRecordPO();
        op2.setId(502L);
        op2.setApplicationId(101L);
        op2.setInterfaceGroupId(401L);
        op2.setOperationKey("yuheng-admin:http:GET:/api/v1/yuheng/admin/catalog/trees");
        op2.setProtocol("HTTP");
        op2.setMethodIdentity("GET /api/v1/yuheng/admin/catalog/trees");
        op2.setExternalAccessible(true);
        op2.setSourceType("OPENAPI31");
        op2.setLifecycleStatus("ACTIVE");
        op2.setRevision(1L);

        GatewayOperationRecordPO op3 = new GatewayOperationRecordPO();
        op3.setId(503L);
        op3.setApplicationId(102L);
        op3.setInterfaceGroupId(402L);
        op3.setOperationKey("yaoguang-admin:http:POST:/api/v1/wiki/catalog");
        op3.setProtocol("HTTP");
        op3.setMethodIdentity("POST /api/v1/wiki/catalog");
        op3.setExternalAccessible(false);
        op3.setSourceType("MANUAL");
        op3.setLifecycleStatus("ACTIVE");
        op3.setRevision(3L);

        when(appRepo.list(any(Wrapper.class))).thenReturn(List.of(app1, app2));
        when(businessRepo.list(any(Wrapper.class))).thenReturn(List.of(biz1, biz2));
        when(entityRepo.list(any(Wrapper.class))).thenReturn(List.of(ent1, ent2));
        when(groupRepo.list(any(Wrapper.class))).thenReturn(List.of(grp1, grp2));
        when(operationRepo.list(any(Wrapper.class))).thenReturn(List.of(op1, op2, op3));

        MpGatewayCatalogRepository repository = new MpGatewayCatalogRepository(
                operationRepo,
                definitionRepo,
                groupRepo,
                businessRepo,
                entityRepo,
                appRepo,
                gatewayGroupRepo,
                mock(GatewayOperationPersistenceConverter.class),
                mock(GatewayOperationDefinitionPersistenceConverter.class));

        GatewayCatalogQueryDTO page1Query = new GatewayCatalogQueryDTO(
                List.of("101", "102, 101"),
                "xingyuan",
                "ziwei-test",
                "test",
                null,
                "catalog",
                "ALL",
                "HTTP",
                1,
                2);
        assertThat(page1Query.applicationIds()).containsExactly("101", "102");

        GatewayPageVO<GatewayCatalogOperationVO> page1 = repository.queryOperations(page1Query);
        assertThat(page1.total()).isEqualTo(3L);
        assertThat(page1.page()).isEqualTo(1);
        assertThat(page1.size()).isEqualTo(2);
        assertThat(page1.items())
                .extracting(GatewayCatalogOperationVO::id)
                .containsExactly("501", "502");
        assertThat(page1.items().getFirst().applicationCode()).isEqualTo("yuheng-admin");
        assertThat(page1.items().getFirst().applicationDisplayName()).isEqualTo("玉衡网关管理");

        GatewayPageVO<GatewayCatalogOperationVO> manualOnly = repository.queryOperations(
                new GatewayCatalogQueryDTO(
                        List.of("101", "102"),
                        null,
                        null,
                        null,
                        null,
                        "wiki",
                        "MANUAL",
                        "HTTP",
                        1,
                        20));
        assertThat(manualOnly.total()).isEqualTo(1L);
        assertThat(manualOnly.items()).singleElement().satisfies(item -> {
            assertThat(item.id()).isEqualTo("503");
            assertThat(item.applicationId()).isEqualTo("102");
            assertThat(item.sourceType()).isEqualTo("MANUAL");
        });

        List<GatewayCatalogTreeVO> filteredTrees = repository.queryCatalogTrees(
                new GatewayCatalogQueryDTO(
                        List.of("101", "102"),
                        null,
                        null,
                        null,
                        null,
                        "trees",
                        null,
                        null,
                        1,
                        20));
        assertThat(filteredTrees).singleElement().satisfies(tree -> {
            assertThat(tree.applicationId()).isEqualTo("101");
            assertThat(tree.businessDomains()).singleElement().satisfies(business ->
                    assertThat(business.entityDomains()).singleElement().satisfies(entity ->
                            assertThat(entity.interfaceGroups()).singleElement().satisfies(group ->
                                    assertThat(group.operations()).extracting("id").containsExactly("502"))));
        });
    }

    @Test
    void queryOperationsReturnsEmptyImmediatelyWhenApplicationIdsAreNonNumeric() {
        var appRepo = mock(GatewayApplicationPersistenceRepository.class);
        MpGatewayCatalogRepository repository = new MpGatewayCatalogRepository(
                mock(GatewayOperationPersistenceRepository.class),
                mock(GatewayOperationDefinitionPersistenceRepository.class),
                mock(GatewayInterfaceGroupPersistenceRepository.class),
                mock(GatewayBusinessDomainPersistenceRepository.class),
                mock(GatewayEntityDomainPersistenceRepository.class),
                appRepo,
                mock(GatewayGroupPersistenceRepository.class),
                mock(GatewayOperationPersistenceConverter.class),
                mock(GatewayOperationDefinitionPersistenceConverter.class));

        GatewayPageVO<GatewayCatalogOperationVO> page = repository.queryOperations(
                new GatewayCatalogQueryDTO(List.of("not-a-number"), null, null, null, null, null, null, null, 1, 20));

        assertThat(page.total()).isZero();
        assertThat(page.items()).isEmpty();
        verify(appRepo, never()).list(any(Wrapper.class));
    }

    @Test
    void queryExportOperationsBatchLoadsCurrentDefinitionsAndProviderIdentity() {
        var operationRepo = mock(GatewayOperationPersistenceRepository.class);
        var definitionRepo = mock(GatewayOperationDefinitionPersistenceRepository.class);
        var groupRepo = mock(GatewayInterfaceGroupPersistenceRepository.class);
        var businessRepo = mock(GatewayBusinessDomainPersistenceRepository.class);
        var entityRepo = mock(GatewayEntityDomainPersistenceRepository.class);
        var appRepo = mock(GatewayApplicationPersistenceRepository.class);
        var opConverter = mock(GatewayOperationPersistenceConverter.class);
        var defConverter = mock(GatewayOperationDefinitionPersistenceConverter.class);

        GatewayApplicationRecordPO app = GatewayApplicationRecordPO.builder()
                .id(101L)
                .bizCode("xingyuan")
                .applicationCode("yuheng-admin")
                .displayName("玉衡网关管理")
                .env("test")
                .namespace("ziwei-test")
                .build();
        GatewayBusinessDomainPO biz = new GatewayBusinessDomainPO();
        biz.setId(201L);
        biz.setApplicationId(101L);
        biz.setCode("xingyuan");
        biz.setDisplayName("平台治理域");
        GatewayEntityDomainPO ent = new GatewayEntityDomainPO();
        ent.setId(301L);
        ent.setBusinessDomainId(201L);
        ent.setCode("catalog");
        ent.setDisplayName("目录实体");
        GatewayInterfaceGroupPO grp = new GatewayInterfaceGroupPO();
        grp.setId(401L);
        grp.setEntityDomainId(301L);
        grp.setCode("yuheng-admin");
        grp.setDisplayName("GatewayCatalogController");
        grp.setSourceType("OPENAPI31");

        GatewayOperationRecordPO op = new GatewayOperationRecordPO();
        op.setId(501L);
        op.setApplicationId(101L);
        op.setInterfaceGroupId(401L);
        op.setOperationKey("yuheng-admin:http:GET:/api/v1/yuheng/admin/catalog");
        op.setProtocol("HTTP");
        op.setMethodIdentity("GET /api/v1/yuheng/admin/catalog");
        op.setExternalAccessible(true);
        op.setSourceType("OPENAPI31");
        op.setLifecycleStatus("ACTIVE");
        op.setCurrentDefinitionId(901L);
        op.setRevision(1L);

        GatewayOperationDefinitionRecordPO defRow = new GatewayOperationDefinitionRecordPO();
        defRow.setId(901L);
        defRow.setOperationId(501L);
        defRow.setDefinitionVersion(1L);

        Instant now = Instant.parse("2026-12-15T00:00:00Z");
        GatewayOperationBO opBo = new GatewayOperationBO(
                "501", "101", "401", op.getOperationKey(), "HTTP", op.getMethodIdentity(),
                true, Map.of("serviceName", "yuheng-admin:8080"), "OPENAPI31", "ACTIVE", "901", 1L, now, now);
        GatewayOperationDefinitionBO defBo = new GatewayOperationDefinitionBO(
                "901", "501", 1L, "sha", "查询接口目录分页列表", List.of("yuheng-admin"),
                Map.of("type", "object"), Map.of("type", "object"), List.of(), null,
                Map.of("httpMethod", "GET", "path", "/api/v1/yuheng/admin/catalog"), true, now, "system");

        when(appRepo.list(any(Wrapper.class))).thenReturn(List.of(app));
        when(businessRepo.list(any(Wrapper.class))).thenReturn(List.of(biz));
        when(entityRepo.list(any(Wrapper.class))).thenReturn(List.of(ent));
        when(groupRepo.list(any(Wrapper.class))).thenReturn(List.of(grp));
        when(operationRepo.list(any(Wrapper.class))).thenReturn(List.of(op));
        when(definitionRepo.list(any(Wrapper.class))).thenReturn(List.of(defRow));
        when(opConverter.toTarget(op)).thenReturn(opBo);
        when(defConverter.toTarget(defRow)).thenReturn(defBo);

        MpGatewayCatalogRepository repository = new MpGatewayCatalogRepository(
                operationRepo,
                definitionRepo,
                groupRepo,
                businessRepo,
                entityRepo,
                appRepo,
                mock(GatewayGroupPersistenceRepository.class),
                opConverter,
                defConverter);

        List<GatewayCatalogExportOperationVO> exported = repository.queryExportOperations(
                new GatewayCatalogQueryDTO(
                        List.of("101"),
                        List.of("501"),
                        null, null, null, null, null, null, null, 1, 20));

        assertThat(exported).singleElement().satisfies(entry -> {
            assertThat(entry.item().id()).isEqualTo("501");
            assertThat(entry.providerServiceIdentity()).containsEntry("serviceName", "yuheng-admin:8080");
            assertThat(entry.definition()).isNotNull();
            assertThat(entry.definition().getSummary()).isEqualTo("查询接口目录分页列表");
            assertThat(entry.definition().getAttributes()).containsEntry("path", "/api/v1/yuheng/admin/catalog");
        });
    }
}
