package top.egon.cola.component.yuheng.admin.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.LinkedHashSet;
import java.util.TreeMap;
import java.sql.SQLException;
import javax.sql.DataSource;
import lombok.extern.slf4j.Slf4j;
import org.apache.shardingsphere.driver.api.yaml.YamlShardingSphereDataSourceFactory;
import org.apache.shardingsphere.driver.jdbc.core.datasource.ShardingSphereDataSource;
import org.apache.shardingsphere.infra.metadata.database.ShardingSphereDatabase;
import org.apache.shardingsphere.infra.metadata.database.schema.builder.GenericSchemaBuilder;
import org.apache.shardingsphere.infra.metadata.database.schema.builder.GenericSchemaBuilderMaterial;
import org.apache.shardingsphere.infra.metadata.database.schema.model.ShardingSphereSchema;
import org.apache.shardingsphere.mode.manager.ContextManager;
import org.springframework.beans.factory.annotation.Qualifier;
import top.egon.cola.component.common.mybatis.ddl.EgonColaDdlManifestBO;
import top.egon.cola.component.common.mybatis.ddl.EgonColaDdlResult;
import top.egon.cola.component.common.mybatis.ddl.EgonColaDdlTargetBO;
import top.egon.cola.component.common.mybatis.ddl.EgonColaPostgreDdlRunner;
import top.egon.cola.component.common.mybatis.exception.EgonColaMybatisPlusConfigurationException;
import top.egon.cola.component.common.mybatis.sharding.EgonColaShardingProperties;
import top.egon.cola.component.common.mybatis.sharding.bootstrap.EgonColaShardingDataSourceBootstrapper;
import top.egon.cola.component.common.mybatis.sharding.bootstrap.EgonColaShardingTopologyValidator;
import top.egon.cola.component.outbox.migration.OutboxManagedDdlInitializer;
import top.egon.cola.component.outbox.migration.OutboxLogicalDataSourceFactory;
import top.egon.cola.component.outbox.autoconfigure.OutboxMpStorageProperties;

/**
 * 中文说明：{@code GatewayManagedDdlConfiguration} 提供的组件扩展点实现：在组件已经建好物理连接池并校验过 YAML 之后、
 * 逻辑数据源创建<b>之前</b>，先把受管 DDL 跑完，只有全部目标成功才把创建逻辑数据源的工作交回组件原厂的
 * {@link YamlShardingSphereDataSourceFactory}。拓扑不重新发明：再次调用组件 {@link EgonColaShardingTopologyValidator}
 * 得到同一份 profiles/schema/fingerprint，因此绝不自行拼接 hash 算法，也不复制 bootstrapper。
 * English summary: The component extension point contributed by {@code GatewayManagedDdlConfiguration}: once the component
 * has built the physical pools and validated the YAML, and <b>before</b> the logical datasource exists, the managed DDL is
 * executed to completion and only then is logical-datasource creation handed back to the component's own
 * {@link YamlShardingSphereDataSourceFactory}. The topology is never re-derived locally — the component
 * {@link EgonColaShardingTopologyValidator} is invoked again to obtain the same profiles/schema/fingerprint, so no
 * fingerprint hashing algorithm is reinvented and no bootstrapper copy is made.
 *
 * 用法 / Usage: 仅由 {@code GatewayManagedDdlConfiguration} 以 {@code egonColaShardingLogicalDataSourceFactory} 名义装配；
 * 业务代码不得直接调用。失败一律向上抛出以 fail-closed 启动，空库外的未知 schema 由 runner 拒绝而不是本机修复。
 */
@Slf4j
public final class GatewayManagedDdlFactory implements EgonColaShardingDataSourceBootstrapper.LogicalDataSourceFactory {

    private static final String MANIFEST_RESOURCE = "db/egon-mp/repository-manifest.json";

    private final EgonColaShardingProperties shardingProperties;
    private final ObjectMapper objectMapper;
    private final GatewayPersistenceProperties persistenceProperties;
    @Qualifier("egonColaShardingTopologyValidator")
    private final EgonColaShardingTopologyValidator topologyValidator;
    @Qualifier("egonColaPostgreDdlRunner")
    private final EgonColaPostgreDdlRunner ddlRunner;
    private final OutboxManagedDdlInitializer outboxInitializer;
    private final OutboxLogicalDataSourceFactory outboxPolicy;

