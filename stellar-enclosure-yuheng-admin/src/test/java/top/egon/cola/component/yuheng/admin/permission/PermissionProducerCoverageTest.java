package top.egon.cola.component.yuheng.admin.permission;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import top.egon.cola.platform.tianquan.jianshen.contract.permission.PermissionManifest;
import top.egon.cola.platform.tianquan.jianshen.contract.permission.PermissionManifestReader;
import top.egon.cola.platform.tianquan.jianshen.contract.permission.ResourceAccess;
import top.egon.cola.platform.tianquan.jianshen.contract.permission.ResourceType;
import top.egon.cola.platform.tianquan.jianshen.contract.permission.annotation.PermissionResource;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/** Compares javac artifacts with real Spring mappings and Jackson's reachable DTO properties. */
@EnabledIfSystemProperty(named = "permission.producer.enabled", matches = "true")
class PermissionProducerCoverageTest {
    private static final String ROOT = "top.egon.cola.component.yuheng.";
    private static final Set<String> EXTERNAL_CONTRACTS = Set.of(
            "top.egon.cola.component.common.core.pojo.ResultRecord",
            "top.egon.cola.component.yuheng.admin.shared.domain.AdminActor",
            "top.egon.cola.platform.tianquan.jianshen.contract.auth.AuthorizationBootstrapView",
            "top.egon.cola.platform.tianquan.jianshen.contract.permission.EffectivePermissionSnapshot",
            "top.egon.cola.platform.tianquan.jianshen.contract.permission.FieldCatalogSnapshot");
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();

    @Test
    void javaProducerOwnershipFamiliesAreDisjoint() throws Exception {
        List<String> owned = fragments().getFirst().producer().ownedKeyPrefixes();
        for (String module : List.of("stellar-enclosure-mcp-access-service", "stellar-enclosure-model-access-service")) {
            var document = javax.xml.parsers.DocumentBuilderFactory.newDefaultInstance().newDocumentBuilder()
                    .parse(Path.of("..", module, "pom.xml").toFile());
            var arguments = document.getElementsByTagName("arg");
            for (int index = 0; index < arguments.getLength(); index++) {
                String argument = arguments.item(index).getTextContent().strip();
                if (!argument.startsWith("-Apac.ownedKeyPrefixes=")) continue;
                for (String prefix : argument.substring("-Apac.ownedKeyPrefixes=".length()).split(",")) {
                    String other = prefix.strip().toLowerCase(java.util.Locale.ROOT);
                    assertThat(owned).as("%s ownership must be disjoint from Admin", module)
                            .noneMatch(value -> value.toLowerCase(java.util.Locale.ROOT).startsWith(other)
                                    || other.startsWith(value.toLowerCase(java.util.Locale.ROOT)));
                }
            }
        }
    }

