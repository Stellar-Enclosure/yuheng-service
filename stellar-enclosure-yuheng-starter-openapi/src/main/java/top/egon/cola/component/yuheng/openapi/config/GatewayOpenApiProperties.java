package top.egon.cola.component.yuheng.openapi.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;
import top.egon.cola.component.yuheng.contract.reporting.openapi.GatewayOpenApiPushReportDTO;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Typed Provider-side OpenAPI governance and startup push configuration.
 */
@Validated
@ConfigurationProperties("egon.cola.component.yuheng.openapi")
public class GatewayOpenApiProperties {

    private boolean enabled;

    @Size(max = GatewayOpenApiPushReportDTO.MAX_GROUPS)
    private List<String> publishedGroups = new ArrayList<>();

    private String bizCode;

    private String applicationCode;

    private String applicationName;

    private String env = "local";

    private String namespace = "default";

    private String artifactVersion = "0.0.1";

    private String buildId = "local";

    private String instanceId;

    /** Retained only for backwards-compatible YAML binding; unused in push mode. */
    @Deprecated(since = "0.0.3", forRemoval = false)
    private String resourceUri;

    @Valid
    private Reporting reporting = new Reporting();

    /**
     * Validates and normalizes all values required by an enabled provider.
     */
    public void validate() {
        if (!enabled) {
            return;
        }
        bizCode = required(bizCode, "bizCode", 128);
        applicationCode = required(applicationCode, "applicationCode", 128);
        artifactVersion = required(
                artifactVersion,
                "artifactVersion",
                GatewayOpenApiPushReportDTO.MAX_ARTIFACT_VERSION_LENGTH
        );
        buildId = required(
                buildId,
                "buildId",
                GatewayOpenApiPushReportDTO.MAX_BUILD_ID_LENGTH
        );
        publishedGroups = new ArrayList<>(
                GatewayOpenApiPushReportDTO.normalizeGroups(publishedGroups)
        );
    }

    /**
     * Validates all transport and metadata fields required for startup push.
     */
    public void validateReporting() {
        validate();
        if (!isReportingEnabled()) {
            return;
        }
        if (applicationName == null || applicationName.isBlank()) {
            applicationName = applicationCode;
        } else {
            applicationName = required(applicationName, "applicationName", 256);
        }
        env = required(env, "env", 64);
        namespace = required(namespace, "namespace", 128);
        if (instanceId == null || instanceId.isBlank()) {
            String host = System.getenv("HOSTNAME");
            instanceId = (host == null || host.isBlank())
                    ? applicationCode + "-local"
                    : host.trim();
        } else {
            instanceId = required(instanceId, "instanceId", 256);
        }
        reporting.validate();
    }

    public boolean isReportingEnabled() {
        if (!enabled || reporting == null) {
            return false;
        }
        if (reporting.getEnabled() != null) {
            return reporting.getEnabled();
        }
        return reporting.getAdminBaseUrl() != null
                && !reporting.getAdminBaseUrl().isBlank();
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public List<String> getPublishedGroups() {
        return List.copyOf(publishedGroups);
    }

    public void setPublishedGroups(List<String> publishedGroups) {
        this.publishedGroups = publishedGroups == null
                ? new ArrayList<>()
                : new ArrayList<>(publishedGroups);
    }

    public String getBizCode() {
        return bizCode;
    }

    public void setBizCode(String bizCode) {
        this.bizCode = bizCode;
    }

    public String getApplicationCode() {
        return applicationCode;
    }

    public void setApplicationCode(String applicationCode) {
        this.applicationCode = applicationCode;
    }

    public String getApplicationName() {
        return (applicationName == null || applicationName.isBlank())
                ? applicationCode
                : applicationName.trim();
    }

    public void setApplicationName(String applicationName) {
        this.applicationName = applicationName;
    }

    public String getEnv() {
        return env;
    }

    public void setEnv(String env) {
        this.env = env;
    }

    public String getNamespace() {
        return namespace;
    }

    public void setNamespace(String namespace) {
        this.namespace = namespace;
    }

    public String getArtifactVersion() {
        return artifactVersion;
    }

    public void setArtifactVersion(String artifactVersion) {
        this.artifactVersion = artifactVersion;
    }

    public String getBuildId() {
        return buildId;
    }

    public void setBuildId(String buildId) {
        this.buildId = buildId;
    }

    public String getInstanceId() {
        if (instanceId != null && !instanceId.isBlank()) {
            return instanceId.trim();
        }
        String host = System.getenv("HOSTNAME");
        return (host == null || host.isBlank())
                ? (applicationCode == null ? "local" : applicationCode + "-local")
                : host.trim();
    }

    public void setInstanceId(String instanceId) {
        this.instanceId = instanceId;
    }

    @Deprecated(since = "0.0.3", forRemoval = false)
    public String getResourceUri() {
        return resourceUri;
    }

    @Deprecated(since = "0.0.3", forRemoval = false)
    public void setResourceUri(String resourceUri) {
        this.resourceUri = resourceUri;
    }

    public Reporting getReporting() {
        return reporting;
    }

    public void setReporting(Reporting reporting) {
        this.reporting = reporting == null ? new Reporting() : reporting;
    }

    private static String required(String value, String field, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(
                    "gateway openapi " + field + " is required"
            );
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new IllegalArgumentException(
                    "gateway openapi " + field + " exceeds " + maxLength + " characters"
            );
        }
        return trimmed;
    }

