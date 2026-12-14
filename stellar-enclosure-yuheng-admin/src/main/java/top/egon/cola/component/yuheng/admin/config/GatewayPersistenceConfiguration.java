package top.egon.cola.component.yuheng.admin.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.ibatis.session.SqlSessionFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import top.egon.cola.component.common.mybatis.autoconfigure.EgonColaMybatisPlusProperties;
import top.egon.cola.component.common.mybatis.exception.EgonColaMybatisPlusConfigurationException;

import javax.sql.DataSource;
import java.util.Arrays;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import top.egon.cola.component.common.mybatis.sharding.EgonColaShardingProperties;
import top.egon.cola.component.common.mybatis.sharding.bootstrap.EgonColaShardingTopologyValidator;
import top.egon.cola.component.common.mybatis.routing.EgonColaRoutingProfileBO;
import top.egon.cola.component.common.mybatis.routing.EgonColaPhysicalTargetBO;

/**
 * 中文说明：{@code GatewayPersistenceConfiguration} 是 Admin 进程持久化运行期的唯一装配点。组件的
 * {@code EgonColaShardingAutoConfiguration} 已经创建全进程唯一的 {@code dataSource}（保留其唯一 {@code @Primary}），
 * 本类只在此之上新增具名 {@code gatewayTransactionManager} 与受管身份上下文；<b>不</b>声明任何
 * {@code DataSource}、{@code SqlSessionFactory}、{@code MybatisPlusInterceptor} 或第二个事务管理器，
 * 因为「按功能域偷偷造第二个连接池」会让审计、幂等与 journal 落到不同连接上而失去同事务原子性。
 * 旧 JPA/Flyway 运行链路已随 MP 切换移除，启动时再断言一次，防止依赖回归把第二套 ORM 悄悄带回来。
 * English summary: {@code GatewayPersistenceConfiguration} is the only persistence runtime wiring point of the Admin
 * process. The component's {@code EgonColaShardingAutoConfiguration} already owns the process-wide single
 * {@code dataSource} (keeping its single {@code @Primary}); this class only adds the named
 * {@code gatewayTransactionManager} and the managed identity context on top of it. It declares <b>no</b>
 * {@code DataSource}, {@code SqlSessionFactory}, {@code MybatisPlusInterceptor} or second transaction manager, because a
 * second pool per functional domain would split audit, idempotency and journal writes away from one transaction. The
 * legacy JPA/Flyway runtime was removed with the MyBatis-Plus cutover and is asserted again at startup so a dependency
 * regression cannot silently reintroduce a second ORM.
 *
 * 用法 / Usage: 由 {@code GatewayAdminApplication} 的包扫描装配；{@code yuheng.persistence.*} 缺任一项或角色开关
 * 与 Admin 职责不符时直接拒绝启动。
 */
@Slf4j
@RequiredArgsConstructor
@Configuration(value = "gatewayPersistenceConfiguration", proxyBeanMethods = false)
@EnableConfigurationProperties(GatewayPersistenceProperties.class)
public class GatewayPersistenceConfiguration implements SmartInitializingSingleton {

    /** 中文说明：组件唯一数据源的 bean 名，Admin 全部事务都必须绑定它。 English summary: bean name of the component's single datasource, which every Admin transaction must bind. */
    private static final String DATA_SOURCE_BEAN_NAME = "dataSource";

    /** 中文说明：本进程唯一事务管理器的 bean 名。 English summary: bean name of this process's only transaction manager. */
    private static final String TRANSACTION_MANAGER_BEAN_NAME = "gatewayTransactionManager";

    /** 中文说明：被移除的旧 JPA 运行期 bean 名，出现即说明有依赖把 JPA 带了回来。 English summary: bean name of the removed JPA runtime; its presence means a dependency reintroduced JPA. */
    private static final String LEGACY_ENTITY_MANAGER_FACTORY_BEAN_NAME = "entityManagerFactory";

