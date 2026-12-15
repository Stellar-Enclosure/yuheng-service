package top.egon.cola.component.yuheng.admin.catalog.domain.dto;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 中文说明：{@code GatewayCatalogQueryDTO} 是不可变查询参数载体，封装接口目录分页列表与目录树的统一过滤条件（支持多选应用 ID 列表、四维作用域、来源、协议、关键字及分页参数）。
 * English summary: {@code GatewayCatalogQueryDTO} is an immutable query carrier encapsulating unified filter criteria for interface catalog pagination and tree queries.
 *
 * @param applicationIds 多选应用 ID 列表；为空时查询作用域内全部应用。
 * @param bizCode 业务线编码过滤条件。
 * @param namespace 命名空间过滤条件。
 * @param env 环境编码过滤条件。
 * @param appCode 应用编码过滤条件。
 * @param keyword 关键字过滤条件。
 * @param sourceType 来源类型过滤条件（MANUAL / RPC_DESCRIPTOR / OPENAPI31）。
 * @param protocol 协议过滤条件（HTTP / RPC）。
 * @param page 页码（从 1 开始）。
 * @param size 每页大小（1..200）。
 */
public record GatewayCatalogQueryDTO(
        List<String> applicationIds,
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

    public GatewayCatalogQueryDTO {
        applicationIds = normalizeList(applicationIds);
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