    @Test
    void everyManagedHttpMappingAndReachableDtoPropertyHasExactlyOneExportedResource() throws Exception {
        List<PermissionManifest> fragments = fragments();
        Map<String, PermissionManifest.ResourceDefinition> resources = new TreeMap<>();
        for (var fragment : fragments) for (var resource : fragment.resources()) {
            assertThat(resources.put(resource.key(), resource)).as(resource.key()).isNull();
        }
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        var environment = new org.springframework.web.context.support.StandardServletEnvironment();
        environment.getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource("producer-coverage",
                Map.of("egon.cola.platform.tianquan.jianshen.enabled", "true", "yuheng.admin.mcp.mapping-seed.enabled", "true", "yuheng.admin.mcp.publication-export.enabled", "true")));
        scanner.setEnvironment(environment);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        var mappings = new Mappings();
        Set<String> apiKeys = new TreeSet<>();
        Set<String> fields = new TreeSet<>();
        Set<String> external = new TreeSet<>();
        for (var candidate : scanner.findCandidateComponents(ROOT + "admin")) {
            if (candidate.getBeanClassName().contains(".reporting.")) continue;
            Class<?> controller = Class.forName(candidate.getBeanClassName(), false, getClass().getClassLoader());
            for (Method method : controller.getDeclaredMethods()) {
                RequestMappingInfo mapping = mappings.mapping(method, controller);
                if (mapping == null) continue;
                PermissionResource declaration = method.getAnnotation(PermissionResource.class);
                assertThat(declaration).as(method.toGenericString()).isNotNull();
                assertThat(apiKeys.add(declaration.key())).isTrue();
                var exported = resources.get(declaration.key());
                assertThat(exported).as(declaration.key()).isNotNull();
                assertThat(exported.type()).isEqualTo(ResourceType.API);
                assertThat(exported.access()).isEqualTo(declaration.access());
                assertThat(strings(exported.target().get("paths"))).containsExactlyInAnyOrderElementsOf(mapping.getPatternValues());
                Set<String> methods = new TreeSet<>();
                mapping.getMethodsCondition().getMethods().forEach(value -> methods.add(value.name()));
                if (methods.contains("GET")) methods.add("HEAD");
                assertThat(strings(exported.target().get("methods"))).containsExactlyInAnyOrderElementsOf(methods);
                walk(method.getGenericReturnType(), true, resources, fields, external, new HashSet<>());
                for (Type parameter : method.getGenericParameterTypes()) {
                    walk(parameter, false, resources, fields, external, new HashSet<>());
                }
            }
        }
        assertThat(apiKeys).hasSize(67)
                .contains("yuheng.api.gatewayUrlExposure.get", "yuheng.api.gatewayUrlExposure.putState");
        Set<String> protocolKeys = new TreeSet<>();
        for (Method method : NativeProtocolPermissionMetadata.class.getDeclaredMethods()) {
            PermissionResource declaration = method.getAnnotation(PermissionResource.class);
            if (declaration != null) {
                assertThat(apiKeys.add(declaration.key())).isTrue();
                assertThat(protocolKeys.add(declaration.key())).isTrue();
                assertThat(resources.get(declaration.key()).access()).isEqualTo(declaration.access());
            }
        }
        assertThat(protocolKeys).containsExactlyInAnyOrder("yuheng.api.reporting.submit", "yuheng.api.reporting.status",
                "yuheng.api.actuator.health", "yuheng.api.actuator.info", "yuheng.api.actuator.metrics");
        assertThat(resources.values().stream().filter(value -> value.type() == ResourceType.API)
                .map(PermissionManifest.ResourceDefinition::key).toList()).containsExactlyInAnyOrderElementsOf(apiKeys);
        assertThat(resources.values().stream().filter(value -> value.type() == ResourceType.FIELD)
                .map(PermissionManifest.ResourceDefinition::key).toList()).containsExactlyInAnyOrderElementsOf(fields);
        assertThat(external).containsExactlyInAnyOrderElementsOf(EXTERNAL_CONTRACTS);
    }

    @Test
    void urlExposureRoutesAndEveryReachableFieldAreInTheActualPermissionFragment() throws Exception {
        Map<String, PermissionManifest.ResourceDefinition> resources = new TreeMap<>();
        for (var fragment : fragments()) {
            for (var resource : fragment.resources()) {
                assertThat(resources.put(resource.key(), resource)).as(resource.key()).isNull();
            }
        }
        Class<?> controller = top.egon.cola.component.yuheng.admin.exposure.controller.GatewayUrlExposureController.class;
        var mappings = new Mappings();
        Set<String> apiKeys = new TreeSet<>();
        Set<String> fields = new TreeSet<>();
        Set<String> external = new TreeSet<>();
        for (Method method : controller.getDeclaredMethods()) {
            RequestMappingInfo mapping = mappings.mapping(method, controller);
            if (mapping == null) continue;
            PermissionResource declaration = method.getAnnotation(PermissionResource.class);
            assertThat(declaration).as(method.getName()).isNotNull();
            assertThat(apiKeys.add(declaration.key())).isTrue();
            var exported = resources.get(declaration.key());
            assertThat(exported).as(declaration.key()).isNotNull();
            assertThat(strings(exported.target().get("paths"))).containsExactlyInAnyOrderElementsOf(mapping.getPatternValues());
            walk(method.getGenericReturnType(), true, resources, fields, external, new HashSet<>());
            for (Type parameter : method.getGenericParameterTypes()) {
                walk(parameter, false, resources, fields, external, new HashSet<>());
            }
        }
        assertThat(apiKeys).containsExactlyInAnyOrder("yuheng.api.gatewayUrlExposure.get", "yuheng.api.gatewayUrlExposure.putState");
        assertThat(fields).isNotEmpty();
        assertThat(resources.values().stream().filter(resource -> resource.type() == ResourceType.FIELD
                && resource.key().matches("yuheng\\.field\\.GatewayUrlExposure(?:VO|StateRequestDTO|KubernetesRouteVO|ConditionVO)\\..*"))
                .map(PermissionManifest.ResourceDefinition::key).toList()).containsExactlyInAnyOrderElementsOf(fields);
    }

    @Test
    void allResourcesAndPermissionDefinitionsResolveTheirLabels() throws Exception {
        List<PermissionManifest> fragments = fragments();
        Map<String, PermissionManifest.Message> messages = new TreeMap<>();
        Set<String> definitions = new TreeSet<>();
        for (var fragment : fragments) {
            fragment.permissionDefinitions().forEach(value -> assertThat(definitions.add(value.code())).isTrue());
            fragment.messages().forEach(message -> assertThat(messages.put(message.pageCode() + ":" + message.key(), message)).isNull());
        }
        assertThat(definitions).hasSize(16)
                .contains("yuheng:exposures:write", "yuheng:exposures:reopen").doesNotContain("*");
        for (var fragment : fragments) {
            for (var resource : fragment.resources()) assertThat(messages)
                    .containsKey(resource.i18n().pageCode() + ":" + resource.i18n().labelKey());
            for (var definition : fragment.permissionDefinitions()) assertThat(messages)
                    .containsKey(definition.i18n().pageCode() + ":" + definition.i18n().labelKey());
        }
    }

    private void walk(Type generic, boolean output, Map<String, PermissionManifest.ResourceDefinition> resources,
                      Set<String> fields, Set<String> external, Set<String> visiting) throws Exception {
        if (generic instanceof ParameterizedType parameterized) {
            for (Type argument : parameterized.getActualTypeArguments()) walk(argument, output, resources, fields, external, visiting);
            generic = parameterized.getRawType();
        }
        if (!(generic instanceof Class<?> type) || type.isPrimitive() || type.isEnum()) return;
        if (type.isArray()) { walk(type.componentType(), output, resources, fields, external, visiting); return; }
        if (!(type.getName().startsWith(ROOT) && (type.getName().contains(".domain.dto.") || type.getName().contains(".domain.vo.") || type.getName().contains(".domain.bo.")))) {
            if (type.getName().startsWith("top.egon.")) external.add(type.getName());
            return;
        }
        if (!visiting.add(type.getName() + output)) return;
        var dto = json.constructType(type);
        var description = output ? json.getSerializationConfig().introspect(dto) : json.getDeserializationConfig().introspect(dto);
        for (var property : description.findProperties()) {
            if (property.getPrimaryMember() == null) continue;
            Field field = type.getDeclaredField(property.getInternalName());
            PermissionResource declaration = field.getAnnotation(PermissionResource.class);
            assertThat(declaration).as(type.getName() + ":" + property.getName()).isNotNull();
            var resource = resources.get(declaration.key());
            assertThat(resource).as(declaration.key()).isNotNull();
            assertThat(resource.type()).isEqualTo(ResourceType.FIELD);
            assertThat(resource.target()).containsEntry("dto", type.getCanonicalName()).containsEntry("property", property.getName());
            fields.add(declaration.key());
            walk(field.getGenericType(), output, resources, fields, external, visiting);
        }
    }

    private List<PermissionManifest> fragments() throws Exception {
        List<PermissionManifest> fragments = new ArrayList<>();
        for (Path path : List.of(Path.of("target/classes/META-INF/permissions/fragment-v1.json"))) {
            assertThat(path).isRegularFile();
            var manifest = new PermissionManifestReader().read(json.readValue(Files.readString(path), new TypeReference<Map<String, Object>>() { }));
            assertThat(manifest.producer().id()).isEqualTo("yuheng-admin-java");
            var exactFamilies = manifest.resources().stream()
                    .map(resource -> String.join(".", java.util.Arrays.copyOf(resource.key().split("\\."), 3)) + ".")
                    .distinct().sorted().toList();
            assertThat(manifest.producer().ownedKeyPrefixes()).containsExactlyElementsOf(exactFamilies);
            assertThat(manifest.producer().snapshotMode()).isEqualTo(PermissionManifest.SnapshotMode.PARTIAL);
            assertThat(manifest.producer().expectedModules()).containsExactlyInAnyOrder(
                    "stellar-enclosure-yuheng-admin");
            fragments.add(manifest);
        }
        return fragments;
    }

    @SuppressWarnings("unchecked")
    private List<String> strings(Object value) { return (List<String>) value; }

    private static final class Mappings extends RequestMappingHandlerMapping {
        RequestMappingInfo mapping(Method method, Class<?> type) { return getMappingForMethod(method, type); }
    }
}
