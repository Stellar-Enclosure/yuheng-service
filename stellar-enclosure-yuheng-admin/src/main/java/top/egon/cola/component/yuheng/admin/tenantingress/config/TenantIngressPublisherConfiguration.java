package top.egon.cola.component.yuheng.admin.tenantingress.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnNotWebApplication;
import org.springframework.boot.autoconfigure.ssl.SslAutoConfiguration;
import org.springframework.boot.context.properties.bind.BindHandler;
import org.springframework.boot.context.properties.bind.BindResult;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.handler.NoUnboundElementsBindHandler;
import org.springframework.boot.jackson2.autoconfigure.Jackson2AutoConfiguration;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.security.oauth2.client.InMemoryOAuth2AuthorizedClientService;
import top.egon.cola.component.common.core.validation.ValidationUtils;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayKubernetesClient;
import top.egon.cola.component.yuheng.admin.exposure.service.GatewayKubernetesClient.AccessScope;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressAuthorityClient;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressEndpointService;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressHttpsClient;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressKubernetesService;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressProbeService;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressPublisherServiceTokens;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressReconciler;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressReplicaAckService;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressRouteRenderer;
import top.egon.cola.platform.tianquan.shoubing.starter.autoconfigure.IdpStarterAutoConfiguration;
import top.egon.cola.platform.tianquan.shoubing.starter.autoconfigure.IdpStarterProperties;
import top.egon.cola.platform.tianquan.shoubing.starter.client.IdpServiceOAuth2Client;
import top.egon.cola.platform.tianquan.shoubing.starter.client.IdpTransportBindingProperties;
import top.egon.cola.platform.tianquan.shoubing.starter.client.ProjectedClientRegistrationRepository;
import top.egon.cola.platform.tianquan.shoubing.starter.state.IdentityAuthorityProperties;

import java.nio.file.Files;
import java.security.KeyStoreException;
import java.time.Clock;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

@Slf4j
@Configuration(value = "tenantIngressPublisherConfiguration", proxyBeanMethods = false)
@Profile(TenantIngressPublisherConfiguration.PROFILE)
@ConditionalOnNotWebApplication
@ImportAutoConfiguration({Jackson2AutoConfiguration.class, ValidationAutoConfiguration.class, SslAutoConfiguration.class})
public class TenantIngressPublisherConfiguration {
    public static final String PROFILE = "tenant-entry-publisher";
    private static final String IDP_PREFIX = "egon.cola.platform.tianquan.shoubing";
    private static final int MAX_TARGETS = 100;
    private static final int KUBERNETES_RESPONSE_LIMIT = 4 * 1024 * 1024;

    @Bean("jacksonObjectMapper")
    ObjectMapper publisherMapper(@Qualifier("jackson2ObjectMapperBuilder") Jackson2ObjectMapperBuilder builder) {
        return builder.build();
    }

    @Bean("egonColaValidationUtils")
    ValidationUtils validationUtils(@Qualifier("defaultValidator") Validator validator) {
        return new ValidationUtils(validator);
    }

    @Bean("tenantIngressPublisherProperties")
    TenantIngressPublisherProperties publisherProperties(Environment environment,
            @Qualifier("egonColaValidationUtils") ValidationUtils validation) {
        var properties = strictBind(Binder.get(environment), TenantIngressPublisherProperties.PREFIX,
                TenantIngressPublisherProperties.class).orElseThrow(TenantIngressPublisherConfiguration::configurationRequired);
        if (!properties.isEnabled()) throw configurationRequired();
        return validation.validate(properties, TenantIngressPublisherProperties.Enabled.class);
    }

    @Bean("tenantIngressPublisherClock")
    Clock publisherClock() {
        return Clock.systemUTC();
    }

    @Bean("tenantIngressPublisherNanoTime")
    LongSupplier publisherNanoTime() {
        return System::nanoTime;
    }

    @Bean(name = "tenantIngressPublisherScheduler", destroyMethod = "shutdownNow")
    ScheduledThreadPoolExecutor publisherScheduler() {
        var factory = Thread.ofPlatform().daemon(false).name("tenant-ingress-reconcile-", 0).factory();
        var scheduler = new ScheduledThreadPoolExecutor(1, factory);
        scheduler.setRemoveOnCancelPolicy(true);
        return scheduler;
    }

    @Bean(name = "tenantIngressPublisherProbeExecutor", destroyMethod = "shutdownNow")
    ThreadPoolExecutor probeExecutor(@Qualifier("tenantIngressPublisherProperties") TenantIngressPublisherProperties props) {
        int concurrency = props.getProbe().getMaxConcurrency();
        return new ThreadPoolExecutor(concurrency, concurrency, 0L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(MAX_TARGETS), Thread.ofVirtual().name("tenant-ingress-probe-", 0).factory());
    }

