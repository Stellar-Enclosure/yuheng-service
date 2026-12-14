package top.egon.cola.component.yuheng.openapi.webflux;

import lombok.extern.slf4j.Slf4j;
import org.springdoc.core.models.GroupedOpenApi;
import org.springdoc.webflux.api.MultipleOpenApiWebFluxResource;
import org.springdoc.webflux.core.configuration.MultipleOpenApiSupportConfiguration;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.AbstractBeanDefinition;
import org.springframework.beans.factory.support.BeanDefinitionBuilder;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.ImportBeanDefinitionRegistrar;
import org.springframework.context.annotation.Role;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotationMetadata;
import org.springframework.http.HttpCookie;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.RequestPath;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import reactor.core.publisher.Flux;
import top.egon.cola.component.yuheng.openapi.annotation.EgonApiCatalog;
import top.egon.cola.component.yuheng.openapi.config.GatewayOpenApiAutoConfiguration;
import top.egon.cola.component.yuheng.openapi.config.GatewayOpenApiProperties;
import top.egon.cola.component.yuheng.openapi.customizer.EgonOpenApiCustomizer;
import top.egon.cola.component.yuheng.openapi.customizer.EgonOperationCustomizer;
import top.egon.cola.component.yuheng.openapi.reporting.GatewayOpenApiDocumentGenerator;
import top.egon.cola.component.yuheng.openapi.reporting.GatewayOpenApiPushHttpClient;
import top.egon.cola.component.yuheng.openapi.reporting.GatewayOpenApiStartupPushCoordinator;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Spring WebFlux OpenAPI 3.1 governance customizer attachment and startup push
 * auto-configuration (pure push mode; no external pull security chain).
 */