    public GatewayManagedDdlFactory(EgonColaShardingProperties shardingProperties, ObjectMapper objectMapper,
                                    GatewayPersistenceProperties persistenceProperties,
                                    EgonColaShardingTopologyValidator topologyValidator, EgonColaPostgreDdlRunner ddlRunner) {
        this(shardingProperties, objectMapper, persistenceProperties, topologyValidator, ddlRunner, null, null);
    }

    public GatewayManagedDdlFactory(EgonColaShardingProperties shardingProperties, ObjectMapper objectMapper,
                                    GatewayPersistenceProperties persistenceProperties,
                                    EgonColaShardingTopologyValidator topologyValidator, EgonColaPostgreDdlRunner ddlRunner,
                                    OutboxManagedDdlInitializer outboxInitializer, OutboxMpStorageProperties outboxStorage) {
        // The legacy constructor supports non-running Step23 probes; latest runtime creation always needs the initializer.
        GatewayPersistenceConfiguration.prepareUrlExposureControlTopology(shardingProperties);
        if (outboxInitializer != null) {
            if (outboxStorage == null
                    || outboxStorage.isAutoInitializeDdl() != Boolean.TRUE.equals(persistenceProperties.getManagedDdlEnabled())
                    || outboxStorage.isMigrationMode()
                    || !"sqlSessionFactory".equals(outboxStorage.getSqlSessionFactoryBeanName())
                    || !"db/egon-outbox-mp/manifest.json".equals(outboxStorage.getManifestResource())
                    || outboxStorage.getPreviousRouteFingerprints() == null || !outboxStorage.getPreviousRouteFingerprints().isEmpty()) {
                throw new EgonColaMybatisPlusConfigurationException("URL_EXPOSURE_OUTBOX_STORAGE_REQUIRED");
            }
            GatewayPersistenceConfiguration.prepareExposureOutboxTopology(shardingProperties);
        }
        this.shardingProperties = shardingProperties;
        this.objectMapper = objectMapper;
        this.persistenceProperties = persistenceProperties;
        this.topologyValidator = topologyValidator;
        this.ddlRunner = ddlRunner;
        this.outboxInitializer = outboxInitializer;
        this.outboxPolicy = outboxInitializer == null ? null : new OutboxLogicalDataSourceFactory(outboxInitializer);
    }

    @Override
    public DataSource create(Map<String, DataSource> physical, byte[] yaml) throws Exception {
        byte[] prepared = prepareSchema(physical, yaml);
        DataSource dataSource = YamlShardingSphereDataSourceFactory.createDataSource(physical, prepared);
        ensureNonDefaultSchemaTablesLoaded(dataSource, shardingProperties);
        return dataSource;
    }