    @Bean(name = "tenantIngressPublisherOAuth", destroyMethod = "close")
    IdpServiceOAuth2Client publisherOAuth(Environment environment,
            @Qualifier("tenantIngressPublisherProperties") TenantIngressPublisherProperties props,
            @Qualifier("jacksonObjectMapper") ObjectMapper mapper,
            @Qualifier("tenantIngressPublisherClock") Clock clock) {
        var binder = Binder.get(environment);
        // The Starter models general settings and the projection/transport subtrees as separate types.
        var idp = binder.bind(IDP_PREFIX, Bindable.of(IdpStarterProperties.class)).orElseThrow(
                TenantIngressPublisherConfiguration::projectionRequired);
        var service = strictBind(binder, IDP_PREFIX + ".service-client", IdpStarterProperties.ServiceClient.class)
                .orElseThrow(TenantIngressPublisherConfiguration::projectionRequired);
        var projection = strictBind(binder, IDP_PREFIX + ".projection", IdpStarterProperties.ProjectedIdentityProperties.class)
                .orElseThrow(TenantIngressPublisherConfiguration::projectionRequired);
        if (!idp.isEnabled() || projection.getServiceCredentialsFile() == null) throw projectionRequired();
        service.validate(true);
        idp.setServiceClient(service);

        var registrations = new ProjectedClientRegistrationRepository(projection.getServiceCredentialsFile(),
                mapper, service.getCredentialVersions());
        var required = new LinkedHashSet<>(service.getTenantRegistrationIds().values());
        required.add(service.getRegistrationId());
        required.add(props.getAuthority().getRegistrationId());
        props.getReceivers().values().forEach(endpoint -> required.add(endpoint.getRegistrationId()));
        registrations.verifyAvailable(required);

        var transport = strictBind(binder, IDP_PREFIX + ".transport", IdpTransportBindingProperties.class)
                .orElseThrow(TenantIngressPublisherConfiguration::projectionRequired);
        var authority = strictBind(binder, IDP_PREFIX + ".authority", IdentityAuthorityProperties.class)
                .orElseGet(IdentityAuthorityProperties::new);
        var starter = new IdpStarterAutoConfiguration();
        var converter = starter.idpClientCredentialsRequestEntityConverter(
                starter.idpTransportBindingRegistry(transport, starter.idpTransportBindingConverter()));
        var authorized = new InMemoryOAuth2AuthorizedClientService(registrations);
        var manager = starter.idpOAuth2AuthorizedClientManager(registrations, authorized, converter, idp, authority);
        return IdpServiceOAuth2Client.createConfigured(manager, converter, clock, service.getRenewalSkew(),
                registrations, authorized, starter.trustedIssuerRegistry(idp), idp);
    }

    @Bean("tenantIngressPublisherServiceTokens")
    TenantIngressPublisherServiceTokens publisherTokens(@Qualifier("tenantIngressPublisherOAuth") IdpServiceOAuth2Client oauth,
            @Qualifier("tenantIngressPublisherProperties") TenantIngressPublisherProperties props) {
        var tokens = new TenantIngressPublisherServiceTokens(oauth, props);
        tokens.verifyConfiguration();
        return tokens;
    }

    @Bean("tenantIngressHttpsClient")
    TenantIngressHttpsClient publisherHttps(SslBundles bundles,
            @Qualifier("tenantIngressPublisherProperties") TenantIngressPublisherProperties props) {
        var names = new LinkedHashSet<String>();
        names.add(props.getAuthority().getSslBundle());
        names.add(props.getProbe().getSslBundle());
        props.getReceivers().values().forEach(endpoint -> names.add(endpoint.getSslBundle()));
        try {
            for (String name : names) {
                var trust = bundles.getBundle(name).getStores().getTrustStore();
                if (trust == null || trust.size() == 0) throw tlsRequired();
            }
        } catch (KeyStoreException | RuntimeException missingOrInvalid) {
            log.debug("Tenant ingress publisher trust unavailable: {}", missingOrInvalid.getClass().getSimpleName());
            throw tlsRequired();
        }
        return new TenantIngressHttpsClient(bundles);
    }

    @Bean("tenantIngressAuthorityClient")
    TenantIngressAuthorityClient authorityClient(@Qualifier("tenantIngressPublisherProperties") TenantIngressPublisherProperties props,
            @Qualifier("tenantIngressHttpsClient") TenantIngressHttpsClient https,
            @Qualifier("tenantIngressPublisherServiceTokens") TenantIngressPublisherServiceTokens tokens,
            @Qualifier("jacksonObjectMapper") ObjectMapper mapper,
            @Qualifier("tenantIngressPublisherClock") Clock clock,
            @Qualifier("egonColaValidationUtils") ValidationUtils validation) {
        return new TenantIngressAuthorityClient(props, https, tokens, mapper, clock, validation);
    }

    @Bean("tenantIngressRouteRenderer")
    TenantIngressRouteRenderer renderer(@Qualifier("jacksonObjectMapper") ObjectMapper mapper,
            @Qualifier("egonColaValidationUtils") ValidationUtils validation,
            @Qualifier("tenantIngressPublisherProperties") TenantIngressPublisherProperties props) {
        return new TenantIngressRouteRenderer(mapper, validation, props.getRouteNamespace());
    }

