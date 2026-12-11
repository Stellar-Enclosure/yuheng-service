package top.egon.cola.component.yuheng.admin.tenantingress.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import jakarta.validation.groups.ConvertGroup;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;
import top.egon.cola.platform.tianquan.shoubing.contract.ServiceTokenContext;
import top.egon.cola.platform.tianquan.shoubing.starter.ingress.TenantIngressFormats;
import top.egon.cola.platform.tianquan.shoubing.starter.ingress.TenantIngressReceiverEnum;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Builder
@Validated
@ConfigurationProperties(prefix = TenantIngressPublisherProperties.PREFIX, ignoreUnknownFields = false)
public class TenantIngressPublisherProperties {
    public static final String PREFIX = "yuheng.admin.tenant-ingress-publisher";
    private static final String DNS_LABEL = "[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?";
    private static final String CONTROL_DNS = DNS_LABEL + "(?:[.]" + DNS_LABEL + ")+";
    private static final String REGISTRATION = "[A-Za-z0-9._-]{1,128}";
    private static final String APPLICATION_ID = "[A-Za-z0-9:._@-]{1,128}";
    private static final String AUTHORITY_PATH = "/internal/v1/tenant-ingress/route-publications:resolve";

    public interface Enabled { }
    public interface TokenEndpoint { }
    public interface Authority extends TokenEndpoint { }
    public interface Receiver extends TokenEndpoint { }

    private boolean enabled;
    @NotBlank(groups = Enabled.class) @Pattern(regexp = "test", groups = Enabled.class)
    private String environment;
    @NotBlank(groups = Enabled.class) @Size(max = 63, groups = Enabled.class)
    @Pattern(regexp = "(?:stellar-tenant-entry|ziwei|tianshi|taiwei)-[a-z0-9](?:[a-z0-9-]*[a-z0-9])?", groups = Enabled.class)
    private String routeNamespace;
    @Builder.Default @NotNull(groups = Enabled.class) @Valid
    private KubernetesProperties kubernetes = new KubernetesProperties();
    @Builder.Default @NotNull(groups = Enabled.class) @Valid @ConvertGroup(from = Enabled.class, to = Authority.class)
    private ServiceEndpointBO authority = new ServiceEndpointBO();
    @Builder.Default @NotNull(groups = Enabled.class)
    private Map<TenantIngressReceiverEnum, @NotNull(groups = Enabled.class) @Valid
            @ConvertGroup(from = Enabled.class, to = Receiver.class) ServiceEndpointBO> receivers =
            new EnumMap<>(TenantIngressReceiverEnum.class);
    @Builder.Default @NotNull(groups = Enabled.class) @Valid
    private ProbeProperties probe = new ProbeProperties();
    @Builder.Default private Duration pollInterval = Duration.ofSeconds(2);
    @Builder.Default private Duration batchBudget = Duration.ofSeconds(30);

    @AssertTrue(groups = Enabled.class)
    public boolean isReceiverCoverageExact() {
        return receivers != null && receivers.keySet().equals(EnumSet.allOf(TenantIngressReceiverEnum.class));
    }

    @AssertTrue(groups = Enabled.class)
    public boolean isPublisherTimingValid() {
        return within(pollInterval, Duration.ofSeconds(60)) && within(batchBudget, Duration.ofSeconds(60));
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Builder
    public static class KubernetesProperties {
        @NotNull(groups = Enabled.class) private URI apiServer;
        @NotNull(groups = Enabled.class) private Path caFile;
        @NotNull(groups = Enabled.class) private Path tokenFile;
        @Builder.Default private Duration requestTimeout = Duration.ofSeconds(3);

        @AssertTrue(groups = Enabled.class)
        public boolean isTransportValid() {
            return https(apiServer) && (apiServer.getRawPath().isEmpty() || "/".equals(apiServer.getRawPath()))
                    && caFile != null && caFile.isAbsolute() && tokenFile != null && tokenFile.isAbsolute()
                    && within(requestTimeout, Duration.ofSeconds(30));
        }
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Builder
    public static class ServiceEndpointBO {
        @NotNull(groups = Authority.class) private URI url;
        @NotBlank(groups = Receiver.class) @Size(max = 253, groups = Receiver.class)
        @Pattern(regexp = CONTROL_DNS, groups = Receiver.class) private String controlHost;
        @NotBlank(groups = TokenEndpoint.class) @Pattern(regexp = REGISTRATION, groups = TokenEndpoint.class)
        private String sslBundle;
        @NotBlank(groups = TokenEndpoint.class) @Pattern(regexp = REGISTRATION, groups = TokenEndpoint.class)
        private String registrationId;
        @NotBlank(groups = TokenEndpoint.class) @Pattern(regexp = APPLICATION_ID, groups = TokenEndpoint.class)
        private String appId;
        @NotNull(groups = TokenEndpoint.class) private URI issuer;
        @NotNull(groups = TokenEndpoint.class) private URI audience;
        @NotNull(groups = TokenEndpoint.class) private ServiceTokenContext context;
        private String controlTenantId;

        @AssertTrue(groups = Authority.class)
        public boolean isAuthorityUrlValid() {
            return https(url) && AUTHORITY_PATH.equals(url.getRawPath());
        }

        @AssertTrue(groups = TokenEndpoint.class)
        public boolean isControlIdentityValid() {
            if (!https(issuer) || !https(audience) || TenantIngressFormats.humanIssuer(issuer) || context == null) return false;
            if (context == ServiceTokenContext.PLATFORM) {
                return (controlTenantId == null || controlTenantId.isEmpty()) && "/platform".equals(issuer.getRawPath());
            }
            try {
                TenantIngressFormats.positiveLong(controlTenantId);
                return ("/tenants/" + controlTenantId).equals(issuer.getRawPath());
            } catch (IllegalArgumentException invalid) {
                return false;
            }
        }
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Builder
    public static class ProbeProperties {
        @NotBlank(groups = Enabled.class) @Pattern(regexp = REGISTRATION, groups = Enabled.class) private String sslBundle;
        @Builder.Default @NotNull(groups = Enabled.class) @Size(min = 1, max = 16, groups = Enabled.class)
        private List<@NotBlank(groups = Enabled.class) @Pattern(regexp = "[0-9a-fA-F:.]+", groups = Enabled.class) String>
                gatewayAddresses = List.of();
        @Min(value = 1, groups = Enabled.class) @Max(value = 32, groups = Enabled.class)
        @Builder.Default private int maxConcurrency = 4;
        @Builder.Default private Duration requestBudget = Duration.ofSeconds(5);

        @AssertTrue(groups = Enabled.class)
        public boolean isBudgetValid() { return within(requestBudget, Duration.ofSeconds(5)); }
    }

    private static boolean within(Duration value, Duration maximum) {
        return value != null && value.isPositive() && value.compareTo(maximum) <= 0;
    }

    private static boolean https(URI value) {
        return value != null && "https".equals(value.getScheme()) && value.getHost() != null && value.getRawUserInfo() == null
                && value.getRawFragment() == null && value.getRawQuery() == null && value.equals(value.normalize())
                && value.getPort() != 0 && value.getPort() <= 65535;
    }
}
