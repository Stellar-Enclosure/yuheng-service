package top.egon.cola.component.yuheng.admin.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;
import top.egon.cola.component.common.mybatis.autoconfigure.EgonColaMybatisPlusProperties;

/**
 * 中文说明：{@code GatewayProfileParityTest} 把 Rule 7「多环境配置文件必须保持配置一致，但值不一定一致」落到本 Plan
 * 的三个进程（Admin / MCP 数据面 / LLM 网关）上，口径是<b>键</b>而不是值：（一）三个进程必须绑定同一个部署身份前缀、
 * 同一组身份键与同一套约束（租户、受信任身份租户、服务审计主体、被期望的受管 schema 版本/指纹、受管 DDL 角色开关），
 * 任何一个进程偷偷少一个键或多一个默认值都会在这里失败——因为「配置不一致」在共享同一套受管表时等于跨进程租户错配；
 * （二）部署身份值只能由运维在启动时提供。只读角色引用环境变量并固定禁止受管 DDL，缺值即绑定失败；
 * （三）同一进程的基础文档与环境覆盖文档在 AI 面前缀下必须键结构一致；（四）受管 schema 的版本与指纹只有一个事实来源
 * （仓库清单），且任何主源码都不许把版本号或 64 位十六进制指纹写死；（五）跨进程读写租户时使用的 MDC 键必须与组件
 * 默认键同源。用户明确要求「配置先不写，启动时补充」，因此这里断言的是键的合同与缺省即失败的边界，不校验具体值。
 * English summary: {@code GatewayProfileParityTest} applies Rule 7 — "multi-environment configuration files must stay
 * consistent in configuration, though not necessarily in values" — to the three processes this Plan ships (Admin, the
 * MCP data plane and the LLM gateway), and it asserts <b>keys</b> rather than values: all three must bind one
 * deployment-identity prefix with one identical key set and identical constraints (tenant, trusted identity tenant,
 * service audit principal, expected managed schema version/fingerprint, managed-DDL role flag), because a diverging key
 * in a process that shares the same managed tables is a cross-process tenancy mismatch. The read-only roles reference
 * operator-supplied environment variables and disable managed DDL. Missing identity values fail binding at startup.
 * Within one process the base document and each environment overlay
 * must agree on the key structure under the AI-plane prefixes; the managed schema's version and fingerprint have exactly
 * one source of truth (the repository manifest) and no main source may hard-code either the version or a 64-hex
 * fingerprint; and the MDC keys used to carry tenancy must share one origin with the component defaults. The user asked
 * for configuration to be supplied at startup, so this asserts key contracts and fail-closed boundaries, not concrete
 * values.
 *
 * 用法 / Usage: 源码级与文档级门禁；只读三个模块的 {@code src/main} 与其 profile 文档，不启动 Spring 上下文、不连库、
 * 不开容器。/ A source- and document-level gate that only reads the three modules' {@code src/main} trees and profile
 * documents; no Spring context, database or container is started.
 */
class GatewayProfileParityTest {

    private static final ObjectMapper MANIFEST_MAPPER = new ObjectMapper();

    /** 中文说明：三个受管进程及其部署身份绑定类的相对位置。 English summary: the three managed processes and where their deployment-identity binding classes live. */
    private static final Map<String, String> IDENTITY_BINDINGS = Map.of(
            "stellar-enclosure-yuheng-admin", "src/main/java/top/egon/cola/component/yuheng/admin/config/GatewayPersistenceProperties.java",
            "stellar-enclosure-mcp-access-service",
            "src/main/java/top/egon/cola/component/yuheng/mcp/engine/config/McpPersistenceProperties.java",
            "stellar-enclosure-model-access-service", "src/main/java/top/egon/cola/component/yuheng/llm/config/LlmPersistenceProperties.java");

    /** 中文说明：本 Plan 的 AI 面配置前缀，基础文档与环境覆盖文档必须在这些前缀下保持键一致。
     * {@code egon.cola.component.yuheng.*}（Tianshu 注册与上报）不属于本 Plan 的合同面，其 local 覆盖差异已登记为审计发现。
     * English summary: the AI-plane prefixes whose key structure must agree between a base document and its overlays.
     * {@code egon.cola.component.yuheng.*} (Tianshu registration and reporting) is outside this Plan's contract surface,
     * and its local-overlay divergence is registered as an audit finding. */
    private static final List<String> AI_PREFIXES = List.of(
            "yuheng.persistence.",
            "yuheng.knowledge.",
            "yuheng.llm.",
            "yuheng.admin.openapi.",
            "egon.cola.component.mybatis-plus.");