@Slf4j
@AutoConfiguration(
        after = GatewayOpenApiAutoConfiguration.class,
        before = MultipleOpenApiSupportConfiguration.class
)
@ConditionalOnClass(MultipleOpenApiWebFluxResource.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
@ConditionalOnProperty(
        prefix = "egon.cola.component.yuheng.openapi",
        name = "enabled",
        havingValue = "true"
)
@Import(GatewayOpenApiWebFluxAutoConfiguration.PublishedGroupFallbackRegistrar.class)
public class GatewayOpenApiWebFluxAutoConfiguration {

    @Bean(name = "gatewayOpenApiWebFluxGroupedOpenApiCustomizer")
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    @ConditionalOnMissingBean(name = "gatewayOpenApiWebFluxGroupedOpenApiCustomizer")
    static BeanPostProcessor gatewayOpenApiWebFluxGroupedOpenApiCustomizer(
            ConfigurableListableBeanFactory beanFactory) {
        return new GroupedOpenApiGovernancePostProcessor(beanFactory);
    }

    @Bean(name = "gatewayOpenApiDocumentGenerator")
    @ConditionalOnMissingBean(GatewayOpenApiDocumentGenerator.class)
    public GatewayOpenApiDocumentGenerator gatewayOpenApiDocumentGenerator(
            ObjectProvider<MultipleOpenApiWebFluxResource> multipleResourceProvider) {
        return groups -> {
            MultipleOpenApiWebFluxResource resource =
                    multipleResourceProvider.getIfAvailable();
            if (resource == null) {
                throw new IllegalStateException(
                        "MultipleOpenApiWebFluxResource is unavailable; ensure springdoc.api-docs.enabled=true"
                );
            }
            Map<String, String> documents = new LinkedHashMap<>();
            for (String group : groups) {
                try {
                    ServerHttpRequest request = syntheticReactiveRequest(group);
                    byte[] bytes = resource.openapiJson(
                            request,
                            "/v3/api-docs",
                            group,
                            Locale.ROOT
                    ).block(Duration.ofSeconds(30));
                    if (bytes == null) {
                        throw new IllegalStateException("Empty reactive OpenAPI JSON for group " + group);
                    }
                    documents.put(
                            group,
                            new String(bytes, StandardCharsets.UTF_8)
                    );
                } catch (Exception failure) {
                    throw new IllegalStateException(
                            "Failed to generate reactive OpenAPI 3.1 document in memory for group "
                                    + group,
                            failure
                    );
                }
            }
            return documents;
        };
    }

    @Bean(name = "gatewayOpenApiPushHttpClient")
    @ConditionalOnMissingBean(GatewayOpenApiPushHttpClient.class)
    public GatewayOpenApiPushHttpClient gatewayOpenApiPushHttpClient(
            @Qualifier("gatewayOpenApiProperties")
            GatewayOpenApiProperties properties) {
        return new GatewayOpenApiPushHttpClient(properties);
    }

    @Bean(name = "gatewayOpenApiStartupPushCoordinator")
    @ConditionalOnMissingBean(GatewayOpenApiStartupPushCoordinator.class)
    public GatewayOpenApiStartupPushCoordinator gatewayOpenApiStartupPushCoordinator(
            @Qualifier("gatewayOpenApiProperties")
            GatewayOpenApiProperties properties,
            GatewayOpenApiDocumentGenerator generator,
            GatewayOpenApiPushHttpClient client) {
        return new GatewayOpenApiStartupPushCoordinator(
                properties,
                generator,
                client
        );
    }

    private static ServerHttpRequest syntheticReactiveRequest(String group) {
        URI uri = URI.create("http://localhost/v3/api-docs/" + group);
        RequestPath path = RequestPath.parse(uri, "");
        HttpHeaders headers = new HttpHeaders();
        MultiValueMap<String, String> queryParams = new LinkedMultiValueMap<>();
        MultiValueMap<String, HttpCookie> cookies = new LinkedMultiValueMap<>();
        return new ServerHttpRequest() {
            @Override
            public String getId() {
                return "yuheng-openapi-" + group;
            }

            @Override
            public RequestPath getPath() {
                return path;
            }

            @Override
            public MultiValueMap<String, String> getQueryParams() {
                return queryParams;
            }

            @Override
            public MultiValueMap<String, HttpCookie> getCookies() {
                return cookies;
            }

            @Override
            public HttpMethod getMethod() {
                return HttpMethod.GET;
            }

            @Override
            public URI getURI() {
                return uri;
            }

            @Override
            public Map<String, Object> getAttributes() {
                return Map.of();
            }

            @Override
            public Flux<org.springframework.core.io.buffer.DataBuffer> getBody() {
                return Flux.empty();
            }

            @Override
            public HttpHeaders getHeaders() {
                return headers;
            }
        };
    }

    static GroupedOpenApi buildCatalogFilteredGroup(String group) {
        return GroupedOpenApi.builder()
                .group(group)
                .pathsToMatch("/**")
                .addOpenApiMethodFilter(method -> {
                    EgonApiCatalog catalog =
                            AnnotatedElementUtils.findMergedAnnotation(
                                    method.getDeclaringClass(),
                                    EgonApiCatalog.class
                            );
                    return catalog != null
                            && group.equals(catalog.interfaceGroupCode());
                })
                .build();
    }

    static final class PublishedGroupFallbackRegistrar
            implements ImportBeanDefinitionRegistrar, EnvironmentAware {

        private Environment environment;

        @Override
        public void setEnvironment(Environment environment) {
            this.environment = environment;
        }

        @Override
        public void registerBeanDefinitions(
                AnnotationMetadata importingClassMetadata,
                BeanDefinitionRegistry registry) {
            if (environment == null) {
                return;
            }
            List<String> publishedGroups = Binder.get(environment)
                    .bind(
                            "egon.cola.component.yuheng.openapi.published-groups",
                            Bindable.listOf(String.class)
                    )
                    .orElse(List.of());
            if (publishedGroups.isEmpty()) {
                return;
            }
            Set<String> configuredSpringdocGroups = new HashSet<>();
            Binder.get(environment)
                    .bind(
                            "springdoc.group-configs",
                            Bindable.listOf(Map.class)
                    )
                    .orElse(List.of())
                    .forEach(entry -> {
                        Object name = entry.get("group");
                        if (name != null) {
                            configuredSpringdocGroups.add(name.toString().trim());
                        }
                    });
            for (String rawGroup : publishedGroups) {
                if (rawGroup == null || rawGroup.isBlank()) {
                    continue;
                }
                String group = rawGroup.trim();
                if (configuredSpringdocGroups.contains(group)
                        || registry.containsBeanDefinition(group)) {
                    continue;
                }
                String beanName = "yuhengAutoGroupedOpenApi_" + group;
                if (registry.containsBeanDefinition(beanName)) {
                    continue;
                }
                AbstractBeanDefinition bd = BeanDefinitionBuilder
                        .genericBeanDefinition(
                                GroupedOpenApi.class,
                                () -> buildCatalogFilteredGroup(group)
                        )
                        .setRole(BeanDefinition.ROLE_SUPPORT)
                        .getBeanDefinition();
                registry.registerBeanDefinition(beanName, bd);
            }
        }
    }

    private static final class GroupedOpenApiGovernancePostProcessor
            implements BeanPostProcessor {

        private final ConfigurableListableBeanFactory beanFactory;
        private GatewayOpenApiProperties properties;
        private EgonOperationCustomizer operationCustomizer;
        private EgonOpenApiCustomizer openApiCustomizer;
        private final Set<GroupedOpenApi> customized = Collections.newSetFromMap(
                new IdentityHashMap<>());

        private GroupedOpenApiGovernancePostProcessor(
                ConfigurableListableBeanFactory beanFactory) {
            this.beanFactory = beanFactory;
        }

        @Override
        public Object postProcessBeforeInitialization(
                Object bean,
                String beanName) {
            if (bean instanceof MultipleOpenApiWebFluxResource) {
                ensureDelegates();
                beanFactory.getBeansOfType(GroupedOpenApi.class).values()
                        .forEach(this::customize);
            } else if (bean instanceof GroupedOpenApi groupedOpenApi) {
                ensureDelegates();
                customize(groupedOpenApi);
            }
            return bean;
        }

        private void ensureDelegates() {
            if (properties != null) {
                return;
            }
            properties = beanFactory.getBean(
                    "gatewayOpenApiProperties", GatewayOpenApiProperties.class);
            operationCustomizer = beanFactory.getBean(
                    "egonOperationCustomizer", EgonOperationCustomizer.class);
            openApiCustomizer = beanFactory.getBean(
                    "egonOpenApiCustomizer", EgonOpenApiCustomizer.class);
            properties.validate();
        }

        private void customize(GroupedOpenApi groupedOpenApi) {
            String group = groupedOpenApi.getGroup();
            if (!properties.getPublishedGroups().contains(group)
                    || !customized.add(groupedOpenApi)) {
                return;
            }
            groupedOpenApi.addAllOpenApiMethodFilter(List.of(method -> {
                EgonApiCatalog catalog =
                        AnnotatedElementUtils.findMergedAnnotation(
                                method.getDeclaringClass(),
                                EgonApiCatalog.class
                        );
                return catalog != null
                        && group.equals(catalog.interfaceGroupCode());
            }));
            if (!groupedOpenApi.getOperationCustomizers().contains(
                    operationCustomizer)) {
                groupedOpenApi.addAllOperationCustomizer(
                        List.of(operationCustomizer));
            }
            groupedOpenApi.addAllOpenApiCustomizer(List.of(
                    new GroupRootOpenApiCustomizer(
                            openApiCustomizer,
                            group)));
        }
    }

    private record GroupRootOpenApiCustomizer(
            EgonOpenApiCustomizer delegate,
            String group) implements org.springdoc.core.customizers.OpenApiCustomizer {

        @Override
        public void customise(io.swagger.v3.oas.models.OpenAPI openAPI) {
            delegate.customise(openAPI, group);
        }
    }
}
