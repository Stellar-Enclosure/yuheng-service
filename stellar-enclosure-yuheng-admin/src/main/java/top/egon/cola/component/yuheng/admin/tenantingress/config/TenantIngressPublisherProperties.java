package top.egon.cola.component.yuheng.admin.tenantingress.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;
import top.egon.cola.platform.tianquan.shoubing.contract.ServiceTokenContext;
import top.egon.cola.platform.tianquan.shoubing.starter.ingress.TenantIngressReceiverEnum;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Builder
@Validated
@ConfigurationProperties(TenantIngressPublisherProperties.PREFIX)
public class TenantIngressPublisherProperties {
    public static final String PREFIX = "yuheng.admin.tenant-ingress-publisher";

    private boolean enabled;
    private String environment;
    private String routeNamespace;
    @Builder.Default @Valid private KubernetesProperties kubernetes = new KubernetesProperties();
    @Builder.Default @Valid private ServiceEndpointBO authority = new ServiceEndpointBO();
    @Builder.Default private Map<TenantIngressReceiverEnum, @Valid ServiceEndpointBO> receivers =
            new EnumMap<>(TenantIngressReceiverEnum.class);
    @Builder.Default @Valid private ProbeProperties probe = new ProbeProperties();
    @Builder.Default private Duration pollInterval = Duration.ofSeconds(2);
    @Builder.Default private Duration batchBudget = Duration.ofSeconds(30);

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Builder
    public static class KubernetesProperties {
        private URI apiServer;
        private Path caFile;
        private Path tokenFile;
        @Builder.Default private Duration requestTimeout = Duration.ofSeconds(3);
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Builder
    public static class ServiceEndpointBO {
        private URI url;
        private String controlHost;
        private String sslBundle;
        private String registrationId;
        private String appId;
        private URI issuer;
        private URI audience;
        private ServiceTokenContext context;
        private String controlTenantId;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Builder
    public static class ProbeProperties {
        private String sslBundle;
        @Builder.Default private List<String> gatewayAddresses = List.of();
        @Min(1) @Max(32) @Builder.Default private int maxConcurrency = 4;
        @Builder.Default private Duration requestBudget = Duration.ofSeconds(5);
    }
}
