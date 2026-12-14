package top.egon.cola.component.yuheng.openapi.reporting;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import top.egon.cola.component.yuheng.contract.reporting.openapi.GatewayOpenApiPushReportDTO;
import top.egon.cola.component.yuheng.contract.reporting.openapi.GatewayOpenApiPushReportResultDTO;
import top.egon.cola.component.yuheng.openapi.config.GatewayOpenApiProperties;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Coordinates in-memory OpenAPI 3.1 generation and signed push reporting to
 * Gateway Admin once the application is ready.
 */
@Slf4j
public final class GatewayOpenApiStartupPushCoordinator
        implements ApplicationListener<ApplicationReadyEvent>, DisposableBean {

    private final GatewayOpenApiProperties properties;
    private final GatewayOpenApiDocumentGenerator generator;
    private final GatewayOpenApiPushHttpClient client;
    private final Clock clock;
    private final AtomicBoolean triggered = new AtomicBoolean();
    private final AtomicBoolean stopped = new AtomicBoolean();
    private volatile Thread backgroundWorker;

    public GatewayOpenApiStartupPushCoordinator(
            GatewayOpenApiProperties properties,
            GatewayOpenApiDocumentGenerator generator,
            GatewayOpenApiPushHttpClient client) {
        this(properties, generator, client, Clock.systemUTC());
    }

    public GatewayOpenApiStartupPushCoordinator(
            GatewayOpenApiProperties properties,
            GatewayOpenApiDocumentGenerator generator,
            GatewayOpenApiPushHttpClient client,
            Clock clock) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.generator = Objects.requireNonNull(generator, "generator");
        this.client = Objects.requireNonNull(client, "client");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        if (!properties.isReportingEnabled()) {
            return;
        }
        if (event.getApplicationContext().getParent() != null) {
            return;
        }
        if (!triggered.compareAndSet(false, true)) {
            return;
        }
        properties.validateReporting();
        Map<String, String> documents = generator.generate(
                properties.getPublishedGroups()
        );
        GatewayOpenApiPushReportDTO report = new GatewayOpenApiPushReportDTO(
                GatewayOpenApiPushReportDTO.CONTRACT_VERSION,
                UUID.randomUUID().toString().replace("-", ""),
                clock.instant(),
                properties.getBizCode(),
                properties.getApplicationCode(),
                properties.getApplicationName(),
                properties.getEnv(),
                properties.getNamespace(),
                properties.getArtifactVersion(),
                properties.getBuildId(),
                properties.getInstanceId(),
                documents
        );
        if (properties.getReporting().isFailFast()) {
            submitWithRetries(report, true);
            return;
        }
        backgroundWorker = Thread.ofVirtual()
                .name("yuheng-openapi-startup-push")
                .start(() -> submitWithRetries(report, false));
    }

    public GatewayOpenApiPushReportResultDTO submitWithRetries(
            GatewayOpenApiPushReportDTO report,
            boolean failFast) {
        GatewayOpenApiProperties.Reporting reporting = properties.getReporting();
        int maxAttempts = reporting.getMaxAttempts();
        Duration delay = reporting.getInitialBackoff();
        Duration maxDelay = reporting.getMaxBackoff();
        RuntimeException lastFailure = null;

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            if (stopped.get()) {
                return null;
            }
            try {
                GatewayOpenApiPushReportResultDTO result = client.submit(report);
                validateReceipt(report, result);
                log.info(
                        "Yuheng OpenAPI 3.1 startup push succeeded app={}/{} env={} namespace={} groups={} operations={} status={} definitionSetId={}",
                        report.bizCode(),
                        report.applicationCode(),
                        report.env(),
                        report.namespace(),
                        result.groupCount(),
                        result.operationCount(),
                        result.status(),
                        result.definitionSetId()
                );
                return result;
            } catch (RuntimeException failure) {
                lastFailure = failure;
                if (attempt < maxAttempts && !stopped.get()) {
                    log.warn(
                            "Yuheng OpenAPI 3.1 startup push attempt {}/{} failed for app={}/{}: {}; retrying in {}ms",
                            attempt,
                            maxAttempts,
                            report.bizCode(),
                            report.applicationCode(),
                            failure.getMessage(),
                            delay.toMillis()
                    );
                    if (!sleepQuietly(delay)) {
                        return null;
                    }
                    long doubled = Math.min(
                            maxDelay.toMillis(),
                            Math.max(1L, delay.toMillis() * 2L)
                    );
                    delay = Duration.ofMillis(doubled);
                }
            }
        }

        if (failFast) {
            throw new IllegalStateException(
                    "Yuheng OpenAPI 3.1 startup push failed after "
                            + maxAttempts + " attempts",
                    lastFailure
            );
        }
        log.error(
                "Yuheng OpenAPI 3.1 startup push exhausted {} attempts for app={}/{}: {}",
                maxAttempts,
                report.bizCode(),
                report.applicationCode(),
                lastFailure == null ? "unknown" : lastFailure.getMessage()
        );
        return null;
    }

    private static void validateReceipt(
            GatewayOpenApiPushReportDTO report,
            GatewayOpenApiPushReportResultDTO result) {
        if (result == null
                || !report.reportId().equals(result.reportId())
                || result.definitionSetId() == null
                || result.definitionSetId().isBlank()) {
            throw new GatewayOpenApiPushHttpClient.GatewayOpenApiPushTransportException(
                    "Gateway Admin returned an invalid OpenAPI push acknowledgement",
                    null
            );
        }
    }

    private boolean sleepQuietly(Duration delay) {
        try {
            Thread.sleep(delay.toMillis());
            return !stopped.get();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    @Override
    public void destroy() {
        stopped.set(true);
        Thread worker = backgroundWorker;
        if (worker != null) {
            worker.interrupt();
        }
    }
}