    /**
     * ShardingSphere 5.5 {@code SchemaMetaDataUtils.addOneActualTableDataNode} filters {@code actualDataNodes}
     * against {@code defaultSchemaName} ("public"). In multi-primary deployments where {@code controlPrimary} does not
     * host tenant-sharded {@code egon_outbox.egon_cola_outbox_message_t0..tN}, explicitly rebuild any missing
     * non-default schema tables with {@code defaultSchemaName = table.schema()}.
     */
    public static void ensureNonDefaultSchemaTablesLoaded(
            DataSource dataSource, EgonColaShardingProperties shardingProperties) throws Exception {
        if (!(dataSource instanceof ShardingSphereDataSource shardingDataSource)
                || shardingProperties == null
                || shardingProperties.getTables() == null) {
            return;
        }
        Field cmField = ShardingSphereDataSource.class.getDeclaredField("contextManager");
        cmField.setAccessible(true);
        ContextManager contextManager = (ContextManager) cmField.get(shardingDataSource);
        Field dbNameField = ShardingSphereDataSource.class.getDeclaredField("databaseName");
        dbNameField.setAccessible(true);
        String databaseName = (String) dbNameField.get(shardingDataSource);
        ShardingSphereDatabase database = contextManager.getDatabase(databaseName);
        if (database == null) {
            return;
        }
        for (Map.Entry<String, EgonColaShardingProperties.TableProperties> entry : shardingProperties.getTables().entrySet()) {
            String tableName = entry.getKey();
            EgonColaShardingProperties.TableProperties tableProps = entry.getValue();
            String schemaName = tableProps == null ? null : tableProps.schema();
            if (schemaName == null || schemaName.isBlank() || "public".equalsIgnoreCase(schemaName)) {
                continue;
            }
            ShardingSphereSchema existingSchema = database.getSchema(schemaName);
            if (existingSchema != null && existingSchema.containsTable(tableName)) {
                continue;
            }
            GenericSchemaBuilderMaterial material = new GenericSchemaBuilderMaterial(
                    database.getResourceMetaData().getStorageUnits(),
                    database.getRuleMetaData().getRules(),
                    contextManager.getMetaDataContexts().getMetaData().getProps(),
                    schemaName);
            Map<String, ShardingSphereSchema> loaded = GenericSchemaBuilder.build(
                    Collections.singleton(tableName), database.getProtocolType(), material);
            ShardingSphereSchema builtSchema = loaded.get(schemaName);
            if (builtSchema != null && builtSchema.containsTable(tableName)) {
                if (existingSchema == null) {
                    database.addSchema(builtSchema);
                } else {
                    existingSchema.putTable(builtSchema.getTable(tableName));
                }
                log.info("loaded non-default schema table metadata into ShardingSphere: schema={} table={}",
                        schemaName, tableName);
            }
        }
    }

    /** Prepares the same schema for a one-shot migration without starting the application or a logical datasource. */
    public byte[] prepareSchema(Map<String, DataSource> physical, byte[] yaml) throws SQLException {
        // 期望版本/摘要先于拓扑与任何连接动作校验：配置错配是部署错误，不该表现为一次半途而废的 DDL 尝试。
        // The expected version/checksum is checked before the topology and any connection work: a mis-deployment is a
        // configuration error and must not surface as a half-executed DDL attempt.
        EgonColaDdlManifestBO manifest = readManifest();
        requireExpectedScript(manifest);
        var topology = topologyValidator.validate(shardingProperties, yaml);
        GatewayPersistenceConfiguration.validateUrlExposureControlTopology(shardingProperties, topology);
        if (outboxInitializer == null) {
            throw new EgonColaMybatisPlusConfigurationException("URL_EXPOSURE_OUTBOX_INITIALIZER_REQUIRED");
        }
        var targets = targets(physical, topology, manifest);
        if (Boolean.TRUE.equals(persistenceProperties.getManagedDdlEnabled())) {
            ddlRunner.run(targets).stream()
                    .filter(result -> EgonColaDdlResult.StatusEnum.APPLIED.equals(result.status()))
                    .forEach(result -> log.info("managed ddl applied alias={} schema={} version={}",
                            result.alias(), result.schema(), result.version()));
        } else {
            for (var target : targets) {
                verifyInstalledSchema(target);
            }
        }
        outboxInitializer.initialize(physical, topology.yaml());
        return topology.yaml();
    }

    /** Runtime credentials only read history; a pending, changed or foreign schema must be migrated separately. */
    static void verifyInstalledSchema(EgonColaDdlTargetBO target) throws SQLException {
        try (var connection = target.dataSource().getConnection()) {
            connection.setReadOnly(true);
            connection.setAutoCommit(false);
            try (var statement = connection.prepareStatement(
                    "SELECT script,type,version,checksum,route_fingerprint,tenant_id FROM "
                            + target.getDdlGenerator().getDdlHistory() + " ORDER BY version")) {
                statement.setQueryTimeout(30);
                try (var rows = statement.executeQuery()) {
                    int installed = 0;
                    String latestFingerprint = null;
                    while (rows.next()) {
                        if (installed >= target.manifest().scripts().size()) {
                            throw new IllegalStateException("SCHEMA_HISTORY_MISMATCH");
                        }
                        var script = target.manifest().scripts().get(installed++);
                        String fingerprint = rows.getString(5);
                        if (!script.path().equals(rows.getString(1)) || !"SQL".equals(rows.getString(2))
                                || !script.version().equals(rows.getString(3))
                                || !script.sha256().equals(rows.getString(4)) || rows.getLong(6) != 0
                                || !(target.routeFingerprint().equals(fingerprint)
                                    || target.compatibleRouteFingerprints().contains(fingerprint))) {
                            throw new IllegalStateException("SCHEMA_HISTORY_MISMATCH");
                        }
                        latestFingerprint = fingerprint;
                    }
                    if (installed != target.manifest().scripts().size()
                            || !target.routeFingerprint().equals(latestFingerprint)) {
                        throw new IllegalStateException("SCHEMA_MIGRATION_REQUIRED");
                    }
                }
            } finally {
                connection.rollback();
            }
        }
    }

