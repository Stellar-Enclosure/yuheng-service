package top.egon.cola.component.yuheng.admin.scope.service;


import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import top.egon.cola.component.yuheng.admin.group.domain.bo.GatewayGroupBO;
import top.egon.cola.component.yuheng.admin.group.repository.GatewayGroupRepository;
import top.egon.cola.component.yuheng.admin.scope.service.GatewayScopeBindingReader.BindingVO;
import top.egon.cola.component.yuheng.admin.application.domain.bo.GatewayApplicationBO;
import top.egon.cola.component.yuheng.admin.application.repository.GatewayApplicationRepository;
import top.egon.cola.component.yuheng.admin.scope.domain.GatewayPhysicalApplicationKey;
import top.egon.cola.component.yuheng.admin.scope.domain.dto.GatewayScopeQueryDTO;
import top.egon.cola.component.yuheng.admin.scope.domain.vo.GatewayScopeVO;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 中文说明：{@code GatewayScopeService} 是服务组件，位于当前 Gateway 模块的相关包中，负责网关Scope服务相关的职责与边界。
 * English summary: {@code GatewayScopeService} is a gateway scope service service in the current Gateway module; it owns the gateway scope service-related responsibility and boundary.
 *
 * 用法 / Usage: 通过 Spring 容器或上层组件使用该类型；/ Use this type through the Spring container or an enclosing component; its public contract is the supported extension and invocation boundary.
 */
@Service
public class GatewayScopeService {

    /**
     * 中文说明：表示 BINDINGORDER 这一固定值；它属于 {@code GatewayScopeService} 的状态、类型或协议取值，用于保持调用方与所属类型之间的语义一致。
     * English summary: Represents the fixed value binding order; it is a state, type, or protocol value of {@code GatewayScopeService} and keeps callers aligned with the owning type.
     *
     * 用法 / Usage: 该字段通过 {@code GatewayScopeService} 的构造、初始化或业务方法使用；/ Access it through the construction, initialization, or business methods of {@code GatewayScopeService}; do not couple callers to its representation when the owning type exposes an API.
     */
    private static final Comparator<BindingVO> BINDING_ORDER =
            Comparator.comparing(BindingVO::bizCode)
                    .thenComparing(BindingVO::namespaceCode)
                    .thenComparing(BindingVO::env)
                    .thenComparing(BindingVO::appCode);

    /**
     * 中文说明：保存 客户端 对应的状态、依赖或配置值；字段类型为 {@code GatewayScopeBindingReader}，由 {@code GatewayScopeService} 在其生命周期内读取或更新。
     * English summary: Holds the state, dependency, or configuration represented by client; its type is {@code GatewayScopeBindingReader}, and {@code GatewayScopeService} reads or updates it during its lifecycle.
     *
     * 用法 / Usage: 该字段通过 {@code GatewayScopeService} 的构造、初始化或业务方法使用；/ Access it through the construction, initialization, or business methods of {@code GatewayScopeService}; do not couple callers to its representation when the owning type exposes an API.
     */
    private final GatewayScopeBindingReader client;

    /**
     * 中文说明：保存 applications 对应的状态、依赖或配置值；字段类型为 {@code GatewayApplicationRepository}，由 {@code GatewayScopeService} 在其生命周期内读取或更新。
     * English summary: Holds the state, dependency, or configuration represented by applications; its type is {@code GatewayApplicationRepository}, and {@code GatewayScopeService} reads or updates it during its lifecycle.
     *
     * 用法 / Usage: 该字段通过 {@code GatewayScopeService} 的构造、初始化或业务方法使用；/ Access it through the construction, initialization, or business methods of {@code GatewayScopeService}; do not couple callers to its representation when the owning type exposes an API.
     */
    private final GatewayApplicationRepository applications;
    private final ObjectProvider<GatewayGroupRepository> groups;
    private final String defaultBizCode;
    private final String defaultNamespace;
    private final String defaultEnv;
    private final String defaultAppCode;

