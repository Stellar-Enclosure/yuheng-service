package top.egon.cola.component.yuheng.admin.catalog.domain.dto;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 中文说明：{@code GatewayCatalogQueryDTO} 是不可变查询参数载体，封装接口目录分页列表、目录树与文档导出的统一过滤条件（支持多选应用 ID 列表、可选操作 ID 列表、四维作用域、来源、协议、关键字及分页参数）。
 * English summary: {@code GatewayCatalogQueryDTO} is an immutable query carrier encapsulating unified filter criteria for interface catalog pagination, tree queries, and documentation export.
 */
public record GatewayCatalogQueryDTO(
        List<String> applicationIds,
        List<String> operationIds,
        String bizCode,
        String namespace,
        String env,
        String appCode,
        String keyword,
        String sourceType,
        String protocol,
        int page,
        int size
) {

    public GatewayCatalogQueryDTO(
            List<String> applicationIds,
            String bizCode,
            String namespace,
            String env,
            String appCode,
            String keyword,
            String sourceType,
            String protocol,
            int page,
            int size) {
        this(
                applicationIds,
                List.of(),
                bizCode,
                namespace,
                env,
                appCode,
                keyword,
                sourceType,
                protocol,
                page,
                size
        );
    }

    public GatewayCatalogQueryDTO {
        applicationIds = normalizeList(applicationIds);
        operationIds = normalizeList(operationIds);
        bizCode = trimToNull(bizCode);
        namespace = trimToNull(namespace);
        env = trimToNull(env);
        appCode = trimToNull(appCode);
        keyword = trimToNull(keyword);
        sourceType = normalizeUpperFilter(sourceType);
        protocol = normalizeUpperFilter(protocol);
        page = Math.max(1, page);
        size = Math.max(1, Math.min(size, 200));
    }

    public boolean hasApplicationFilter() {
        return !applicationIds.isEmpty();
    }

    public boolean hasOperationFilter() {
        return !operationIds.isEmpty();
    }

    public String keywordLower() {
        return keyword == null ? null : keyword.toLowerCase(Locale.ROOT);
    }

    private static List<String> normalizeList(List<String> values) {
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        Set<String> deduplicated = new LinkedHashSet<>();
        for (String raw : values) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            for (String part : raw.split(",")) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) {
                    deduplicated.add(trimmed);
                }
            }
        }
        return List.copyOf(deduplicated);
    }

    private static String normalizeUpperFilter(String value) {
        String trimmed = trimToNull(value);
        if (trimmed == null || "ALL".equalsIgnoreCase(trimmed)) {
            return null;
        }
        return trimmed.toUpperCase(Locale.ROOT);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