    /** 中文说明：运维必须提供的部署身份键，任何 profile 文档写死它们都是越权。 English summary: the deployment-identity keys the operator must supply; pinning any of them in a profile document is a breach. */
    private static final String PERSISTENCE_PREFIX = "yuheng.persistence.";
    private static final List<String> OPERATOR_ONLY_PREFIXES = List.of(
            PERSISTENCE_PREFIX, "egon.cola.component.mybatis-plus.");
    private static final List<String> REQUIRED_DEPLOYMENT_KEYS = List.of(
            "tenant-id", "identity-tenant-id", "service-user-id", "expected-schema-version", "expected-schema-sha256");

    private static final Pattern FIELD = Pattern.compile("private\\s+[\\w.<>, ]+?\\s+(\\w+);");
    private static final Pattern SIXTY_FOUR_HEX = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern BLOCK_COMMENT = Pattern.compile("/\\*.*?\\*/", Pattern.DOTALL);
    private static final Pattern LINE_COMMENT = Pattern.compile("//[^\\n]*");

    private static final String MYBATIS_PREFIX = "egon.cola.component.mybatis-plus.";
    private static final String OUTBOX_LOGICAL_TABLE_EXCLUSION = "tenant-id.ignored-tables[0]";
    private static final List<String> ADMIN_BASE_DATA_SCOPE_KEYS = List.of(
            "data-scope.enabled",
            "data-scope.require-context",
            "data-scope.ignored-tables[0]",
            "data-scope.ignored-tables[1]",
            "data-scope.ignored-tables[2]",
            "data-scope.ignored-tables[3]",
            "data-scope.ignored-tables[4]",
            "data-scope.ignored-tables[5]");
    private static final List<String> ADMIN_BASE_MYBATIS_KEYS = Stream.concat(
            Stream.of(OUTBOX_LOGICAL_TABLE_EXCLUSION),
            ADMIN_BASE_DATA_SCOPE_KEYS.stream()).toList();
    private static final String ADMIN_MODULE = "stellar-enclosure-yuheng-admin";
    private static final Path ADMIN_BASE = Path.of("..").resolve(ADMIN_MODULE).resolve("src/main/resources/application.yml");

    private static final Path ADMIN_MANIFEST = Path.of("src/main/resources/db/egon-mp/repository-manifest.json");

    @Test
    @DisplayName("三个进程绑定同一个部署身份前缀与同一组身份键")
    void allProcessesBindOneIdentityWithTheSameKeys() {
        Map<String, List<String>> expected = new LinkedHashMap<>();
        expected.put("tenant-id", List.of("NotNull", "Positive"));
        expected.put("identity-tenant-id", List.of("NotNull", "Positive"));
        expected.put("service-user-id", List.of("NotBlank", "Size"));
        expected.put("expected-schema-version", List.of("NotBlank", "Size"));
        expected.put("expected-schema-sha256", List.of("NotBlank", "Pattern"));
        expected.put("managed-ddl-enabled", List.of("NotNull"));

        Map<String, Map<String, List<String>>> observed = new LinkedHashMap<>();
        IDENTITY_BINDINGS.forEach((module, relativePath) -> observed.put(module,
                identityKeys(source(module, relativePath))));

        assertThat(observed).hasSize(IDENTITY_BINDINGS.size());
        observed.forEach((module, keys) ->
                assertThat(keys).as("identity keys declared by " + module).isEqualTo(expected));
    }

    @Test
    @DisplayName("三个进程都用严格绑定的 yuheng.persistence 前缀")
    void allProcessesUseTheSameStrictlyBoundPrefix() {
        IDENTITY_BINDINGS.forEach((module, relativePath) -> {
            java.util.regex.Matcher prefix = PREFIX.matcher(source(module, relativePath));

            assertThat(prefix.find()).as("prefix of " + module).isTrue();
            assertThat(prefix.group(1)).as("prefix of " + module).isEqualTo("yuheng.persistence");
            assertThat(source(module, relativePath)).as(module + " must reject unknown keys")
                    .contains("ignoreUnknownFields = false");
        });
    }

    @Test
    @DisplayName("部署身份在任何进程里都没有默认值")
    void noProcessDefaultsAnyDeploymentIdentityValue() {
        IDENTITY_BINDINGS.forEach((module, relativePath) -> {
            String text = source(module, relativePath);
            for (Map.Entry<String, List<String>> entry : identityKeys(text).entrySet()) {
                String declaration = fieldDeclaration(text, entry.getKey());

                assertThat(declaration).as(module + " key " + entry.getKey())
                        .doesNotContain("=")
                        .doesNotMatch("(?s).*\\b(null|0L|1L)\\b.*");
            }
        });
    }