    @Autowired
    public GatewayScopeService(
            @Qualifier("gatewayScopeBindingReader") ObjectProvider<GatewayScopeBindingReader> client,
            GatewayApplicationRepository applications,
            @Qualifier("mpGatewayGroupRepository") ObjectProvider<GatewayGroupRepository> groups,
            @Value("${yuheng.admin.default-biz-code:xingyuan}") String defaultBizCode,
            @Value("${yuheng.admin.default-namespace:ziwei-test}") String defaultNamespace,
            @Value("${yuheng.admin.default-env:test}") String defaultEnv,
            @Value("${yuheng.admin.default-app-code:yuheng}") String defaultAppCode) {
        this.client = client.getIfAvailable();
        this.applications = Objects.requireNonNull(applications, "applications");
        this.groups = groups;
        this.defaultBizCode = normalizeDefault(defaultBizCode, "xingyuan");
        this.defaultNamespace = normalizeDefault(defaultNamespace, "ziwei-test");
        this.defaultEnv = normalizeDefault(defaultEnv, "test");
        this.defaultAppCode = normalizeDefault(defaultAppCode, "yuheng");
    }

    public GatewayScopeService(
            @Qualifier("gatewayScopeBindingReader") ObjectProvider<GatewayScopeBindingReader> client,
            GatewayApplicationRepository applications) {
        this(client.getIfAvailable(), applications);
    }

    GatewayScopeService(
            GatewayScopeBindingReader client,
            GatewayApplicationRepository applications) {
        this.client = client;
        this.applications = applications;
        this.groups = null;
        this.defaultBizCode = "xingyuan";
        this.defaultNamespace = "ziwei-test";
        this.defaultEnv = "test";
        this.defaultAppCode = "yuheng";
    }

    /**
     * 中文说明：执行 list 操作；该方法是 {@code GatewayScopeService} 的调用入口，负责根据输入完成对应的运行时、管理面或协议处理。
     * English summary: Executes the list operation; this method is the invocation entry point on {@code GatewayScopeService} and performs the corresponding runtime, management, or protocol work.
     *
     * 用法 / Usage: 调用方式 / Usage: {@code GatewayScopeService.list(...)}。调用方应准备合法参数并处理返回值或异常；/ Call it with valid arguments and handle the return value or exception according to the owning component's lifecycle.
     * @return 返回 list 的处理结果；returns the result of the operation.
     */
    public List<GatewayScopeVO> list() {
        Map<GatewayPhysicalApplicationKey, String> connected = applications
                .findAllByDeletedFalseOrderByCreatedAtDesc().stream()
                .collect(Collectors.toMap(
                        GatewayScopeService::physicalKey,
                        GatewayApplicationBO::getId,
                        (existing, duplicate) -> existing,
                        LinkedHashMap::new
                ));
        return bindings(new GatewayScopeQueryDTO(null, null, null, null)).stream()
                .map(binding -> view(binding, connected))
                .toList();
    }

    /**
     * 中文说明：执行 bindings 操作；该方法是 {@code GatewayScopeService} 的调用入口，负责根据输入完成对应的运行时、管理面或协议处理。
     * English summary: Executes the bindings operation; this method is the invocation entry point on {@code GatewayScopeService} and performs the corresponding runtime, management, or protocol work.
     *
     * 用法 / Usage: 调用方式 / Usage: {@code GatewayScopeService.bindings(...)}。调用方应准备合法参数并处理返回值或异常；/ Call it with valid arguments and handle the return value or exception according to the owning component's lifecycle.
     * @param query 参数 query；parameter query。
     * @return 返回 bindings 的处理结果；returns the result of the operation.
     */
    public List<BindingVO> bindings(GatewayScopeQueryDTO query) {
        Objects.requireNonNull(query, "query");
        if (client == null) {
            return localBindings(query);
        }
        try {
            return client.bindings(query).stream()
                    .filter(BindingVO::enabled)
                    .sorted(BINDING_ORDER)
                    .toList();
        } catch (RuntimeException error) {
            throw new IllegalStateException(
                    "Tianshu scope catalog is unavailable",
                    error
            );
        }
    }