    /** 中文说明：被移除的旧 Flyway 运行期 bean 名；受管 DDL 才是本进程唯一的建表路径。 English summary: bean name of the removed Flyway runtime; managed DDL is this process's only schema path. */
    private static final String LEGACY_FLYWAY_BEAN_NAME = "flyway";

    /** 中文说明：组件侧持久化开关，用于与部署侧受管 DDL 开关比对。 English summary: the component-side persistence switches, compared against the deployment managed-DDL flag. */
    @Qualifier("egon.cola.component.mybatis-plus-top.egon.cola.component.common.mybatis.autoconfigure.EgonColaMybatisPlusProperties")
    private final EgonColaMybatisPlusProperties mybatisPlusProperties;

    /** 中文说明：容器内省入口，仅用于断言单数据源/单会话工厂/单事务管理器拓扑。 English summary: container introspection entry, used only to assert the single datasource/factory/transaction-manager topology. */
    private final ConfigurableListableBeanFactory beanFactory;

    /**
     * 中文说明：把唯一事务管理器绑定到组件唯一的 {@code dataSource}。这里必须显式使用
     * {@link DataSourceTransactionManager}，因为运行期只有 MyBatis-Plus/JDBC 一条语句通路；声明它同时也让 Boot 的
     * {@code @ConditionalOnMissingBean(TransactionManager.class)} 退让，保证「唯一的 TM 就是具名的这一个」，
     * 现有 {@code @Transactional} 与 {@code TransactionTemplate} 无需改名即可落在同一连接上。
     * English summary: Binds the only transaction manager to the component's single {@code dataSource}. It must be an
     * explicit {@link DataSourceTransactionManager} because MyBatis-Plus/JDBC is the only statement path at runtime;
     * declaring it also makes Boot's {@code @ConditionalOnMissingBean(TransactionManager.class)} step aside, so the one
     * and only transaction manager is this named bean and existing {@code @Transactional} plus
     * {@code TransactionTemplate} usages resolve onto the same connection without renaming.
     *
     * 用法 / Usage: 由容器调用一次。/ Invoked once by the container.
     * @param dataSource 参数 组件唯一数据源；parameter the component's single datasource.
     * @return 返回 绑定该数据源的事务管理器；returns the transaction manager bound to that datasource.
     */
    @Bean(TRANSACTION_MANAGER_BEAN_NAME)
    public DataSourceTransactionManager gatewayTransactionManager(
            @Qualifier(DATA_SOURCE_BEAN_NAME) DataSource dataSource) {
        return new DataSourceTransactionManager(dataSource);
    }

