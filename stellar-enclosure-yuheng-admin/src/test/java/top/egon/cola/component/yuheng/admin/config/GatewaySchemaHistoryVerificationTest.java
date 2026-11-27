package top.egon.cola.component.yuheng.admin.config;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import top.egon.cola.component.common.mybatis.ddl.EgonColaDdlManifestBO;
import top.egon.cola.component.common.mybatis.ddl.EgonColaDdlTargetBO;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GatewaySchemaHistoryVerificationTest {
    private static final String CHECKSUM = "a".repeat(64);
    private static final String FINGERPRINT = "b".repeat(64);
    private final DataSource source = mock(DataSource.class);
    private final Connection connection = mock(Connection.class);
    private final PreparedStatement statement = mock(PreparedStatement.class);
    private final ResultSet rows = mock(ResultSet.class);
    private final EgonColaDdlTargetBO target = new EgonColaDdlTargetBO("primary", "public",
            EgonColaDdlTargetBO.RoleEnum.SHARD, source,
            new EgonColaDdlManifestBO("web", List.of(new EgonColaDdlManifestBO.ScriptBO(
                    "20261117_004", "db/egon-mp/20261117_004_schema.sql", CHECKSUM))),
            FINGERPRINT, Set.of("c".repeat(64)));

    @BeforeEach
    void installedHistory() throws Exception {
        when(source.getConnection()).thenReturn(connection);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        when(statement.executeQuery()).thenReturn(rows);
        when(rows.next()).thenReturn(true, false);
        when(rows.getString(1)).thenReturn("db/egon-mp/20261117_004_schema.sql");
        when(rows.getString(2)).thenReturn("SQL");
        when(rows.getString(3)).thenReturn("20261117_004");
        when(rows.getString(4)).thenReturn(CHECKSUM);
        when(rows.getString(5)).thenReturn(FINGERPRINT);
        when(rows.getLong(6)).thenReturn(0L);
    }

    @Test
    void completeHistoryIsVerifiedWithoutAnyWriteOrCommit() throws Exception {
        assertThatCode(() -> GatewayManagedDdlFactory.verifyInstalledSchema(target)).doesNotThrowAnyException();
        verify(connection).setReadOnly(true);
        verify(connection).rollback();
        verify(connection, never()).commit();
        verify(statement, never()).executeUpdate();
    }

    @Test
    void pendingMigrationIsRejected() throws Exception {
        when(rows.next()).thenReturn(false);
        assertThatThrownBy(() -> GatewayManagedDdlFactory.verifyInstalledSchema(target))
                .hasMessage("SCHEMA_MIGRATION_REQUIRED");
        verify(connection).rollback();
    }

    @Test
    void checksumDriftIsRejected() throws Exception {
        when(rows.getString(4)).thenReturn("d".repeat(64));
        assertThatThrownBy(() -> GatewayManagedDdlFactory.verifyInstalledSchema(target))
                .hasMessage("SCHEMA_HISTORY_MISMATCH");
        verify(connection).rollback();
    }

    @Test
    void previousTopologyStillRequiresItsAdditiveMigration() throws Exception {
        when(rows.getString(5)).thenReturn("c".repeat(64));
        assertThatThrownBy(() -> GatewayManagedDdlFactory.verifyInstalledSchema(target))
                .hasMessage("SCHEMA_MIGRATION_REQUIRED");
    }

    @Test
    void futureHistoryAndWrongTechnicalTenantAreRejected() throws Exception {
        when(rows.getLong(6)).thenReturn(9L);
        assertThatThrownBy(() -> GatewayManagedDdlFactory.verifyInstalledSchema(target))
                .hasMessage("SCHEMA_HISTORY_MISMATCH");
        when(rows.getLong(6)).thenReturn(0L);
        when(rows.next()).thenReturn(true, true, false);
        assertThatThrownBy(() -> GatewayManagedDdlFactory.verifyInstalledSchema(target))
                .hasMessage("SCHEMA_HISTORY_MISMATCH");
    }

    @Test
    void onlyExplicitMigrationInvocationIsAccepted() {
        assertThatCode(() -> GatewayPersistenceMigrationCli.requireInvocation(new String[]{"migrate-only"}))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> GatewayPersistenceMigrationCli.requireInvocation(new String[]{"migrate-only", "extra"}))
                .hasMessage("USAGE: migrate-only");
        assertThatThrownBy(() -> GatewayPersistenceMigrationCli.requireInvocation(new String[]{}))
                .hasMessage("USAGE: migrate-only");
    }
}