    @Test
    @DisplayName("没有 profile 文档写死部署身份或 MDC 键，缺值只能由运维补齐")
    void noProfileDocumentCarriesTheDeploymentIdentity() throws IOException {
        List<Path> documents = profileDocuments();

        assertThat(documents).isNotEmpty();
        for (Path document : documents) {
            boolean readOnlyRole = !document.startsWith(Path.of("..", ADMIN_MODULE));
            var propertySources = new YamlPropertySourceLoader()
                    .load(document.toString(), new FileSystemResource(document));
            for (String prefix : OPERATOR_ONLY_PREFIXES) {
                List<String> keys = leafKeys(document, prefix);
                if (readOnlyRole && prefix.equals(PERSISTENCE_PREFIX)) {
                    assertThat(keys).containsExactlyInAnyOrderElementsOf(
                            Stream.concat(REQUIRED_DEPLOYMENT_KEYS.stream(), Stream.of("managed-ddl-enabled")).toList());
                    for (String key : REQUIRED_DEPLOYMENT_KEYS) {
                        String variable = "YUHENG_PERSISTENCE_" + key.replace('-', '_').toUpperCase(Locale.ROOT);
                        assertThat(propertySources.stream().map(source -> source.getProperty(prefix + key))
                                .filter(java.util.Objects::nonNull).toList())
                                .as("%s requires operator input for %s", document, key).containsExactly("${" + variable + "}");
                    }
                    assertThat(propertySources.stream().map(source -> source.getProperty(prefix + "managed-ddl-enabled"))
                            .filter(java.util.Objects::nonNull).toList()).containsExactly(false);
                } else if (readOnlyRole && prefix.equals(MYBATIS_PREFIX)) {
                    assertThat(keys).containsExactly("ddl.enabled");
                    assertThat(propertySources.stream().map(source -> source.getProperty(prefix + "ddl.enabled"))
                            .filter(java.util.Objects::nonNull).toList()).containsExactly(false);
                } else if (document.equals(ADMIN_BASE) && prefix.equals(MYBATIS_PREFIX)) {
                    assertThat(keys).containsExactlyElementsOf(ADMIN_BASE_MYBATIS_KEYS);
                    assertThat(propertySources.stream().map(source -> source.getProperty(MYBATIS_PREFIX + OUTBOX_LOGICAL_TABLE_EXCLUSION))
                            .filter(java.util.Objects::nonNull).toList()).containsExactly("egon_cola_outbox_message");
                    assertThat(propertySources.stream().map(source -> source.getProperty(MYBATIS_PREFIX + "data-scope.enabled"))
                            .filter(java.util.Objects::nonNull).toList()).containsExactly(true);
                    assertThat(propertySources.stream().map(source -> source.getProperty(MYBATIS_PREFIX + "data-scope.require-context"))
                            .filter(java.util.Objects::nonNull).toList()).containsExactly(false);
                } else {
                    assertThat(keys).as("%s must not pin %s", document, prefix).isEmpty();
                }
            }
        }
    }

    @Test
    @DisplayName("同一进程的基础文档与环境覆盖文档在 AI 面前缀下键结构一致")
    void baseAndOverlayKeepTheSameAiKeyStructure() throws IOException {
        int compared = 0;
        int sharedKeyFacts = 0;
        for (String module : IDENTITY_BINDINGS.keySet()) {
            Path base = Path.of("..").resolve(module).resolve("src/main/resources/application.yml");
            if (!Files.exists(base)) {
                continue;
            }
            Map<String, List<String>> baseKeys = keysByPrefix(base);
            for (Path overlay : overlays(module)) {
                Map<String, List<String>> overlayKeys = keysByPrefix(overlay);
                for (String prefix : AI_PREFIXES) {
                    List<String> expected = baseKeys.getOrDefault(prefix, List.of());
                    if (module.equals(ADMIN_MODULE) && prefix.equals(MYBATIS_PREFIX)) {
                        expected = expected.stream().filter(key -> !ADMIN_BASE_MYBATIS_KEYS.contains(key)).toList();
                    }
                    assertThat(overlayKeys.getOrDefault(prefix, List.of()))
                            .as("%s overlay %s under %s", module, overlay.getFileName(), prefix)
                            .containsExactlyInAnyOrderElementsOf(expected);
                    compared++;
                    sharedKeyFacts += baseKeys.getOrDefault(prefix, List.of()).size();
                }
            }
        }

        assertThat(compared).as("each declared overlay must be compared on every AI prefix").isPositive();
        assertThat(sharedKeyFacts)
                .as("at least one AI key is really declared in a bundled profile document")
                .isPositive();
    }

