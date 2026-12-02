package top.egon.cola.component.yuheng.admin.tenantingress.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import top.egon.cola.component.common.core.validation.ValidationUtils;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressRouteRenderer.ReleaseBO;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressRouteRenderer.RenderedReleaseBO;
import top.egon.cola.component.yuheng.admin.tenantingress.service.TenantIngressRouteRenderer.RouteArtifactBO;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TenantIngressRouteRendererTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ValidatorFactory VALIDATOR = Validation.buildDefaultValidatorFactory();
    static final String NAMESPACE = "stellar-tenant-entry-fixture";
    static final String DIGEST = "a".repeat(64);
    static final long REVISION = 9007199254740993L;
    private static final List<String> CHILDREN = List.of("tianquan-jianshen", "yuheng", "tianshu");
    private static final List<String> SUFFIXES = List.of("jianshen", "yuheng", "tianshu");
    private final TenantIngressRouteRenderer renderer = new TenantIngressRouteRenderer(
            JSON, new ValidationUtils(VALIDATOR.getValidator()), NAMESPACE);

    @AfterAll static void stopValidator() { VALIDATOR.close(); }

    @Test void fullFixedTemplateSetsCanonicalStringHeadersAndExactGateway() {
        var render = renderer.render(release(true, Set.of("portal", "tianquan-jianshen", "yuheng", "tianshu")));
        assertThat(render.routes()).containsOnlyKeys("entry", "portal", "jianshen", "yuheng", "tianshu", "auth");
        for (var route : render.routes().values()) {
            JsonNode document = route.document();
            assertThat(document.at("/metadata/namespace").asText()).isEqualTo(NAMESPACE);
            assertThat(document.at("/metadata/name").asText()).isEqualTo("test1-" + route.suffix());
            assertThat(document.at("/spec/parentRefs/0/name").asText()).isEqualTo("stellar-test-gw");
            assertThat(document.at("/spec/parentRefs/0/sectionName").asText()).isEqualTo("tenant-entry-https");
            assertThat(document.at("/spec/hostnames/0").asText()).isEqualTo(
                    (route.suffix().equals("auth") ? "auth-" : "") + "test1.stellar.k8s.internal.egon.top");
            for (JsonNode rule : document.at("/spec/rules")) {
                for (JsonNode filter : rule.path("filters")) {
                    if (!"RequestHeaderModifier".equals(filter.path("type").asText())) {
                        continue;
                    }
                    JsonNode headers = filter.at("/requestHeaderModifier/set");
                    assertThat(headers).hasSize(3);
                    assertThat(headers.get(0).path("value").textValue()).isEqualTo("9223372036854775807");
                    assertThat(headers.get(2).path("value").textValue()).isEqualTo(Long.toString(REVISION));
                    assertThat(filter.path("requestHeaderModifier").has("add")).isFalse();
                }
            }
        }
    }

    @Test void allEightSubsetsPruneBothPopupRulesAndExportActualCrDFixtures() throws Exception {
        var fixtures = JSON.createArrayNode();
        for (int mask = 0; mask < 8; mask++) {
            var applications = new HashSet<>(Set.of("portal"));
            var suffixes = new HashSet<>(Set.of("portal", "entry", "auth"));
            for (int i = 0; i < CHILDREN.size(); i++) {
                if ((mask & 1 << i) != 0) {
                    applications.add(CHILDREN.get(i));
                    suffixes.add(SUFFIXES.get(i));
                }
            }
            var rendered = renderer.render(release(true, applications));
            assertThat(rendered.routes()).containsOnlyKeys(suffixes);
            assertThat(rendered.leaseServices()).extracting(TenantIngressRouteRenderer.BackendBO::name)
                    .contains("tianshu-admin-tenant-entry", "tianquan-shoubing-tenant-entry",
                            "tianquan-jianshen-tenant-entry", "yaoguang-tenant-entry");
            for (String child : CHILDREN) {
                boolean expected = applications.contains(child);
                assertThat(popup(rendered.routes().get("entry"), "/auth/oidc/child-popup/" + child + "/"))
                        .isEqualTo(expected);
                assertThat(popup(rendered.routes().get("portal"), "/portal/auth/oidc/child-popup/" + child + "/"))
                        .isEqualTo(expected);
            }
            var fixture = fixtures.addObject().put("enabled", true);
            fixture.set("applications", JSON.valueToTree(applications.stream().sorted().toList()));
            fixture.set("routes", JSON.valueToTree(rendered.routes().values().stream().map(RouteArtifactBO::document).toList()));
        }
        var disabled = renderer.render(release(false, Set.of()));
        assertThat(disabled.routes()).isEmpty();
        assertThat(disabled.backendServices()).isEmpty();
        assertThat(disabled.leaseServices()).isEmpty();
        var fixture = fixtures.addObject().put("enabled", false);
        fixture.putArray("applications");
        fixture.putArray("routes");
        var output = Path.of("target", "tenant-ingress-route-fixtures.json");
        Files.createDirectories(output.getParent());
        JSON.writeValue(output.toFile(), fixtures);
    }

    @Test void rejectsOutOfContractReleaseAndProtectsRenderedArtifact() {
        assertThatThrownBy(() -> renderer.render(release(true, Set.of()))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> renderer.render(release(true, Set.of("portal", "unknown"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> renderer.render(new ReleaseBO("test", "auth-test1", "01", 1,
                1, DIGEST, true, Set.of("portal")))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> renderer.render(new ReleaseBO("test", "test1", "9223372036854775808", 1,
                1, DIGEST, true, Set.of("portal")))).isInstanceOf(IllegalArgumentException.class);
        var render = renderer.render(release(true, Set.of("portal")));
        var leaked = render.routes().get("portal").document();
        leaked.withObject("/spec").remove("rules");
        assertThat(render.routes().get("portal").document().at("/spec/rules").isArray()).isTrue();
        assertThatThrownBy(() -> render.routes().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    static ReleaseBO release(boolean enabled, Set<String> applications) {
        return new ReleaseBO("test", "test1", enabled ? "9223372036854775807" : null, REVISION, 17,
                enabled ? DIGEST : null, enabled, applications);
    }

    private boolean popup(RouteArtifactBO artifact, String prefix) {
        return StreamSupport.stream(artifact.document().at("/spec/rules").spliterator(), false)
                .flatMap(rule -> StreamSupport.stream(rule.path("matches").spliterator(), false))
                .anyMatch(match -> match.at("/path/value").asText().startsWith(prefix));
    }
}
