package top.egon.cola.component.yuheng.admin.auth.tianquan;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.mapping.ParameterMapping;
import org.apache.ibatis.mapping.SqlCommandType;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.aop.AopAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import top.egon.cola.component.common.mybatis.autoconfigure.EgonColaMybatisPlusProperties;
import top.egon.cola.component.common.mybatis.datascope.EgonColaDataScopeContext;
import top.egon.cola.component.common.mybatis.interceptor.EgonColaDataScopeInnerInterceptor;
import top.egon.cola.component.yuheng.admin.application.controller.GatewayApplicationController;
import top.egon.cola.component.yuheng.admin.application.service.GatewayApplicationService;
import top.egon.cola.component.yuheng.admin.config.GatewayPersistenceContextComponent;
import top.egon.cola.component.yuheng.admin.config.GatewayPersistenceProperties;
import top.egon.cola.component.yuheng.admin.group.controller.GatewayGroupController;
import top.egon.cola.component.yuheng.admin.group.domain.dto.GatewayGroupCreateRequestDTO;
import top.egon.cola.component.yuheng.admin.group.service.GatewayGroupService;
import top.egon.cola.component.yuheng.admin.llm.controller.LlmConfigurationController;
import top.egon.cola.component.yuheng.admin.llm.service.LlmConfigurationService;
import top.egon.cola.component.yuheng.admin.observability.controller.GatewayObservabilityController;
import top.egon.cola.component.yuheng.admin.observability.service.GatewayObservabilityQueryService;
import top.egon.cola.component.yuheng.admin.shared.controller.GatewayAdminExceptionHandler;
import top.egon.cola.component.yuheng.admin.shared.domain.AdminActor;
import top.egon.cola.component.yuheng.admin.shared.domain.enums.AdminActorTypeEnum;
import top.egon.cola.platform.tianquan.auth.starter.InMemoryTianquanSessionStore;
import top.egon.cola.platform.tianquan.auth.starter.TianquanAuthAutoConfiguration;
import top.egon.cola.platform.tianquan.auth.starter.TianquanAuthProperties;
import top.egon.cola.platform.tianquan.auth.starter.TianquanJwtVerifier;
import top.egon.cola.platform.tianquan.auth.starter.TianquanSessionRecordVO;
import top.egon.cola.platform.tianquan.auth.starter.datascope.TianquanCompiledScopeVO;
import top.egon.cola.platform.tianquan.auth.starter.datascope.TianquanDataScopeAccessDeniedException;
import top.egon.cola.platform.tianquan.auth.starter.datascope.TianquanDataScopeContext;
import top.egon.cola.platform.tianquan.auth.starter.datascope.TianquanDataScopeProvider;
import top.egon.cola.platform.tianquan.auth.starter.datascope.TianquanMeDataScopeVO;

import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Verifies unified Tianquan RBAC3 DataScope integration in Yuheng Admin:
 * session filter binding, Spring AOP {@code @TianquanDataScope} enforcement,
 * MP-SDJ {@code EgonColaDataScopeInnerInterceptor} SQL rewriting & write protection,
 * technical table ignore list, and HTTP 403 exception mapping.
 */
class YuhengTianquanDataScopeTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AopAutoConfiguration.class, TianquanAuthAutoConfiguration.class))
            .withUserConfiguration(TestControllerWiring.class);

    @AfterEach
    void tearDown() {
        TianquanDataScopeContext.clear();
        EgonColaDataScopeContext.clear();
        SecurityContextHolder.clearContext();
        MDC.clear();
    }

    @Test
    void enforcesDeptAndSubSelfAllSqlRewritingWriteProtectionAndMenuDenial403() {
        EgonColaMybatisPlusProperties mpProps = new EgonColaMybatisPlusProperties();
        mpProps.getDataScope().setEnabled(true);
        mpProps.getDataScope().setRequireContext(false);
        mpProps.getDataScope().setIgnoredTables(Set.of(
                "gateway_idempotency_record",
                "gateway_hmac_nonce",
                "gateway_openapi_sync_state",
                "gateway_release_target",
                "gateway_release_publication",
                "gateway_call_event_consume_failure"));
        EgonColaDataScopeInnerInterceptor sqlInterceptor = new EgonColaDataScopeInnerInterceptor(mpProps);
        GatewayAdminExceptionHandler exceptionHandler = new GatewayAdminExceptionHandler();

        contextRunner.run(ctx -> {
            assertThat(ctx).hasNotFailed();
            GatewayGroupController groupController = ctx.getBean(GatewayGroupController.class);
            GatewayApplicationController appController = ctx.getBean(GatewayApplicationController.class);
            LlmConfigurationController llmController = ctx.getBean(LlmConfigurationController.class);
            GatewayObservabilityController obsController = ctx.getBean(GatewayObservabilityController.class);

            GatewayGroupService groupService = ctx.getBean(GatewayGroupService.class);
            GatewayApplicationService appService = ctx.getBean(GatewayApplicationService.class);
            GatewayObservabilityQueryService obsService = ctx.getBean(GatewayObservabilityQueryService.class);

            // 1. DEPT_AND_SUB on groups, SELF on applications, NO grant on llm.configuration
            TianquanMeDataScopeVO deptLead = new TianquanMeDataScopeVO(
                    1001L, "test1", false, false, 501L, 601L, "dept-lead", "Dept Lead",
                    100L, 201L, List.of(), List.of(100L), List.of(201L),
                    Set.of("DEPT_MGR"), Set.of("yuheng"),
                    Set.of("yuheng.page.yuheng.groups", "yuheng.page.applications", "yuheng.page.dashboard"),
                    Set.of(),
                    Map.of(
                            "yuheng.page.yuheng.groups",
                            TianquanCompiledScopeVO.of("DEPT_AND_SUB", false, false, List.of(), List.of(201L, 202L)),
                            "yuheng.page.applications",
                            TianquanCompiledScopeVO.selfScope(),
                            "yuheng.page.dashboard",
                            TianquanCompiledScopeVO.of("DEPT_AND_SUB", false, false, List.of(), List.of(201L, 202L))
                    ),
                    Map.of()
            );

            AtomicReference<String> rewrittenGroupSelect = new AtomicReference<>();
            AtomicReference<String> rewrittenIdempotencySelect = new AtomicReference<>();
            when(groupService.list()).thenAnswer(inv -> {
                rewrittenGroupSelect.set(rewriteSelect(sqlInterceptor,
                        "SELECT id, gateway_group_code FROM gateway_group WHERE tenant_id = 1001 AND deleted_at IS NULL"));
                rewrittenIdempotencySelect.set(rewriteSelect(sqlInterceptor,
                        "SELECT id FROM gateway_idempotency_record WHERE tenant_id = 1001 AND deleted_at IS NULL"));
                return List.of();
            });

            AtomicReference<String> rewrittenAppSelect = new AtomicReference<>();
            when(appService.list(any())).thenAnswer(inv -> {
                rewrittenAppSelect.set(rewriteSelect(sqlInterceptor,
                        "SELECT id, app_code FROM gateway_application WHERE tenant_id = 1001 AND deleted_at IS NULL"));
                return List.of();
            });

            AtomicReference<String> rewrittenUpdateSql = new AtomicReference<>();
            when(groupService.create(any(), any(), any())).thenAnswer(inv -> {
                // Verify UPDATE SQL gets write DataScope predicate appended
                rewrittenUpdateSql.set(rewriteWrite(sqlInterceptor, SqlCommandType.UPDATE,
                        "UPDATE gateway_group SET display_name = 'x' WHERE id = 1 AND tenant_id = 1001", Map.of()));
                // Verify INSERT into foreign org/dept is blocked with DATA_SCOPE_WRITE_FORBIDDEN
                Map<String, Object> foreignInsert = new LinkedHashMap<>();
                foreignInsert.put("id", 1L);
                foreignInsert.put("tenant_id", 1001L);
                foreignInsert.put("org_id", 999L);
                foreignInsert.put("dept_id", 999L);
                foreignInsert.put("create_user_id", "other-user");
                assertThatThrownBy(() -> rewriteWrite(sqlInterceptor, SqlCommandType.INSERT,
                        "INSERT INTO gateway_group (id, tenant_id, org_id, dept_id, create_user_id) VALUES (?, ?, ?, ?, ?)",
                        foreignInsert))
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessage("DATA_SCOPE_WRITE_FORBIDDEN");
                // Verify INSERT into own dept succeeds
                Map<String, Object> ownInsert = new LinkedHashMap<>();
                ownInsert.put("id", 2L);
                ownInsert.put("tenant_id", 1001L);
                ownInsert.put("org_id", 100L);
                ownInsert.put("dept_id", 202L);
                ownInsert.put("create_user_id", "dept-lead");
                rewriteWrite(sqlInterceptor, SqlCommandType.INSERT,
                        "INSERT INTO gateway_group (id, tenant_id, org_id, dept_id, create_user_id) VALUES (?, ?, ?, ?, ?)",
                        ownInsert);
                return null;
            });

            MDC.put("tenantId", "1001");
            MDC.put("userId", "dept-lead");
            try (var ignored = TianquanDataScopeContext.openActor(deptLead)) {
                // DEPT_AND_SUB SQL filtering on business table; ignored technical table untouched
                groupController.list();
                assertThat(rewrittenGroupSelect.get())
                        .contains("dept_id IN (201, 202)")
                        .contains("create_user_id IN");
                assertThat(rewrittenIdempotencySelect.get())
                        .isEqualTo("SELECT id FROM gateway_idempotency_record WHERE tenant_id = 1001 AND deleted_at IS NULL");

                // SELF SQL filtering restricts to create_user_id only (no org_id / dept_id)
                appController.list(null, null, null, null);
                assertThat(rewrittenAppSelect.get())
                        .contains("create_user_id IN")
                        .doesNotContain("dept_id")
                        .doesNotContain("org_id");

                // Write protection on UPDATE and INSERT
                groupController.create(
                        new GatewayGroupCreateRequestDTO("g1", "G1", "test", "default", "desc"),
                        new AdminActor("dept-lead", AdminActorTypeEnum.USER, Set.of(), Set.of()),
                        "req-1");
                assertThat(rewrittenUpdateSql.get()).contains("dept_id IN (201, 202)");

                // Menu denial on ungranted menu -> TianquanDataScopeAccessDeniedException -> HTTP 403
                assertThatThrownBy(() -> llmController.listLlmChannels(1, 20))
                        .isInstanceOfSatisfying(TianquanDataScopeAccessDeniedException.class, ex -> {
                            assertThat(ex.getCode()).isEqualTo("DATA_SCOPE_MENU_FORBIDDEN");
                            var response = exceptionHandler.dataScopeDenied(ex);
                            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
                            assertThat(response.getBody().code()).isEqualTo("DATA_SCOPE_MENU_FORBIDDEN");
                        });

                // MP-SDJ IllegalStateException("DATA_SCOPE_WRITE_FORBIDDEN") -> HTTP 403
                var mpDeniedResp = exceptionHandler.invalidState(new IllegalStateException("DATA_SCOPE_WRITE_FORBIDDEN"));
                assertThat(mpDeniedResp.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
                assertThat(mpDeniedResp.getBody().code()).isEqualTo("DATA_SCOPE_WRITE_FORBIDDEN");
            }

            // 2. ALL scope (M2M serviceAll) leaves SELECT untouched and bypasses menu checks
            AtomicReference<String> rewrittenAllSelect = new AtomicReference<>();
            when(obsService.dashboard(any(), any(), any(), any())).thenAnswer(inv -> {
                rewrittenAllSelect.set(rewriteSelect(sqlInterceptor,
                        "SELECT id FROM gateway_group WHERE tenant_id = 1001 AND deleted_at IS NULL"));
                return null;
            });
            try (var ignored = TianquanDataScopeContext.openActor(
                    TianquanMeDataScopeVO.serviceAll(1001L, "test1", "tianji-m2m"))) {
                obsController.dashboard("xingyuan", "yuheng", "test", "default");
                assertThat(rewrittenAllSelect.get())
                        .isEqualTo("SELECT id FROM gateway_group WHERE tenant_id = 1001 AND deleted_at IS NULL");
            }
        });
    }

    @Test
    void sessionBridgeFilterBindsDataScopeForOpaqueUserJwtAndServiceJwtAndPersistenceUsesHumanUser() throws Exception {
        var kpGen = KeyPairGenerator.getInstance("RSA");
        kpGen.initialize(2048);
        var kp = kpGen.generateKeyPair();
        var pub = (RSAPublicKey) kp.getPublic();
        var priv = (RSAPrivateKey) kp.getPrivate();

        TianquanAuthProperties props = new TianquanAuthProperties();
        props.setIssuer("https://tianquan.stellar.internal");
        InMemoryTianquanSessionStore sessionStore = new InMemoryTianquanSessionStore();
        TianquanJwtVerifier verifier = new TianquanJwtVerifier(
                props, sessionStore, () -> Map.of("kid-ds", pub), Clock.systemUTC());

        Instant now = Instant.now();
        sessionStore.saveSession(2L, 501L, "web",
                new TianquanSessionRecordVO(
                        "sid-ds", "at-ds", null, 0L, "rt-ds", null, 0L,
                        now.plusSeconds(900).toString(), now.plusSeconds(86400).toString(), now.toString(),
                        "127.0.0.1", "Test", "test1", "alice", false, 10L, 1L),
                86400L);

        SignedJWT userJwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("kid-ds").type(new JOSEObjectType("at+jwt")).build(),
                new JWTClaimsSet.Builder()
                        .issuer("https://tianquan.stellar.internal")
                        .subject("501")
                        .jwtID("at-ds")
                        .issueTime(Date.from(now))
                        .expirationTime(Date.from(now.plusSeconds(900)))
                        .claim("sub_type", "USER")
                        .claim("tid", 2L)
                        .claim("tcode", "test1")
                        .claim("ch", "web")
                        .claim("sid", "sid-ds")
                        .claim("uname", "alice")
                        .claim("sa", false)
                        .build());
        userJwt.sign(new RSASSASigner(priv));

        SignedJWT m2mJwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("kid-ds").type(new JOSEObjectType("at+jwt")).build(),
                new JWTClaimsSet.Builder()
                        .issuer("https://tianquan.stellar.internal")
                        .subject("tianji-agent-m2m")
                        .audience("yuheng")
                        .jwtID("m2m-ds")
                        .issueTime(Date.from(now))
                        .expirationTime(Date.from(now.plusSeconds(1800)))
                        .claim("sub_type", "CLIENT")
                        .claim("client_id", "tianji-agent-m2m")
                        .claim("scope", "gateway:read")
                        .build());
        m2mJwt.sign(new RSASSASigner(priv));

        TianquanMeDataScopeVO aliceScope = new TianquanMeDataScopeVO(
                2L, "test1", false, false, 501L, 601L, "alice", "Alice",
                100L, 201L, List.of(), List.of(100L), List.of(201L),
                Set.of("DEPT_MGR"), Set.of("yuheng"),
                Set.of("yuheng.page.yuheng.groups"), Set.of(),
                Map.of("yuheng.page.yuheng.groups",
                        TianquanCompiledScopeVO.of("DEPT_AND_SUB", false, false, List.of(), List.of(201L, 202L))),
                Map.of());

        AtomicInteger providerCalls = new AtomicInteger();
        TianquanDataScopeProvider provider = (rawToken, appCode) -> {
            providerCalls.incrementAndGet();
            assertThat(appCode).isEqualTo("yuheng");
            return Optional.of(aliceScope);
        };
        YuhengTianquanActorResolver opaqueResolver = req ->
                new YuhengTianquanActor(2L, "test1", false, 501L, "alice", Set.of("yuheng"));

        GatewayPersistenceProperties persistenceProps = new GatewayPersistenceProperties()
                .setTenantId(2L)
                .setIdentityTenantId(2L)
                .setServiceUserId("yuheng-svc")
                .setExpectedSchemaVersion("20261214_001")
                .setExpectedSchemaSha256("a".repeat(64))
                .setManagedDdlEnabled(false);
        GatewayPersistenceContextComponent persistenceCtx =
                new GatewayPersistenceContextComponent(persistenceProps, new EgonColaMybatisPlusProperties());

        YuhengTianquanSessionBridgeFilter filter = new YuhengTianquanSessionBridgeFilter(
                opaqueResolver, null, persistenceProps, verifier, provider);

        // Case 1: Opaque tq_* token loads DataScope and sets MDC orgId/deptId + human userId
        MockHttpServletRequest opaqueReq = new MockHttpServletRequest("GET", "/api/v1/yuheng/admin/yuheng-groups");
        opaqueReq.addHeader(HttpHeaders.AUTHORIZATION, "Bearer tq_alice_session");
        MockHttpServletResponse opaqueRes = new MockHttpServletResponse();
        AtomicReference<TianquanMeDataScopeVO> seenActor = new AtomicReference<>();
        AtomicReference<String> seenMdcUser = new AtomicReference<>();
        filter.doFilter(opaqueReq, opaqueRes, (req, res) -> {
            seenActor.set(TianquanDataScopeContext.currentActor());
            assertThat(MDC.get("orgId")).isEqualTo("100");
            assertThat(MDC.get("deptId")).isEqualTo("201");
            try {
                persistenceCtx.call("2", () -> {
                    seenMdcUser.set(MDC.get("userId"));
                    return null;
                });
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        assertThat(opaqueRes.getStatus()).isEqualTo(200);
        assertThat(seenActor.get()).isEqualTo(aliceScope);
        assertThat(seenMdcUser.get()).isEqualTo("alice");
        assertThat(TianquanDataScopeContext.currentActor()).isNull();
        assertThat(providerCalls.get()).isEqualTo(1);

        // Case 2: USER_ACCESS JWT loads DataScope and binds actor
        SecurityContextHolder.clearContext();
        MockHttpServletRequest userJwtReq = new MockHttpServletRequest("GET", "/api/v1/yuheng/admin/yuheng-groups");
        userJwtReq.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + userJwt.serialize());
        MockHttpServletResponse userJwtRes = new MockHttpServletResponse();
        AtomicReference<TianquanMeDataScopeVO> seenJwtActor = new AtomicReference<>();
        filter.doFilter(userJwtReq, userJwtRes, (req, res) ->
                seenJwtActor.set(TianquanDataScopeContext.currentActor()));
        assertThat(userJwtRes.getStatus()).isEqualTo(200);
        assertThat(seenJwtActor.get()).isEqualTo(aliceScope);
        assertThat(providerCalls.get()).isEqualTo(2);

        // Case 3: SERVICE_ACCESS M2M JWT binds serviceAll with ZERO provider calls
        SecurityContextHolder.clearContext();
        MockHttpServletRequest m2mReq = new MockHttpServletRequest("GET", "/api/v1/yuheng/admin/yuheng-groups");
        m2mReq.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + m2mJwt.serialize());
        m2mReq.addHeader("X-Tenant-Id", "2");
        m2mReq.addHeader("X-Tenant-Code", "test1");
        MockHttpServletResponse m2mRes = new MockHttpServletResponse();
        AtomicReference<TianquanMeDataScopeVO> seenSvcActor = new AtomicReference<>();
        filter.doFilter(m2mReq, m2mRes, (req, res) ->
                seenSvcActor.set(TianquanDataScopeContext.currentActor()));
        assertThat(m2mRes.getStatus()).isEqualTo(200);
        assertThat(seenSvcActor.get().serviceAccount()).isTrue();
        assertThat(seenSvcActor.get().superAdmin()).isTrue();
        assertThat(seenSvcActor.get().tenantId()).isEqualTo(2L);
        assertThat(providerCalls.get()).isEqualTo(2);
    }

    private static String rewriteSelect(EgonColaDataScopeInnerInterceptor interceptor, String sql) {
        Configuration cfg = new Configuration();
        MappedStatement ms = new MappedStatement.Builder(
                cfg, "test.select", new org.apache.ibatis.mapping.SqlSource() {
            @Override
            public BoundSql getBoundSql(Object parameterObject) {
                return new BoundSql(cfg, sql, List.of(), parameterObject);
            }
        }, SqlCommandType.SELECT).build();
        BoundSql boundSql = new BoundSql(cfg, sql, List.of(), null);
        interceptor.beforeQuery(null, ms, null, null, null, boundSql);
        return boundSql.getSql();
    }

    private static String rewriteWrite(
            EgonColaDataScopeInnerInterceptor interceptor,
            SqlCommandType commandType,
            String sql,
            Map<String, Object> params) {
        Configuration cfg = new Configuration();
        List<ParameterMapping> mappings = params.keySet().stream()
                .map(k -> new ParameterMapping.Builder(cfg, k, Object.class).build())
                .toList();
        BoundSql boundSql = new BoundSql(cfg, sql, mappings, params);
        MappedStatement ms = new MappedStatement.Builder(
                cfg, "test.write", param -> boundSql, commandType).build();
        org.apache.ibatis.executor.statement.PreparedStatementHandler delegate =
                new org.apache.ibatis.executor.statement.PreparedStatementHandler(
                        null, ms, params, org.apache.ibatis.session.RowBounds.DEFAULT, null, boundSql);
        StatementHandler handler = new org.apache.ibatis.executor.statement.RoutingStatementHandler(
                null, ms, params, org.apache.ibatis.session.RowBounds.DEFAULT, null, boundSql) {
            @Override
            public BoundSql getBoundSql() {
                return boundSql;
            }
        };
        org.springframework.test.util.ReflectionTestUtils.setField(handler, "delegate", delegate);
        interceptor.beforePrepare(handler, null, null);
        return boundSql.getSql();
    }

    @org.springframework.context.annotation.Configuration
    static class TestControllerWiring {
        @Bean
        GatewayGroupService gatewayGroupService() {
            return mock(GatewayGroupService.class);
        }

        @Bean
        GatewayGroupController gatewayGroupController(GatewayGroupService service) {
            return new GatewayGroupController(service);
        }

        @Bean
        GatewayApplicationService gatewayApplicationService() {
            return mock(GatewayApplicationService.class);
        }

        @Bean
        GatewayApplicationController gatewayApplicationController(GatewayApplicationService service) {
            return new GatewayApplicationController(service);
        }

        @Bean
        LlmConfigurationService llmConfigurationService() {
            return mock(LlmConfigurationService.class);
        }

        @Bean
        LlmConfigurationController llmConfigurationController(LlmConfigurationService service) {
            return new LlmConfigurationController(service);
        }

        @Bean
        GatewayObservabilityQueryService gatewayObservabilityQueryService() {
            return mock(GatewayObservabilityQueryService.class);
        }

        @Bean
        GatewayObservabilityController gatewayObservabilityController(GatewayObservabilityQueryService service) {
            return new GatewayObservabilityController(service);
        }
    }
}
