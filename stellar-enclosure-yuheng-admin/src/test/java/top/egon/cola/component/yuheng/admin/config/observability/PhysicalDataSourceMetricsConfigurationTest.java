package top.egon.cola.component.yuheng.admin.config.observability;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.metrics.micrometer.MicrometerMetricsTrackerFactory;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import top.egon.cola.component.common.mybatis.sharding.EgonColaShardingProperties;
import top.egon.cola.component.common.mybatis.sharding.bootstrap.EgonColaPhysicalDataSourceFactory;

class PhysicalDataSourceMetricsConfigurationTest {
    @Test void preservesTheNativeFactoryMapAndDoesNotOpenOrUnwrapConnections() {
        var original = mock(EgonColaPhysicalDataSourceFactory.class);
        try (var pool = new HikariDataSource()) {
            Map<String,DataSource> expected=Map.of("primary",pool);
            var properties=mock(EgonColaShardingProperties.class);when(original.create(properties)).thenReturn(expected);
            Object wrapped=PhysicalDataSourceMetricsConfiguration.poolMetrics()
                    .postProcessAfterInitialization(original,"egonColaPhysicalDataSourceFactory");
            assertThat(wrapped).isInstanceOf(EgonColaPhysicalDataSourceFactory.class);
            assertThat(((EgonColaPhysicalDataSourceFactory)wrapped).create(properties)).isSameAs(expected);
            assertThat(pool.getMetricsTrackerFactory()).isInstanceOf(MicrometerMetricsTrackerFactory.class);
            assertThat(pool.isRunning()).isFalse();verify(original,times(1)).create(same(properties));
            verifyNoMoreInteractions(original);
        }
    }
    @Test void keepsExistingTrackerAndOriginalFailure() {
        var original=mock(EgonColaPhysicalDataSourceFactory.class);var properties=mock(EgonColaShardingProperties.class);
        try(var pool=new HikariDataSource()) {
            var tracker=new MicrometerMetricsTrackerFactory(io.micrometer.core.instrument.Metrics.globalRegistry);pool.setMetricsTrackerFactory(tracker);
            when(original.create(properties)).thenReturn(Map.of("primary",pool));
            var wrapped=(EgonColaPhysicalDataSourceFactory)PhysicalDataSourceMetricsConfiguration.poolMetrics().postProcessAfterInitialization(original,"egonColaPhysicalDataSourceFactory");
            wrapped.create(properties);assertThat(pool.getMetricsTrackerFactory()).isSameAs(tracker);
            RuntimeException failure=new IllegalStateException("original bootstrap error");when(original.create(properties)).thenThrow(failure);
            assertThatThrownBy(()->wrapped.create(properties)).isSameAs(failure);
        }
    }
    @Test void optInAndExactFactoryNameLimitTheScope() {
        Object other=new Object();assertThat(PhysicalDataSourceMetricsConfiguration.poolMetrics().postProcessAfterInitialization(other,"other")).isSameAs(other);
        new ApplicationContextRunner().withUserConfiguration(PhysicalDataSourceMetricsConfiguration.class)
                .run(context->assertThat(context).doesNotHaveBean("physicalDataSourceMetricsPostProcessor"));
        new ApplicationContextRunner().withUserConfiguration(PhysicalDataSourceMetricsConfiguration.class)
                .withPropertyValues("stellar.observability.pool-metrics.enabled=true")
                .run(context->assertThat(context).hasBean("physicalDataSourceMetricsPostProcessor"));
    }
}