    @Bean("tenantIngressGatewayKubernetesClient")
    GatewayKubernetesClient kubernetesClient(@Qualifier("tenantIngressPublisherProperties") TenantIngressPublisherProperties props,
            @Qualifier("tenantIngressRouteRenderer") TenantIngressRouteRenderer renderer,
            @Qualifier("jacksonObjectMapper") ObjectMapper mapper) {
        var kube = props.getKubernetes();
        if (!Files.isRegularFile(kube.getTokenFile()) || !Files.isReadable(kube.getTokenFile())) {
            throw new IllegalStateException("TENANT_INGRESS_PUBLISHER_KUBERNETES_CREDENTIAL_REQUIRED");
        }
        var scope = new AccessScope(PROFILE, renderer.routeNamespace(), Set.of(renderer.gateway()), renderer.allowedServices(), Set.of());
        return GatewayKubernetesClient.forTenantIngress(kube.getApiServer(), kube.getCaFile(), kube.getTokenFile(), mapper,
                kube.getRequestTimeout(), KUBERNETES_RESPONSE_LIMIT, scope, props.getEnvironment());
    }

    @Bean("tenantIngressKubernetesService")
    TenantIngressKubernetesService routes(@Qualifier("tenantIngressGatewayKubernetesClient") GatewayKubernetesClient kubernetes) {
        return new TenantIngressKubernetesService(kubernetes);
    }

    @Bean("tenantIngressEndpointService")
    TenantIngressEndpointService endpoints(@Qualifier("tenantIngressGatewayKubernetesClient") GatewayKubernetesClient kubernetes,
            @Qualifier("jacksonObjectMapper") ObjectMapper mapper) {
        return new TenantIngressEndpointService(kubernetes, mapper);
    }

    @Bean("tenantIngressReplicaAckService")
    TenantIngressReplicaAckService acknowledgements(@Qualifier("tenantIngressPublisherProperties") TenantIngressPublisherProperties props,
            @Qualifier("tenantIngressHttpsClient") TenantIngressHttpsClient https,
            @Qualifier("tenantIngressPublisherServiceTokens") TenantIngressPublisherServiceTokens tokens,
            @Qualifier("jacksonObjectMapper") ObjectMapper mapper, @Qualifier("tenantIngressPublisherClock") Clock clock) {
        return new TenantIngressReplicaAckService(props, https, tokens, mapper, clock);
    }

    @Bean("tenantIngressProbeService")
    TenantIngressProbeService probes(@Qualifier("tenantIngressPublisherProperties") TenantIngressPublisherProperties props,
            @Qualifier("tenantIngressHttpsClient") TenantIngressHttpsClient https,
            @Qualifier("tenantIngressPublisherServiceTokens") TenantIngressPublisherServiceTokens tokens,
            @Qualifier("jacksonObjectMapper") ObjectMapper mapper, @Qualifier("tenantIngressPublisherClock") Clock clock) {
        return new TenantIngressProbeService(props, https, tokens, mapper, clock);
    }

    @Bean(name = "tenantIngressReconciler", destroyMethod = "close")
    TenantIngressReconciler reconciler(@Qualifier("tenantIngressPublisherProperties") TenantIngressPublisherProperties props,
            @Qualifier("tenantIngressAuthorityClient") TenantIngressAuthorityClient authority,
            @Qualifier("tenantIngressRouteRenderer") TenantIngressRouteRenderer renderer,
            @Qualifier("tenantIngressKubernetesService") TenantIngressKubernetesService routes,
            @Qualifier("tenantIngressEndpointService") TenantIngressEndpointService endpoints,
            @Qualifier("tenantIngressReplicaAckService") TenantIngressReplicaAckService acknowledgements,
            @Qualifier("tenantIngressProbeService") TenantIngressProbeService probes,
            @Qualifier("tenantIngressPublisherClock") Clock clock,
            @Qualifier("tenantIngressPublisherNanoTime") LongSupplier nanoTime,
            @Qualifier("tenantIngressPublisherScheduler") ScheduledExecutorService scheduler,
            @Qualifier("tenantIngressPublisherProbeExecutor") ExecutorService probeExecutor) {
        return new TenantIngressReconciler(props, authority, renderer, routes, endpoints, acknowledgements, probes,
                clock, nanoTime, scheduler, probeExecutor);
    }

    private static <T> BindResult<T> strictBind(Binder binder, String prefix, Class<T> type) {
        try {
            return binder.bind(prefix, Bindable.of(type), new NoUnboundElementsBindHandler(BindHandler.DEFAULT));
        } catch (RuntimeException malformed) {
            throw new IllegalStateException("TENANT_INGRESS_PUBLISHER_CONFIGURATION_INVALID");
        }
    }

    private static IllegalStateException configurationRequired() {
        return new IllegalStateException("TENANT_INGRESS_PUBLISHER_CONFIGURATION_REQUIRED");
    }

    private static IllegalStateException projectionRequired() {
        return new IllegalStateException("TENANT_INGRESS_PUBLISHER_SERVICE_PROJECTION_REQUIRED");
    }

    private static IllegalStateException tlsRequired() {
        return new IllegalStateException("TENANT_INGRESS_PUBLISHER_TLS_BUNDLE_REQUIRED");
    }
}