    @Test
    @DisplayName("受管 schema 只有一个版本与指纹事实来源，且不被任何主源码写死")
    void theManagedSchemaExpectationHasOneSourceOfTruth() throws IOException, NoSuchAlgorithmException {
        JsonNode manifest = MANIFEST_MAPPER.readTree(Files.readString(ADMIN_MANIFEST, StandardCharsets.UTF_8));
        assertThat(manifest.path("family").asText()).isEqualTo("web");
        JsonNode scripts = manifest.path("scripts");
        assertThat(scripts.isArray()).isTrue();
        assertThat(scripts).hasSize(5);
        List<String> versions = new ArrayList<>();
        for (JsonNode script : scripts) {
            String version = script.path("version").asText();
            String fingerprint = script.path("sha256").asText();
            assertThat(version).matches("\\d{8}_\\d{3}");
            assertThat(fingerprint).matches("[0-9a-f]{64}");
            Path sql = Path.of("src/main/resources").resolve(script.path("path").asText());
            assertThat(sql).isRegularFile();
            assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(sql))))
                    .as("manifest fingerprint must match final SQL bytes for %s", version)
                    .isEqualTo(fingerprint);
            versions.add(version);
        }
        assertThat(versions).containsExactly("20260922_001", "20261116_002", "20261117_003", "20261117_004", "20261214_001");

        List<String> hardCoded = new ArrayList<>();
        for (String module : IDENTITY_BINDINGS.keySet()) {
            for (Path path : mainSources(module)) {
                String code = codeOnly(Files.readString(path, StandardCharsets.UTF_8));
                if (SIXTY_FOUR_HEX.matcher(code).find() || versions.stream().anyMatch(code::contains)) {
                    hardCoded.add(path.toString());
                }
            }
        }
        assertThat(hardCoded).isEmpty();

        List<Path> manifestReaders = new ArrayList<>();
        for (String module : IDENTITY_BINDINGS.keySet()) {
            for (Path path : mainSources(module)) {
                if (codeOnly(Files.readString(path, StandardCharsets.UTF_8)).contains("repository-manifest")) {
                    manifestReaders.add(path);
                }
            }
        }
        assertThat(manifestReaders).hasSize(1);
        assertThat(manifestReaders.get(0).getFileName().toString()).isEqualTo("GatewayManagedDdlFactory.java");
    }

    @Test
    @DisplayName("跨进程携带租户的 MDC 键与组件默认键同源")
    void theMdcKeysMatchTheComponentDefaults() {
        EgonColaMybatisPlusProperties defaults = new EgonColaMybatisPlusProperties();
        String componentDefaults = new EgonColaMybatisPlusProperties().getAudit().getUserIdMdcKey();
        String mcpAdapter = source("stellar-enclosure-mcp-access-service",
                "src/main/java/top/egon/cola/component/yuheng/mcp/engine/mcp/adapter/support/"
                        + "McpGatewayPersistenceContext.java");
        assertThat(mcpAdapter)
                .contains("persistenceContextComponent.call(null, work)")
                .contains("persistenceProperties.getServiceUserId()")
                .doesNotContain("TENANT_MDC_KEY", "USER_MDC_KEY", "MDC.put(\"tenantId\"", "MDC.put(\"userId\"");
        assertThat(defaults.getTenantId().getMdcKey()).isEqualTo("tenantId");
        assertThat(componentDefaults).isEqualTo("userId");

        for (Map.Entry<String, String> entry : Map.of(
                "stellar-enclosure-yuheng-admin", "src/main/java/top/egon/cola/component/yuheng/admin/config/"
                        + "GatewayPersistenceContextComponent.java",
                "stellar-enclosure-mcp-access-service", "src/main/java/top/egon/cola/component/yuheng/mcp/engine/config/"
                        + "McpPersistenceContextComponent.java",
                "stellar-enclosure-model-access-service", "src/main/java/top/egon/cola/component/yuheng/llm/config/"
                        + "LlmPersistenceContextComponent.java").entrySet()) {
            String context = source(entry.getKey(), entry.getValue());

            assertThat(context).as(entry.getKey() + " must read the tenant key from the component")
                    .contains("getTenantId().getMdcKey()");
            assertThat(context).as(entry.getKey() + " must read the audit key from the component")
                    .contains("getAudit().getUserIdMdcKey()");
            assertThat(context).doesNotContain("\"tenantId\"");
            assertThat(context).doesNotContain("\"userId\"");
        }
    }

    private static final Pattern PREFIX = Pattern.compile("prefix\\s*=\\s*\"([^\"]+)\"");

    /**
     * 中文说明：把绑定类源码里的字段读成「配置键 → 约束注解」的有序映射，作为跨进程比对的事实。
     * English summary: Reads a binding class into an ordered {@code config key -> constraint annotations} map, which is
     * the fact three processes are compared on.
     * @param source 参数 绑定类源码；parameter the binding class source.
     * @return 返回 键到注解集的映射；returns the key-to-annotations mapping.
     */
    private static Map<String, List<String>> identityKeys(String source) {
        Map<String, List<String>> keys = new LinkedHashMap<>();
        List<String> pending = new ArrayList<>();
        for (String rawLine : source.split("\n")) {
            String line = rawLine.trim();
            if (line.startsWith("public class") || line.startsWith("class ")) {
                pending.clear();
            } else if (line.startsWith("@")) {
                pending.add(line.substring(1).replaceAll("[(:].*", ""));
            } else {
                java.util.regex.Matcher field = FIELD.matcher(line);
                if (field.matches() && !line.contains(" static ")) {
                    keys.put(kebab(field.group(1)), List.copyOf(pending));
                    pending.clear();
                }
            }
        }
        return keys;
    }

    private static String fieldDeclaration(String source, String kebabKey) {
        for (String rawLine : source.split("\n")) {
            java.util.regex.Matcher field = FIELD.matcher(rawLine.trim());
            if (field.matches() && kebab(field.group(1)).equals(kebabKey)) {
                return rawLine.trim();
            }
        }
        throw new AssertionError("no field declaration for key " + kebabKey);
    }

    private static String kebab(String name) {
        return name.replaceAll("([a-z0-9])([A-Z])", "$1-$2").toLowerCase(Locale.ROOT);
    }

    private static String source(String module, String relativePath) {
        Path path = Path.of("..").resolve(module).resolve(relativePath);
        try {
            return Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new UncheckedIOException("cannot read " + path, failure);
        }
    }

    private static List<Path> mainSources(String module) throws IOException {
        try (Stream<Path> paths = Files.walk(Path.of("..").resolve(module).resolve("src/main/java"))) {
            return paths.filter(path -> path.toString().endsWith(".java")).sorted().toList();
        }
    }

    private List<Path> profileDocuments() throws IOException {
        List<Path> documents = new ArrayList<>();
        for (String module : IDENTITY_BINDINGS.keySet()) {
            documents.addAll(profileDocuments(module));
        }
        return documents;
    }

    private static List<Path> profileDocuments(String module) throws IOException {
        Path root = Path.of("..").resolve(module).resolve("src/main/resources");
        if (!Files.exists(root)) {
            return List.of();
        }
        try (Stream<Path> paths = Files.list(root)) {
            return paths.filter(path -> path.getFileName().toString().startsWith("application"))
                    .filter(path -> path.getFileName().toString().endsWith(".yml"))
                    .sorted()
                    .toList();
        }
    }

    private static List<Path> overlays(String module) throws IOException {
        List<Path> overlays = new ArrayList<>(profileDocuments(module));
        overlays.remove(Path.of("..").resolve(module).resolve("src/main/resources/application.yml"));
        return overlays;
    }

    private static Map<String, List<String>> keysByPrefix(Path document) throws IOException {
        Map<String, List<String>> grouped = new LinkedHashMap<>();
        for (String prefix : AI_PREFIXES) {
            grouped.put(prefix, leafKeys(document, prefix));
        }
        return grouped;
    }

    private static List<String> leafKeys(Path document, String prefix) throws IOException {
        List<String> keys = new ArrayList<>();
        for (PropertySource<?> source : new YamlPropertySourceLoader()
                .load(document.getFileName().toString(), new FileSystemResource(document))) {
            if (source instanceof EnumerablePropertySource<?> enumerable) {
                for (String name : enumerable.getPropertyNames()) {
                    if (name.startsWith(prefix)) {
                        keys.add(name.substring(prefix.length()));
                    }
                }
            }
        }
        return keys;
    }

    private static String codeOnly(String text) {
        return LINE_COMMENT.matcher(BLOCK_COMMENT.matcher(text).replaceAll(" ")).replaceAll(" ");
    }
}