    public BindingVO requireEnabled(GatewayScopeQueryDTO query) {
        Objects.requireNonNull(query, "query");
        if (client == null) {
            String bizCode = requireToken(query.bizCode(), "bizCode");
            String namespace = requireToken(query.namespace(), "namespace");
            String env = requireToken(query.env(), "env");
            String appCode = requireToken(query.appCode(), "appCode");
            return localBindings(query).stream()
                    .filter(value -> exact(value, query))
                    .findFirst()
                    .orElseGet(() -> localBinding(bizCode, namespace, env, appCode, appCode));
        }
        return bindings(query).stream()
                .filter(value -> exact(value, query))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "Tianshu scope binding is not enabled"
                ));
    }

    private List<BindingVO> localBindings(GatewayScopeQueryDTO query) {
        Map<String, BindingVO> deduplicated = new LinkedHashMap<>();
        List<GatewayApplicationBO> registeredApps = applications != null
                ? applications.findAllByDeletedFalseOrderByCreatedAtDesc()
                : List.of();
        for (GatewayApplicationBO app : registeredApps) {
            if (app == null || isBlank(app.getBizCode()) || isBlank(app.getNamespace())
                    || isBlank(app.getEnv()) || isBlank(app.getApplicationCode())) {
                continue;
            }
            String displayName = isBlank(app.getDisplayName()) ? app.getApplicationCode() : app.getDisplayName();
            BindingVO vo = localBinding(app.getBizCode(), app.getNamespace(), app.getEnv(), app.getApplicationCode(), displayName);
            deduplicated.putIfAbsent(vo.bindingId(), vo);
        }
        GatewayGroupRepository groupRepo = groups != null ? groups.getIfAvailable() : null;
        if (groupRepo != null) {
            for (GatewayGroupBO group : groupRepo.findAllByDeletedFalseOrderByCreatedAtDesc()) {
                if (group == null || isBlank(group.getNamespace()) || isBlank(group.getEnv())) {
                    continue;
                }
                boolean covered = deduplicated.values().stream()
                        .anyMatch(item -> item.namespaceCode().equals(group.getNamespace()) && item.env().equals(group.getEnv()));
                if (!covered) {
                    String appCode = isBlank(group.getGatewayGroupCode()) ? defaultAppCode : group.getGatewayGroupCode();
                    String appName = isBlank(group.getDisplayName()) ? appCode : group.getDisplayName();
                    BindingVO vo = localBinding(defaultBizCode, group.getNamespace(), group.getEnv(), appCode, appName);
                    deduplicated.putIfAbsent(vo.bindingId(), vo);
                }
            }
        }
        boolean defaultCovered = deduplicated.values().stream()
                .anyMatch(item -> item.namespaceCode().equals(defaultNamespace) && item.env().equals(defaultEnv));
        if (!defaultCovered) {
            BindingVO fallback = localBinding(defaultBizCode, defaultNamespace, defaultEnv, defaultAppCode, defaultAppCode);
            deduplicated.putIfAbsent(fallback.bindingId(), fallback);
        }
        List<BindingVO> result = new ArrayList<>();
        for (BindingVO binding : deduplicated.values()) {
            if (matchesQuery(binding, query)) {
                result.add(binding);
            }
        }
        result.sort(BINDING_ORDER);
        return List.copyOf(result);
    }

    private static BindingVO localBinding(String bizCode, String namespace, String env, String appCode, String appName) {
        String id = "local:" + bizCode + ":" + namespace + ":" + env + ":" + appCode;
        return new BindingVO(id, bizCode, namespace, env, "local-" + appCode, appCode, appName, true);
    }

    private static boolean matchesQuery(BindingVO value, GatewayScopeQueryDTO query) {
        return (isBlank(query.bizCode()) || value.bizCode().equals(query.bizCode().trim()))
                && (isBlank(query.namespace()) || value.namespaceCode().equals(query.namespace().trim()))
                && (isBlank(query.env()) || value.env().equals(query.env().trim()))
                && (isBlank(query.appCode()) || value.appCode().equals(query.appCode().trim()));
    }

    private static String normalizeDefault(String value, String fallback) {
        return isBlank(value) ? fallback : value.trim();
    }

    private static String requireToken(String value, String field) {
        if (isBlank(value)) {
            throw new IllegalArgumentException(field + " is required");
        }
        return value.trim();
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    /**
     * 中文说明：执行 view 操作；该方法是 {@code GatewayScopeService} 的调用入口，负责根据输入完成对应的运行时、管理面或协议处理。
     * English summary: Executes the view operation; this method is the invocation entry point on {@code GatewayScopeService} and performs the corresponding runtime, management, or protocol work.
     *
     * 用法 / Usage: 调用方式 / Usage: {@code GatewayScopeService.view(...)}。调用方应准备合法参数并处理返回值或异常；/ Call it with valid arguments and handle the return value or exception according to the owning component's lifecycle.
     * @param binding 参数 binding；parameter binding。
     * @param connected 参数 connected；parameter connected。
     * @return 返回 view 的处理结果；returns the result of the operation.
     */
    private static GatewayScopeVO view(
            BindingVO binding,
            Map<GatewayPhysicalApplicationKey, String> connected) {
        String applicationId = connected.get(physicalKey(binding));
        return new GatewayScopeVO(
                binding.bindingId(),
                binding.bizCode(),
                binding.namespaceCode(),
                binding.env(),
                binding.appCode(),
                binding.appName(),
                applicationId != null,
                applicationId
        );
    }

    /**
     * 中文说明：执行 exact 操作；该方法是 {@code GatewayScopeService} 的调用入口，负责根据输入完成对应的运行时、管理面或协议处理。
     * English summary: Executes the exact operation; this method is the invocation entry point on {@code GatewayScopeService} and performs the corresponding runtime, management, or protocol work.
     *
     * 用法 / Usage: 调用方式 / Usage: {@code GatewayScopeService.exact(...)}。调用方应准备合法参数并处理返回值或异常；/ Call it with valid arguments and handle the return value or exception according to the owning component's lifecycle.
     * @param binding 参数 binding；parameter binding。
     * @param query 参数 query；parameter query。
     * @return 返回 exact 的处理结果；returns the result of the operation.
     */
    private static boolean exact(
            BindingVO binding,
            GatewayScopeQueryDTO query) {
        return Objects.equals(binding.bizCode(), query.bizCode())
                && Objects.equals(binding.namespaceCode(), query.namespace())
                && Objects.equals(binding.env(), query.env())
                && Objects.equals(binding.appCode(), query.appCode());
    }

    /**
     * 中文说明：执行 physical键 操作；该方法是 {@code GatewayScopeService} 的调用入口，负责根据输入完成对应的运行时、管理面或协议处理。
     * English summary: Executes the physical key operation; this method is the invocation entry point on {@code GatewayScopeService} and performs the corresponding runtime, management, or protocol work.
     *
     * 用法 / Usage: 调用方式 / Usage: {@code GatewayScopeService.physicalKey(...)}。调用方应准备合法参数并处理返回值或异常；/ Call it with valid arguments and handle the return value or exception according to the owning component's lifecycle.
     * @param application 参数 application；parameter application。
     * @return 返回 physical键 的处理结果；returns the result of the operation.
     */
    private static GatewayPhysicalApplicationKey physicalKey(
            GatewayApplicationBO application) {
        return new GatewayPhysicalApplicationKey(
                application.getBizCode(),
                application.getEnv(),
                application.getApplicationCode()
        );
    }

    /**
     * 中文说明：执行 physical键 操作；该方法是 {@code GatewayScopeService} 的调用入口，负责根据输入完成对应的运行时、管理面或协议处理。
     * English summary: Executes the physical key operation; this method is the invocation entry point on {@code GatewayScopeService} and performs the corresponding runtime, management, or protocol work.
     *
     * 用法 / Usage: 调用方式 / Usage: {@code GatewayScopeService.physicalKey(...)}。调用方应准备合法参数并处理返回值或异常；/ Call it with valid arguments and handle the return value or exception according to the owning component's lifecycle.
     * @param binding 参数 binding；parameter binding。
     * @return 返回 physical键 的处理结果；returns the result of the operation.
     */
    private static GatewayPhysicalApplicationKey physicalKey(
            BindingVO binding) {
        return new GatewayPhysicalApplicationKey(
                binding.bizCode(),
                binding.env(),
                binding.appCode()
        );
    }






}