    public static class Reporting {

        private Boolean enabled;

        private String adminBaseUrl;

        private String accessKey;

        private String secretKey;

        private String caCertFile;

        private boolean failFast;

        private int maxAttempts = 10;

        private Duration initialBackoff = Duration.ofSeconds(2);

        private Duration maxBackoff = Duration.ofSeconds(30);

        private Duration connectTimeout = Duration.ofSeconds(3);

        private Duration readTimeout = Duration.ofSeconds(15);

        public void validate() {
            required(adminBaseUrl, "reporting.adminBaseUrl", 512);
            required(accessKey, "reporting.accessKey", 256);
            required(secretKey, "reporting.secretKey", 512);
            if (maxAttempts < 1 || maxAttempts > 50) {
                throw new IllegalArgumentException(
                        "gateway openapi reporting.maxAttempts must be between 1 and 50"
                );
            }
            if (initialBackoff == null || initialBackoff.isNegative() || initialBackoff.isZero()) {
                throw new IllegalArgumentException(
                        "gateway openapi reporting.initialBackoff must be positive"
                );
            }
            if (maxBackoff == null || maxBackoff.compareTo(initialBackoff) < 0) {
                throw new IllegalArgumentException(
                        "gateway openapi reporting.maxBackoff must be >= initialBackoff"
                );
            }
            if (connectTimeout == null || connectTimeout.isNegative() || connectTimeout.isZero()) {
                throw new IllegalArgumentException(
                        "gateway openapi reporting.connectTimeout must be positive"
                );
            }
            if (readTimeout == null || readTimeout.isNegative() || readTimeout.isZero()) {
                throw new IllegalArgumentException(
                        "gateway openapi reporting.readTimeout must be positive"
                );
            }
        }

        public Boolean getEnabled() {
            return enabled;
        }

        public void setEnabled(Boolean enabled) {
            this.enabled = enabled;
        }

        public String getAdminBaseUrl() {
            return adminBaseUrl;
        }

        public void setAdminBaseUrl(String adminBaseUrl) {
            this.adminBaseUrl = adminBaseUrl;
        }

        public String getAccessKey() {
            return accessKey;
        }

        public void setAccessKey(String accessKey) {
            this.accessKey = accessKey;
        }

        public String getSecretKey() {
            return secretKey;
        }

        public void setSecretKey(String secretKey) {
            this.secretKey = secretKey;
        }

        public String getCaCertFile() {
            return caCertFile;
        }

        public void setCaCertFile(String caCertFile) {
            this.caCertFile = caCertFile;
        }

        public boolean isFailFast() {
            return failFast;
        }

        public void setFailFast(boolean failFast) {
            this.failFast = failFast;
        }

        public int getMaxAttempts() {
            return maxAttempts;
        }

        public void setMaxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
        }

        public Duration getInitialBackoff() {
            return initialBackoff;
        }

        public void setInitialBackoff(Duration initialBackoff) {
            this.initialBackoff = initialBackoff;
        }

        public Duration getMaxBackoff() {
            return maxBackoff;
        }

        public void setMaxBackoff(Duration maxBackoff) {
            this.maxBackoff = maxBackoff;
        }

        public Duration getConnectTimeout() {
            return connectTimeout;
        }

        public void setConnectTimeout(Duration connectTimeout) {
            this.connectTimeout = connectTimeout;
        }

        public Duration getReadTimeout() {
            return readTimeout;
        }

        public void setReadTimeout(Duration readTimeout) {
            this.readTimeout = readTimeout;
        }
    }
}