    @Override
    public boolean permitsPrimaryRead(net.sf.jsqlparser.statement.select.Select select) {
        return outboxPolicy != null && outboxPolicy.permitsPrimaryRead(select);
    }

    @Override
    public void validateLogicalSql(String sql) throws java.sql.SQLException {
        if (outboxPolicy != null) { outboxPolicy.validateLogicalSql(sql); }
    }

    @Override
    public boolean enforceSingleWriteGroup() { return outboxPolicy != null && outboxPolicy.enforceSingleWriteGroup(); }

    private EgonColaDdlManifestBO readManifest() {
        try (InputStream manifestStream = getClass().getClassLoader().getResourceAsStream(MANIFEST_RESOURCE)) {
            if (manifestStream == null) {
                throw new EgonColaMybatisPlusConfigurationException("DDL_MANIFEST_MISSING");
            }
            return objectMapper.readValue(manifestStream, EgonColaDdlManifestBO.class);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private void requireExpectedScript(EgonColaDdlManifestBO manifest) {
        EgonColaDdlManifestBO.ScriptBO head = manifest.scripts().get(manifest.scripts().size() - 1);
        if (!head.version().equals(persistenceProperties.getExpectedSchemaVersion())
                || !head.sha256().equals(persistenceProperties.getExpectedSchemaSha256())) {
            throw new EgonColaMybatisPlusConfigurationException("SCHEMA_MANIFEST_MISMATCH");
        }
    }

    private List<EgonColaDdlTargetBO> targets(Map<String, DataSource> physical,
                                              EgonColaShardingTopologyValidator.TopologyBO topology,
                                              EgonColaDdlManifestBO manifest) {
        // Only the exact V003 and V002 additive predecessors explain earlier fingerprints; existing nodes remain fixed.
        var precedingProfiles = new TreeMap<>(topology.profiles());
        GatewayPersistenceConfiguration.OUTBOX_TABLES.forEach(precedingProfiles::remove);
        Set<String> preceding = new LinkedHashSet<>();
        preceding.add(EgonColaShardingTopologyValidator.fingerprint(precedingProfiles, topology.schemas()));
        precedingProfiles.remove(GatewayPersistenceConfiguration.URL_EXPOSURE_TABLE);
        preceding.add(EgonColaShardingTopologyValidator.fingerprint(precedingProfiles, topology.schemas()));
        Set<String> shardPrimaryLogicalNames = Set.copyOf(GatewayPersistenceConfiguration.shardPrimaryLogicalNames(shardingProperties));
        List<EgonColaDdlTargetBO> targets = new ArrayList<>();
        for (EgonColaShardingProperties.PhysicalDataSourceProperties dataSource : shardingProperties.getDataSources()) {
            if (!EgonColaShardingProperties.DataSourceRoleEnum.PRIMARY.equals(dataSource.role())
                    || !shardPrimaryLogicalNames.contains(dataSource.logicalName())) {
                continue;
            }
            DataSource physicalDataSource = physical.get(dataSource.name());
            String schema = topology.schemas().get(dataSource.logicalName());
            if (physicalDataSource == null || schema == null) {
                throw new EgonColaMybatisPlusConfigurationException("DDL_PRIMARY_TARGET_UNRESOLVED");
            }
            targets.add(new EgonColaDdlTargetBO(dataSource.name(), schema,
                    EgonColaDdlTargetBO.RoleEnum.SHARD, physicalDataSource, manifest, topology.fingerprint(), preceding));
        }
        if (targets.isEmpty()) {
            throw new EgonColaMybatisPlusConfigurationException("DDL_PRIMARY_TARGET_UNRESOLVED");
        }
        return List.copyOf(targets);
    }
}
