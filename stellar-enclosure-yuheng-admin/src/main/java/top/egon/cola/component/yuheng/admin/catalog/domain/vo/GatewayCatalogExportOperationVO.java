package top.egon.cola.component.yuheng.admin.catalog.domain.vo;

import top.egon.cola.component.yuheng.admin.catalog.domain.bo.GatewayOperationDefinitionBO;
import top.egon.cola.component.yuheng.admin.permission.GatewayPermissionCodes;
import top.egon.cola.platform.tianquan.jianshen.contract.permission.PermissionManifest;
import top.egon.cola.platform.tianquan.jianshen.contract.permission.ResourceType;
import top.egon.cola.platform.tianquan.jianshen.contract.permission.annotation.FieldPermissions;
import top.egon.cola.platform.tianquan.jianshen.contract.permission.annotation.PermissionGroup;
import top.egon.cola.platform.tianquan.jianshen.contract.permission.annotation.PermissionResource;

import java.util.Map;

/**
 * 中文说明：{@code GatewayCatalogExportOperationVO} 是接口目录导出文档用的完整操作载体，聚合目录层级项、提供方服务标识与当前生效的出入参 Schema 定义。
 * English summary: {@code GatewayCatalogExportOperationVO} aggregates the catalog hierarchy item, provider service identity, and current operation definition schema for interface documentation export.
 */
public record GatewayCatalogExportOperationVO(
        @PermissionResource(key = "yuheng.field.GatewayCatalogExportOperationVO.item", type = ResourceType.FIELD,
                labelPage = "gateway.permissions", labelKey = "field.operation",
                allowedPrincipals = {PermissionManifest.PrincipalType.USER, PermissionManifest.PrincipalType.SERVICE},
                oauthScopes = GatewayPermissionCodes.READ)
        @FieldPermissions(valueType = PermissionManifest.JsonFieldType.OBJECT,
                plainRead = @PermissionGroup(codes = GatewayPermissionCodes.READ))
        GatewayCatalogOperationVO item,
        @PermissionResource(key = "yuheng.field.GatewayCatalogExportOperationVO.providerServiceIdentity", type = ResourceType.FIELD,
                labelPage = "gateway.permissions", labelKey = "field.providerServiceIdentity",
                allowedPrincipals = {PermissionManifest.PrincipalType.USER, PermissionManifest.PrincipalType.SERVICE},
                oauthScopes = GatewayPermissionCodes.READ)
        @FieldPermissions(valueType = PermissionManifest.JsonFieldType.OBJECT,
                plainRead = @PermissionGroup(codes = GatewayPermissionCodes.READ))
        Map<String, Object> providerServiceIdentity,
        @PermissionResource(key = "yuheng.field.GatewayCatalogExportOperationVO.definition", type = ResourceType.FIELD,
                labelPage = "gateway.permissions", labelKey = "field.definition",
                allowedPrincipals = {PermissionManifest.PrincipalType.USER, PermissionManifest.PrincipalType.SERVICE},
                oauthScopes = GatewayPermissionCodes.READ)
        @FieldPermissions(valueType = PermissionManifest.JsonFieldType.OBJECT,
                plainRead = @PermissionGroup(codes = GatewayPermissionCodes.READ))
        GatewayOperationDefinitionBO definition
) {
}
