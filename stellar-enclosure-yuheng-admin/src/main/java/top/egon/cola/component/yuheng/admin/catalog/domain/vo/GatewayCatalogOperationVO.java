package top.egon.cola.component.yuheng.admin.catalog.domain.vo;

import top.egon.cola.component.yuheng.admin.permission.GatewayPermissionCodes;
import top.egon.cola.platform.tianquan.jianshen.contract.permission.PermissionManifest;
import top.egon.cola.platform.tianquan.jianshen.contract.permission.ResourceType;
import top.egon.cola.platform.tianquan.jianshen.contract.permission.annotation.FieldPermissions;
import top.egon.cola.platform.tianquan.jianshen.contract.permission.annotation.PermissionGroup;
import top.egon.cola.platform.tianquan.jianshen.contract.permission.annotation.PermissionResource;

/**
 * 中文说明：{@code GatewayCatalogOperationVO} 是接口目录分页列表项载体，包含所属应用作用域、三级目录层级与操作元数据。
 * English summary: {@code GatewayCatalogOperationVO} is an immutable paginated catalog operation item containing application scope, three-level catalog hierarchy, and operation metadata.
 */
public record GatewayCatalogOperationVO(
        @PermissionResource(key = "yuheng.field.GatewayCatalogOperationVO.id", type = ResourceType.FIELD,
                labelPage = "gateway.permissions", labelKey = "field.id",
                allowedPrincipals = {PermissionManifest.PrincipalType.USER, PermissionManifest.PrincipalType.SERVICE},
                oauthScopes = GatewayPermissionCodes.READ)
        @FieldPermissions(valueType = PermissionManifest.JsonFieldType.STRING,
                plainRead = @PermissionGroup(codes = GatewayPermissionCodes.READ))
        String id,
        @PermissionResource(key = "yuheng.field.GatewayCatalogOperationVO.applicationId", type = ResourceType.FIELD,
                labelPage = "gateway.permissions", labelKey = "field.applicationId",
                allowedPrincipals = {PermissionManifest.PrincipalType.USER, PermissionManifest.PrincipalType.SERVICE},
                oauthScopes = GatewayPermissionCodes.READ)
        @FieldPermissions(valueType = PermissionManifest.JsonFieldType.STRING,
                plainRead = @PermissionGroup(codes = GatewayPermissionCodes.READ))
        String applicationId,
        @PermissionResource(key = "yuheng.field.GatewayCatalogOperationVO.bizCode", type = ResourceType.FIELD,
                labelPage = "gateway.permissions", labelKey = "field.bizCode",
                allowedPrincipals = {PermissionManifest.PrincipalType.USER, PermissionManifest.PrincipalType.SERVICE},
                oauthScopes = GatewayPermissionCodes.READ)
        @FieldPermissions(valueType = PermissionManifest.JsonFieldType.STRING,
                plainRead = @PermissionGroup(codes = GatewayPermissionCodes.READ))
        String bizCode,
        @PermissionResource(key = "yuheng.field.GatewayCatalogOperationVO.applicationCode", type = ResourceType.FIELD,
                labelPage = "gateway.permissions", labelKey = "field.applicationCode",
                allowedPrincipals = {PermissionManifest.PrincipalType.USER, PermissionManifest.PrincipalType.SERVICE},
                oauthScopes = GatewayPermissionCodes.READ)
        @FieldPermissions(valueType = PermissionManifest.JsonFieldType.STRING,
                plainRead = @PermissionGroup(codes = GatewayPermissionCodes.READ))
        String applicationCode,
        @PermissionResource(key = "yuheng.field.GatewayCatalogOperationVO.applicationDisplayName", type = ResourceType.FIELD,
                labelPage = "gateway.permissions", labelKey = "field.applicationDisplayName",
                allowedPrincipals = {PermissionManifest.PrincipalType.USER, PermissionManifest.PrincipalType.SERVICE},
                oauthScopes = GatewayPermissionCodes.READ)
        @FieldPermissions(valueType = PermissionManifest.JsonFieldType.STRING,
                plainRead = @PermissionGroup(codes = GatewayPermissionCodes.READ))
        String applicationDisplayName,
        @PermissionResource(key = "yuheng.field.GatewayCatalogOperationVO.env", type = ResourceType.FIELD,
                labelPage = "gateway.permissions", labelKey = "field.env",
                allowedPrincipals = {PermissionManifest.PrincipalType.USER, PermissionManifest.PrincipalType.SERVICE},
                oauthScopes = GatewayPermissionCodes.READ)
        @FieldPermissions(valueType = PermissionManifest.JsonFieldType.STRING,
                plainRead = @PermissionGroup(codes = GatewayPermissionCodes.READ))
        String env,
        @PermissionResource(key = "yuheng.field.GatewayCatalogOperationVO.namespace", type = ResourceType.FIELD,
                labelPage = "gateway.permissions", labelKey = "field.namespace",
                allowedPrincipals = {PermissionManifest.PrincipalType.USER, PermissionManifest.PrincipalType.SERVICE},
                oauthScopes = GatewayPermissionCodes.READ)
        @FieldPermissions(valueType = PermissionManifest.JsonFieldType.STRING,
                plainRead = @PermissionGroup(codes = GatewayPermissionCodes.READ))
        String namespace,
        @PermissionResource(key = "yuheng.field.GatewayCatalogOperationVO.businessCode", type = ResourceType.FIELD,
                labelPage = "gateway.permissions", labelKey = "field.businessCode",
                allowedPrincipals = {PermissionManifest.PrincipalType.USER, PermissionManifest.PrincipalType.SERVICE},
                oauthScopes = GatewayPermissionCodes.READ)
        @FieldPermissions(valueType = PermissionManifest.JsonFieldType.STRING,
                plainRead = @PermissionGroup(codes = GatewayPermissionCodes.READ))
        String businessCode,
        @PermissionResource(key = "yuheng.field.GatewayCatalogOperationVO.businessName", type = ResourceType.FIELD,
                labelPage = "gateway.permissions", labelKey = "field.businessName",
                allowedPrincipals = {PermissionManifest.PrincipalType.USER, PermissionManifest.PrincipalType.SERVICE},
                oauthScopes = GatewayPermissionCodes.READ)
        @FieldPermissions(valueType = PermissionManifest.JsonFieldType.STRING,
                plainRead = @PermissionGroup(codes = GatewayPermissionCodes.READ))
        String businessName,
        @PermissionResource(key = "yuheng.field.GatewayCatalogOperationVO.entityCode", type = ResourceType.FIELD,
                labelPage = "gateway.permissions", labelKey = "field.entityCode",
                allowedPrincipals = {PermissionManifest.PrincipalType.USER, PermissionManifest.PrincipalType.SERVICE},
                oauthScopes = GatewayPermissionCodes.READ)
        @FieldPermissions(valueType = PermissionManifest.JsonFieldType.STRING,
                plainRead = @PermissionGroup(codes = GatewayPermissionCodes.READ))
        String entityCode,
        @PermissionResource(key = "yuheng.field.GatewayCatalogOperationVO.entityName", type = ResourceType.FIELD,
                labelPage = "gateway.permissions", labelKey = "field.entityName",
                allowedPrincipals = {PermissionManifest.PrincipalType.USER, PermissionManifest.PrincipalType.SERVICE},
                oauthScopes = GatewayPermissionCodes.READ)
        @FieldPermissions(valueType = PermissionManifest.JsonFieldType.STRING,
                plainRead = @PermissionGroup(codes = GatewayPermissionCodes.READ))
        String entityName,
        @PermissionResource(key = "yuheng.field.GatewayCatalogOperationVO.interfaceGroupId", type = ResourceType.FIELD,
                labelPage = "gateway.permissions", labelKey = "field.interfaceGroupId",
                allowedPrincipals = {PermissionManifest.PrincipalType.USER, PermissionManifest.PrincipalType.SERVICE},
                oauthScopes = GatewayPermissionCodes.READ)
        @FieldPermissions(valueType = PermissionManifest.JsonFieldType.STRING,
                plainRead = @PermissionGroup(codes = GatewayPermissionCodes.READ))
        String interfaceGroupId,
        @PermissionResource(key = "yuheng.field.GatewayCatalogOperationVO.interfaceGroupCode", type = ResourceType.FIELD,
                labelPage = "gateway.permissions", labelKey = "field.interfaceGroupCode",
                allowedPrincipals = {PermissionManifest.PrincipalType.USER, PermissionManifest.PrincipalType.SERVICE},
                oauthScopes = GatewayPermissionCodes.READ)
        @FieldPermissions(valueType = PermissionManifest.JsonFieldType.STRING,
                plainRead = @PermissionGroup(codes = GatewayPermissionCodes.READ))
        String interfaceGroupCode,
        @PermissionResource(key = "yuheng.field.GatewayCatalogOperationVO.interfaceGroupName", type = ResourceType.FIELD,
                labelPage = "gateway.permissions", labelKey = "field.interfaceGroupName",
                allowedPrincipals = {PermissionManifest.PrincipalType.USER, PermissionManifest.PrincipalType.SERVICE},
                oauthScopes = GatewayPermissionCodes.READ)
        @FieldPermissions(valueType = PermissionManifest.JsonFieldType.STRING,
                plainRead = @PermissionGroup(codes = GatewayPermissionCodes.READ))
        String interfaceGroupName,
        @PermissionResource(key = "yuheng.field.GatewayCatalogOperationVO.sourceType", type = ResourceType.FIELD,
                labelPage = "gateway.permissions", labelKey = "field.sourceType",
                allowedPrincipals = {PermissionManifest.PrincipalType.USER, PermissionManifest.PrincipalType.SERVICE},
                oauthScopes = GatewayPermissionCodes.READ)
        @FieldPermissions(valueType = PermissionManifest.JsonFieldType.STRING,
                plainRead = @PermissionGroup(codes = GatewayPermissionCodes.READ))
        String sourceType,
        @PermissionResource(key = "yuheng.field.GatewayCatalogOperationVO.protocol", type = ResourceType.FIELD,
                labelPage = "gateway.permissions", labelKey = "field.protocol",
                allowedPrincipals = {PermissionManifest.PrincipalType.USER, PermissionManifest.PrincipalType.SERVICE},
                oauthScopes = GatewayPermissionCodes.READ)
        @FieldPermissions(valueType = PermissionManifest.JsonFieldType.STRING,
                plainRead = @PermissionGroup(codes = GatewayPermissionCodes.READ))
        String protocol,
        @PermissionResource(key = "yuheng.field.GatewayCatalogOperationVO.operationKey", type = ResourceType.FIELD,
                labelPage = "gateway.permissions", labelKey = "field.operationKey",
                allowedPrincipals = {PermissionManifest.PrincipalType.USER, PermissionManifest.PrincipalType.SERVICE},
                oauthScopes = GatewayPermissionCodes.READ)
        @FieldPermissions(valueType = PermissionManifest.JsonFieldType.STRING,
                plainRead = @PermissionGroup(codes = GatewayPermissionCodes.READ))
        String operationKey,
        @PermissionResource(key = "yuheng.field.GatewayCatalogOperationVO.methodIdentity", type = ResourceType.FIELD,
                labelPage = "gateway.permissions", labelKey = "field.methodIdentity",
                allowedPrincipals = {PermissionManifest.PrincipalType.USER, PermissionManifest.PrincipalType.SERVICE},
                oauthScopes = GatewayPermissionCodes.READ)
        @FieldPermissions(valueType = PermissionManifest.JsonFieldType.STRING,
                plainRead = @PermissionGroup(codes = GatewayPermissionCodes.READ))
        String methodIdentity,
        @PermissionResource(key = "yuheng.field.GatewayCatalogOperationVO.externalAccessible", type = ResourceType.FIELD,
                labelPage = "gateway.permissions", labelKey = "field.externalAccessible",
                allowedPrincipals = {PermissionManifest.PrincipalType.USER, PermissionManifest.PrincipalType.SERVICE},
                oauthScopes = GatewayPermissionCodes.READ)
        @FieldPermissions(valueType = PermissionManifest.JsonFieldType.BOOLEAN,
                plainRead = @PermissionGroup(codes = GatewayPermissionCodes.READ))
        boolean externalAccessible,
        @PermissionResource(key = "yuheng.field.GatewayCatalogOperationVO.lifecycleStatus", type = ResourceType.FIELD,
                labelPage = "gateway.permissions", labelKey = "field.lifecycleStatus",
                allowedPrincipals = {PermissionManifest.PrincipalType.USER, PermissionManifest.PrincipalType.SERVICE},
                oauthScopes = GatewayPermissionCodes.READ)
        @FieldPermissions(valueType = PermissionManifest.JsonFieldType.STRING,
                plainRead = @PermissionGroup(codes = GatewayPermissionCodes.READ))
        String lifecycleStatus,
        @PermissionResource(key = "yuheng.field.GatewayCatalogOperationVO.revision", type = ResourceType.FIELD,
                labelPage = "gateway.permissions", labelKey = "field.revision",
                allowedPrincipals = {PermissionManifest.PrincipalType.USER, PermissionManifest.PrincipalType.SERVICE},
                oauthScopes = GatewayPermissionCodes.READ)
        @FieldPermissions(valueType = PermissionManifest.JsonFieldType.NUMBER,
                plainRead = @PermissionGroup(codes = GatewayPermissionCodes.READ))
        long revision
) {
}