    /** The exposure intent and its outbox append join the existing local PRIMARY transaction. */
    @Bean("gatewayExposureTransactionTemplate")
    public TransactionTemplate gatewayExposureTransactionTemplate(
            @Qualifier(TRANSACTION_MANAGER_BEAN_NAME) PlatformTransactionManager transactionManager) {
        var template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);
        return template;
    }

    /**
     * 中文说明：注册部署身份与 MDC 上下文组件，并在此校验部署身份与 Admin 角色是否一致：Admin 是唯一持有受管 DDL
     * 职责的进程，{@code managed-ddl-enabled} 必须与组件侧
     * {@code egon.cola.component.mybatis-plus.ddl.enabled} 同开同关。迁移 Job 启用两者，运行账号关闭两者并验证历史。
     * 放在这个无条件 bean 方法里，是因为条件化 bean
     * 可能整体退场，从而让角色校验被静默跳过。
     * English summary: Registers the deployment identity plus MDC context component and validates here that the
     * deployment identity matches the Admin role: Admin is the only process owning managed DDL, so
     * {@code managed-ddl-enabled} must agree switch-for-switch with the component's
     * {@code egon.cola.component.mybatis-plus.ddl.enabled}. Migration jobs enable both; runtime processes disable both
     * and verify installed history. The check lives in this unconditional bean method because a
     * conditional bean could back off entirely and silently skip the role validation.
     *
     * 用法 / Usage: 由 {@link GatewayPersistenceContextFilter} 经 bean 名
     * {@code gatewayPersistenceContextComponent} 注入。/ Injected by {@link GatewayPersistenceContextFilter} under bean
     * name {@code gatewayPersistenceContextComponent}.
     * @param persistenceProperties 参数 已绑定并校验的部署持久化身份；parameter the bound and validated deployment identity.
     * @return 返回 单企业持久化上下文组件；returns the single-enterprise persistence context component.
     */
    @Bean("gatewayPersistenceContextComponent")
    public GatewayPersistenceContextComponent gatewayPersistenceContextComponent(
            @Qualifier(GatewayPersistenceProperties.BEAN_NAME)
            GatewayPersistenceProperties persistenceProperties) {
        Boolean managedDdlEnabled = persistenceProperties.getManagedDdlEnabled();
        if (managedDdlEnabled == null) {
            throw new EgonColaMybatisPlusConfigurationException("MANAGED_DDL_FLAG_REQUIRED");
        }
        if (managedDdlEnabled.booleanValue() != mybatisPlusProperties.getDdl().isEnabled()) {
            throw new EgonColaMybatisPlusConfigurationException("MANAGED_DDL_FLAG_CONFLICT");
        }
        return new GatewayPersistenceContextComponent(persistenceProperties, mybatisPlusProperties);
    }

    /**
     * 中文说明：把持久化身份过滤器注册到认证链之后（{@link GatewayPersistenceContextFilter#FILTER_ORDER}）。
     * 过滤器本身不是 bean，避免 Boot 以默认顺序重复注册而在认证之前执行。
     * English summary: Registers the persistence identity filter after the authentication chain
     * ({@link GatewayPersistenceContextFilter#FILTER_ORDER}). The filter instance is deliberately not a bean of its own,
     * so Boot cannot also register it at the default order and run it before authentication.
     *
     * 用法 / Usage: 由 Servlet 容器消费。/ Consumed by the servlet container.
     * @param persistenceContext 参数 部署持久化上下文；parameter the deployment persistence context.
     * @return 返回 显式顺序的过滤器注册；returns the explicitly ordered filter registration.
     */
    @Bean("gatewayPersistenceContextFilterRegistration")
    public FilterRegistrationBean<GatewayPersistenceContextFilter> gatewayPersistenceContextFilterRegistration(
            @Qualifier("gatewayPersistenceContextComponent")
            GatewayPersistenceContextComponent persistenceContext) {
        FilterRegistrationBean<GatewayPersistenceContextFilter> registration = new FilterRegistrationBean<>(
                new GatewayPersistenceContextFilter(persistenceContext));
        registration.setName("gatewayPersistenceContextFilter");
        registration.addUrlPatterns("/*");
        registration.setOrder(GatewayPersistenceContextFilter.FILTER_ORDER);
        return registration;
    }

    static final String URL_EXPOSURE_TABLE = "gateway_url_exposure_t0";
    static final String OUTBOX_MESSAGE_TABLE = "egon_cola_outbox_message";
    static final String OUTBOX_HISTORY_TABLE = "ddl_history";
    static final String OUTBOX_QUEUE_MEMBER_TABLE = "egon_cola_outbox_queue_member";
    static final String OUTBOX_QUEUE_LEASE_TABLE = "egon_cola_outbox_queue_lease";
    static final List<String> OUTBOX_TABLES = List.of(OUTBOX_MESSAGE_TABLE, OUTBOX_HISTORY_TABLE,
            OUTBOX_QUEUE_MEMBER_TABLE, OUTBOX_QUEUE_LEASE_TABLE);
    private static final List<String> CONTROL_BUSINESS_TABLES = List.of(
            "gateway_group", "gateway_release", "gateway_release_content",
            "gateway_idempotency_record", "gateway_audit_log");

    /**
     * Registers only the new control table before the component assembles STRATEGY YAML.
     * Supports either a single LOCAL PRIMARY (1x1) or a dedicated control SINGLE PRIMARY paired with explicit
     * tenant shard PRIMARY groups; read/write splitting and XA/NATIVE rules remain rejected.
     */
    public static void prepareUrlExposureControlTopology(EgonColaShardingProperties properties) {
        var resolved = resolveControlTopology(properties);
        String controlPrimary = resolved.controlPrimary();
        List<String> shardGroups = resolved.shardGroups();
        boolean multiPrimary = resolved.multiPrimary();

        Map<String, EgonColaShardingProperties.TableProperties> tables = new LinkedHashMap<>(properties.getTables());
        var existing = tables.get(URL_EXPOSURE_TABLE);
        if (existing != null && (!"SINGLE".equals(existing.type())
                || !controlPrimary.equals(existing.dataSource()) || !"public".equals(existing.schema())
                || existing.shardingColumn() != null && !existing.shardingColumn().isBlank()
                || existing.rootKeyName() != null && !existing.rootKeyName().isBlank()
                || existing.tableColumns() != null && !existing.tableColumns().isEmpty()
                || existing.shardGroups() != null && !existing.shardGroups().isEmpty())) {
            throw new EgonColaMybatisPlusConfigurationException("URL_EXPOSURE_SINGLE_ROUTE_REQUIRED");
        }
        for (var entry : tables.entrySet()) {
            String tableName = entry.getKey();
            var table = entry.getValue();
            if (tableName == null || table == null || table.type() == null) {
                throw new EgonColaMybatisPlusConfigurationException("URL_EXPOSURE_CONTROL_ROUTES_REQUIRED");
            }
            if (tableName.startsWith("gateway_url_exposure") && !URL_EXPOSURE_TABLE.equals(tableName)) {
                throw new EgonColaMybatisPlusConfigurationException("URL_EXPOSURE_SINGLE_ROUTE_REQUIRED");
            }
            boolean sameGroup = multiPrimary
                    ? ("SINGLE".equals(table.type())
                        ? (table.shardGroups() == null || table.shardGroups().isEmpty())
                        : shardGroups.equals(table.shardGroups()))
                    : (table.shardGroups() == null || table.shardGroups().isEmpty()
                        || table.shardGroups().equals(shardGroups));
            boolean primaryTarget = table.dataSource() == null || table.dataSource().isBlank()
                    || controlPrimary.equals(table.dataSource());
            boolean standard = "STANDARD_TENANT_ID".equals(table.type()) && "public".equals(table.schema())
                    && (table.shardingColumn() == null || table.shardingColumn().isBlank()
                        || "tenant_id".equals(table.shardingColumn()));
            boolean single = "SINGLE".equals(table.type()) && controlPrimary.equals(table.dataSource())
                    && ("public".equals(table.schema())
                        || OUTBOX_TABLES.contains(tableName) && "egon_outbox".equals(table.schema()));
            boolean outboxTechnical = OUTBOX_MESSAGE_TABLE.equals(tableName)
                    && "TECHNICAL_GROUP".equals(table.type()) && "egon_outbox".equals(table.schema())
                    && controlPrimary.equals(table.dataSource())
                    && shardGroups.equals(table.shardGroups())
                    && (table.shardingColumn() == null || "shard_slot".equals(table.shardingColumn()));
            boolean outboxTenantSharded = OUTBOX_MESSAGE_TABLE.equals(tableName)
                    && "STANDARD_TENANT_ID".equals(table.type()) && "egon_outbox".equals(table.schema())
                    && (table.dataSource() == null || table.dataSource().isBlank())
                    && "tenant_id".equals(table.shardingColumn())
                    && List.of("tenant_id", "shard_slot").equals(table.tableColumns())
                    && shardGroups.equals(table.shardGroups());
            if (!sameGroup || !primaryTarget || !(standard || single || outboxTechnical || outboxTenantSharded)
                    || CONTROL_BUSINESS_TABLES.contains(tableName) && !standard) {
                throw new EgonColaMybatisPlusConfigurationException("URL_EXPOSURE_CONTROL_ROUTE_MISMATCH");
            }
        }
        tables.putIfAbsent(URL_EXPOSURE_TABLE, new EgonColaShardingProperties.TableProperties(
                "SINGLE", controlPrimary, null, null, null, "public"));
        properties.setTables(tables);
    }

    /** Adds the component-owned outbox schema nodes (SINGLE in 1x1 mode, or tenant-sharded messages + SINGLE coordination in multi-primary mode). */
    public static void prepareExposureOutboxTopology(EgonColaShardingProperties properties) {
        prepareUrlExposureControlTopology(properties);
        var resolved = resolveControlTopology(properties);
        String controlPrimary = resolved.controlPrimary();
        var tables = new LinkedHashMap<>(properties.getTables());
        for (String name : OUTBOX_TABLES) {
            if (OUTBOX_MESSAGE_TABLE.equals(name) && resolved.multiPrimary()) {
                int tablesPerGroup = resolved.tablesPerGroup();
                var expectedSharded = new EgonColaShardingProperties.TableProperties(
                        "STANDARD_TENANT_ID", null, "tenant_id", List.of("tenant_id", "shard_slot"), null,
                        "egon_outbox", resolved.shardGroups(), tablesPerGroup, null, null, null);
                var existing = tables.get(name);
                if (existing != null && !expectedSharded.equals(existing)) {
                    throw new EgonColaMybatisPlusConfigurationException("URL_EXPOSURE_OUTBOX_SINGLE_ROUTE_REQUIRED");
                }
                tables.putIfAbsent(name, expectedSharded);
                continue;
            }
            var expected = new EgonColaShardingProperties.TableProperties("SINGLE", controlPrimary,
                    null, null, null, "egon_outbox");
            var existing = tables.get(name);
            if (existing != null && !expected.equals(existing)) {
                throw new EgonColaMybatisPlusConfigurationException("URL_EXPOSURE_OUTBOX_SINGLE_ROUTE_REQUIRED");
            }
            tables.putIfAbsent(name, expected);
        }
        properties.setTables(tables);
    }

    /** Checks the component's materialized addresses before the managed DDL runner may receive any target. */
    public static void validateUrlExposureControlTopology(EgonColaShardingProperties properties,
                                                         EgonColaShardingTopologyValidator.TopologyBO topology) {
        var resolved = resolveControlTopology(properties);
        String controlPrimary = resolved.controlPrimary();
        Map<String, String> expectedSchemas = new LinkedHashMap<>();
        for (var ds : properties.getDataSources()) {
            expectedSchemas.put(ds.logicalName(), "public");
        }
        if (topology == null || topology.profiles() == null || topology.schemas() == null
                || properties.getTables() == null || !topology.profiles().keySet().equals(properties.getTables().keySet())
                || !expectedSchemas.equals(topology.schemas())) {
            throw new EgonColaMybatisPlusConfigurationException("URL_EXPOSURE_CONTROL_ROUTE_MISMATCH");
        }
        var exposure = topology.profiles().get(URL_EXPOSURE_TABLE);
        if (exposure == null || exposure.kind() != EgonColaRoutingProfileBO.TableKindEnum.SINGLE
                || !singleNode(exposure).equals(new EgonColaPhysicalTargetBO(controlPrimary, "public", URL_EXPOSURE_TABLE))) {
            throw new EgonColaMybatisPlusConfigurationException("URL_EXPOSURE_SINGLE_ROUTE_REQUIRED");
        }
        for (String table : CONTROL_BUSINESS_TABLES) {
            var profile = topology.profiles().get(table);
            validateStandardTenantProfile(table, properties.getTables().get(table), profile, resolved);
        }
        for (var entry : topology.profiles().entrySet()) {
            String tableName = entry.getKey();
            var table = properties.getTables().get(tableName);
            var profile = entry.getValue();
            switch (table.type()) {
                case "STANDARD_TENANT_ID" -> validateStandardTenantProfile(tableName, table, profile, resolved);
                case "SINGLE" -> {
                    var node = singleNode(profile);
                    if (profile.kind() != EgonColaRoutingProfileBO.TableKindEnum.SINGLE
                            || !controlPrimary.equals(node.group())
                            || !table.schema().equals(node.schema())
                            || !tableName.equals(node.table())) {
                        throw new EgonColaMybatisPlusConfigurationException("URL_EXPOSURE_CONTROL_ROUTE_MISMATCH");
                    }
                }
                case "TECHNICAL_GROUP" -> {
                    var node = singleNode(profile);
                    if (profile.kind() != EgonColaRoutingProfileBO.TableKindEnum.TECHNICAL_GROUP
                            || !controlPrimary.equals(node.group())
                            || !table.schema().equals(node.schema())
                            || !tableName.equals(node.table())) {
                        throw new EgonColaMybatisPlusConfigurationException("URL_EXPOSURE_CONTROL_ROUTE_MISMATCH");
                    }
                }
                default -> throw new EgonColaMybatisPlusConfigurationException("URL_EXPOSURE_CONTROL_ROUTE_MISMATCH");
            }
        }
    }

    private static void validateStandardTenantProfile(String tableName,
                                                      EgonColaShardingProperties.TableProperties table,
                                                      EgonColaRoutingProfileBO profile,
                                                      ResolvedControlTopology resolved) {
        if (profile == null || profile.kind() != EgonColaRoutingProfileBO.TableKindEnum.TENANT_LEGACY
                || profile.tenantSlotCount() != 1 || profile.secondaryBucketCount() != 1) {
            throw new EgonColaMybatisPlusConfigurationException("URL_EXPOSURE_CONTROL_ROUTE_MISMATCH");
        }
        int tablesPerGroup = table.tablesPerGroup() != null ? table.tablesPerGroup() : 1;
        List<String> groups = resolved.shardGroups();
        List<EgonColaPhysicalTargetBO> expectedNodes = new java.util.ArrayList<>(groups.size() * tablesPerGroup);
        for (int groupIdx = 0; groupIdx < groups.size(); groupIdx++) {
            for (int localIdx = 0; localIdx < tablesPerGroup; localIdx++) {
                int globalSlot = groupIdx * tablesPerGroup + localIdx;
                expectedNodes.add(new EgonColaPhysicalTargetBO(groups.get(groupIdx), table.schema(), tableName + "_t" + globalSlot));
            }
        }
        List<EgonColaPhysicalTargetBO> actualNodes = profile.actualNodes().values().stream().flatMap(List::stream).toList();
        if (!expectedNodes.equals(actualNodes)) {
            throw new EgonColaMybatisPlusConfigurationException("URL_EXPOSURE_CONTROL_ROUTE_MISMATCH");
        }
    }

    static List<String> shardPrimaryLogicalNames(EgonColaShardingProperties properties) {
        return resolveControlTopology(properties).shardGroups();
    }

    private static ResolvedControlTopology resolveControlTopology(EgonColaShardingProperties properties) {
        if (properties == null || !properties.isEnabled()
                || properties.getMode() != EgonColaShardingProperties.ModeEnum.SHARDING
                || properties.getConfigStyle() != EgonColaShardingProperties.ConfigStyleEnum.STRATEGY
                || !"LOCAL".equals(properties.getTransactionDefaultType())
                || properties.getNativeRulesResource() != null && !properties.getNativeRulesResource().isBlank()
                || properties.getDataSources() == null || properties.getDataSources().isEmpty()) {
            throw new EgonColaMybatisPlusConfigurationException("URL_EXPOSURE_CONTROL_PRIMARY_REQUIRED");
        }
        List<String> allPrimaries = new java.util.ArrayList<>(properties.getDataSources().size());
        for (var ds : properties.getDataSources()) {
            if (ds == null || ds.role() != EgonColaShardingProperties.DataSourceRoleEnum.PRIMARY
                    || ds.name() == null || !ds.name().equals(ds.logicalName())
                    || !"org.postgresql.Driver".equals(ds.driverClassName())
                    || allPrimaries.contains(ds.logicalName())) {
                throw new EgonColaMybatisPlusConfigurationException("URL_EXPOSURE_CONTROL_PRIMARY_REQUIRED");
            }
            allPrimaries.add(ds.logicalName());
        }
        if (allPrimaries.size() == 1) {
            if (properties.getTables() == null || !properties.getTables().keySet().containsAll(CONTROL_BUSINESS_TABLES)) {
                throw new EgonColaMybatisPlusConfigurationException("URL_EXPOSURE_CONTROL_ROUTES_REQUIRED");
            }
            var firstControl = properties.getTables().get(CONTROL_BUSINESS_TABLES.getFirst());
            int tablesPerGroup = firstControl != null && firstControl.tablesPerGroup() != null ? firstControl.tablesPerGroup() : 1;
            return new ResolvedControlTopology(allPrimaries.getFirst(), List.copyOf(allPrimaries), tablesPerGroup, false);
        }
        if (properties.getTables() == null || !properties.getTables().keySet().containsAll(CONTROL_BUSINESS_TABLES)) {
            throw new EgonColaMybatisPlusConfigurationException("URL_EXPOSURE_CONTROL_PRIMARY_REQUIRED");
        }
        var firstControl = properties.getTables().get(CONTROL_BUSINESS_TABLES.getFirst());
        if (firstControl == null || firstControl.shardGroups() == null || firstControl.shardGroups().isEmpty()) {
            throw new EgonColaMybatisPlusConfigurationException("URL_EXPOSURE_CONTROL_PRIMARY_REQUIRED");
        }
        List<String> shardGroups = List.copyOf(firstControl.shardGroups());
        if (!allPrimaries.containsAll(shardGroups)) {
            throw new EgonColaMybatisPlusConfigurationException("URL_EXPOSURE_CONTROL_ROUTE_MISMATCH");
        }
        List<String> nonShardPrimaries = allPrimaries.stream().filter(name -> !shardGroups.contains(name)).toList();
        if (nonShardPrimaries.size() != 1) {
            throw new EgonColaMybatisPlusConfigurationException("URL_EXPOSURE_CONTROL_PRIMARY_REQUIRED");
        }
        int tablesPerGroup = firstControl.tablesPerGroup() != null ? firstControl.tablesPerGroup() : 1;
        return new ResolvedControlTopology(nonShardPrimaries.getFirst(), shardGroups, tablesPerGroup, true);
    }

    private record ResolvedControlTopology(String controlPrimary, List<String> shardGroups, int tablesPerGroup, boolean multiPrimary) {
    }

    private static EgonColaPhysicalTargetBO singleNode(EgonColaRoutingProfileBO profile) {
        var nodes = profile.actualNodes().values().stream().flatMap(List::stream).toList();
        if (profile.tenantSlotCount() != 1 || profile.secondaryBucketCount() != 1 || nodes.size() != 1) {
            throw new EgonColaMybatisPlusConfigurationException("URL_EXPOSURE_CONTROL_ROUTE_MISMATCH");
        }
        return nodes.getFirst();
    }

    @Override
    public void afterSingletonsInstantiated() {
        String[] dataSources = beanFactory.getBeanNamesForType(DataSource.class, false, false);
        String[] factories = beanFactory.getBeanNamesForType(SqlSessionFactory.class, false, false);
        String[] managers = beanFactory.getBeanNamesForType(PlatformTransactionManager.class, false, false);
        if (dataSources.length != 1 || factories.length != 1 || managers.length != 1
                || !beanFactory.containsBean(DATA_SOURCE_BEAN_NAME)
                || !beanFactory.containsBean(TRANSACTION_MANAGER_BEAN_NAME)
                || beanFactory.containsBean(LEGACY_ENTITY_MANAGER_FACTORY_BEAN_NAME)
                || beanFactory.containsBean(LEGACY_FLYWAY_BEAN_NAME)) {
            log.error("admin persistence runtime must expose exactly one dataSource/SqlSessionFactory/transaction "
                            + "manager and no JPA or Flyway runtime, found dataSources={} sqlSessionFactory={} "
                            + "transactionManagers={}",
                    Arrays.toString(dataSources), Arrays.toString(factories), Arrays.toString(managers));
            throw new EgonColaMybatisPlusConfigurationException("PERSISTENCE_RUNTIME_NOT_SINGLE");
        }
    }
}
