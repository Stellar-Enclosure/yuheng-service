package top.egon.cola.component.yuheng.mcp.engine.bootstrap.config;

import org.junit.jupiter.api.Test;
import org.redisson.config.SslVerificationMode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class McpRedisConfigurationTest {
    @Test
    void existingSingleServerConfigurationIsPreserved() {
        var config = McpGatewayEngineConfiguration.redisConfiguration("redis://127.0.0.1:6379", 2, "fixture", "", "");
        assertThat(config.useSingleServer().getAddress()).isEqualTo("redis://127.0.0.1:6379");
        assertThat(config.useSingleServer().getDatabase()).isEqualTo(2);
        assertThat(config.useSingleServer().getPassword()).isEqualTo("fixture");
    }

    @Test
    void clusterUsesTheScopedAclAndStrictTlsDefaults() {
        var config = McpGatewayEngineConfiguration.redisConfiguration("unused", 0, "fixture", "stellar-test-app",
                "rediss://redis-one.test:6379, rediss://redis-two.test:6379");
        var server = config.useClusterServers();
        assertThat(server.getNodeAddresses()).containsExactly("rediss://redis-one.test:6379", "rediss://redis-two.test:6379");
        assertThat(server.getUsername()).isEqualTo("stellar-test-app");
        assertThat(server.getPassword()).isEqualTo("fixture");
        assertThat(server.getSslVerificationMode()).isEqualTo(SslVerificationMode.STRICT);
    }

    @Test
    void clusterRejectsASelectedDatabase() {
        assertThatThrownBy(() -> McpGatewayEngineConfiguration.redisConfiguration("unused", 1, "fixture", "app",
                "rediss://redis-one.test:6379")).hasMessage("MCP_REDIS_CLUSTER_DATABASE_ZERO_REQUIRED");
    }
}
