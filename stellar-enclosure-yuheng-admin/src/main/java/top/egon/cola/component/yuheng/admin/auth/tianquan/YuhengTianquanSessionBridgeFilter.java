package top.egon.cola.component.yuheng.admin.auth.tianquan;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import top.egon.cola.component.yuheng.admin.config.GatewayPersistenceProperties;
import top.egon.cola.component.yuheng.admin.permission.GatewayPermissionCodes;
import top.egon.cola.platform.tianquan.auth.starter.TianquanClientCredentialsClient;
import top.egon.cola.platform.tianquan.auth.starter.TianquanJwtVerificationException;
import top.egon.cola.platform.tianquan.auth.starter.TianquanJwtVerifier;
import top.egon.cola.platform.tianquan.auth.starter.TianquanVerifiedJwtVO;
import top.egon.cola.platform.tianquan.auth.starter.datascope.TianquanDataScopeContext;
import top.egon.cola.platform.tianquan.auth.starter.datascope.TianquanDataScopeProvider;
import top.egon.cola.platform.tianquan.auth.starter.datascope.TianquanMeDataScopeVO;
import top.egon.cola.platform.tianquan.jianshen.contract.authorization.ActiveRoleDescriptor;
import top.egon.cola.platform.tianquan.jianshen.contract.authorization.RuntimePolicyBinding;
import top.egon.cola.platform.tianquan.jianshen.contract.authorization.SystemAuthorizationSnapshot;
import top.egon.cola.platform.tianquan.jianshen.contract.permission.CatalogScope;
import top.egon.cola.platform.tianquan.jianshen.contract.permission.EffectivePermissionSnapshot;
import top.egon.cola.platform.tianquan.jianshen.contract.permission.ManifestDigests;
import top.egon.cola.platform.tianquan.jianshen.contract.permission.PermissionManifest;
import top.egon.cola.platform.tianquan.jianshen.starter.permission.PermissionPolicyRegistry;
import top.egon.cola.platform.tianquan.jianshen.starter.security.Rbac3UserDetails;
import top.egon.cola.platform.tianquan.shoubing.contract.AuthenticationContext;
import top.egon.cola.platform.tianquan.shoubing.contract.IdentityPrincipal;
import top.egon.cola.platform.tianquan.shoubing.starter.security.VerifiedUserTokenCarrier;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bridges verified Tianquan opaque session tokens (e.g. {@code tq_...}) into Yuheng's
 * {@link Rbac3UserDetails} security context while leaving legacy OAuth2 JWT requests untouched.
 */
@Slf4j
public class YuhengTianquanSessionBridgeFilter extends OncePerRequestFilter {

    public static final String TOKEN_ID_PREFIX = "tq-session-";
    private static final ConcurrentHashMap<String, SystemAuthorizationSnapshot> ACTIVE_BRIDGED_SNAPSHOTS =
            new ConcurrentHashMap<>();

    public static SystemAuthorizationSnapshot getBridgedSnapshot(String tokenId) {
        return tokenId == null ? null : ACTIVE_BRIDGED_SNAPSHOTS.get(tokenId);
    }

    private static final Set<String> YUHENG_PERMISSIONS = Set.of(
            GatewayPermissionCodes.READ,
            GatewayPermissionCodes.APPLICATIONS_WRITE,
            GatewayPermissionCodes.CATALOG_WRITE,
            GatewayPermissionCodes.CREDENTIALS_WRITE,
            GatewayPermissionCodes.DRAFTS_WRITE,
            GatewayPermissionCodes.EXPOSURES_REOPEN,
            GatewayPermissionCodes.EXPOSURES_WRITE,
            GatewayPermissionCodes.GROUPS_WRITE,
            GatewayPermissionCodes.LLM_READ,
            GatewayPermissionCodes.LLM_WRITE,
            GatewayPermissionCodes.MCP_APPROVE,
            GatewayPermissionCodes.MCP_READ,
            GatewayPermissionCodes.MCP_RUNTIME_READ,
            GatewayPermissionCodes.MCP_TEST,
            GatewayPermissionCodes.MCP_WRITE,
            GatewayPermissionCodes.RELEASES_WRITE
    );

    private static final Set<String> BRIDGE_SCOPES = buildBridgeScopes();
    private static final List<String> BRIDGE_AUTHORITIES = buildBridgeAuthorities();

    private static Set<String> buildBridgeScopes() {
        LinkedHashSet<String> scopes = new LinkedHashSet<>(YUHENG_PERMISSIONS);
        scopes.add("yuheng");
        return Set.copyOf(scopes);
    }

    private static List<String> buildBridgeAuthorities() {
        LinkedHashSet<String> authorities = new LinkedHashSet<>();
        for (String perm : YUHENG_PERMISSIONS) {
            authorities.add("SCOPE_" + perm);
            authorities.add("CAP_" + perm);
        }
        return List.copyOf(authorities);
    }

    private static final String APP_CODE = "yuheng";

    private final YuhengTianquanActorResolver actorResolver;
    private final RegistryMetadata registryMetadata;
    private final GatewayPersistenceProperties persistenceProperties;
    private final TianquanJwtVerifier jwtVerifier;
    private final TianquanDataScopeProvider dataScopeProvider;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public YuhengTianquanSessionBridgeFilter(
            YuhengTianquanActorResolver actorResolver,
            PermissionPolicyRegistry policyRegistry,
            GatewayPersistenceProperties persistenceProperties) {
        this(actorResolver, policyRegistry, persistenceProperties, null, null);
    }

    public YuhengTianquanSessionBridgeFilter(
            YuhengTianquanActorResolver actorResolver,
            PermissionPolicyRegistry policyRegistry,
            GatewayPersistenceProperties persistenceProperties,
            TianquanJwtVerifier jwtVerifier) {
        this(actorResolver, policyRegistry, persistenceProperties, jwtVerifier, null);
    }

    public YuhengTianquanSessionBridgeFilter(
            YuhengTianquanActorResolver actorResolver,
            PermissionPolicyRegistry policyRegistry,
            GatewayPersistenceProperties persistenceProperties,
            TianquanJwtVerifier jwtVerifier,
            TianquanDataScopeProvider dataScopeProvider) {
        this.actorResolver = actorResolver;
        this.registryMetadata = RegistryMetadata.extract(policyRegistry);
        this.persistenceProperties = persistenceProperties;
        this.jwtVerifier = jwtVerifier;
        this.dataScopeProvider = dataScopeProvider;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        if (path == null || !path.startsWith("/api/v1/")) {
            return true;
        }
        String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authHeader == null || !authHeader.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return true;
        }
        String token = authHeader.substring(7).trim();
        if (token.isEmpty()) {
            return true;
        }
        if (token.indexOf('.') < 0) {
            return false;
        }
        return jwtVerifier == null || !jwtVerifier.isTianquanJwt(token);
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String rawBearer = request.getHeader(HttpHeaders.AUTHORIZATION).substring(7).trim();
        YuhengTianquanActor actor;
        TianquanMeDataScopeVO meDataScope;
        try {
            if (jwtVerifier != null && jwtVerifier.isTianquanJwt(rawBearer)) {
                VerifiedSession session = verifyTianquanJwtLocally(rawBearer, request);
                actor = session.actor();
                meDataScope = session.dataScope();
            } else {
                actor = actorResolver.requireActor(request);
                if (!actor.hasApp(APP_CODE)) {
                    writeError(response, 403, "当前租户未开通玉衡网关应用权限");
                    return;
                }
                meDataScope = loadUserDataScope(rawBearer);
            }
        } catch (YuhengTianquanSessionException ex) {
            writeError(response, ex.getStatus().value(), ex.getMessage());
            return;
        }

        if (!actor.hasApp(APP_CODE)) {
            writeError(response, 403, "当前租户未开通玉衡网关应用权限");
            return;
        }

        String tenantId = persistenceProperties != null && persistenceProperties.getIdentityTenantId() != null
                ? Long.toString(persistenceProperties.getIdentityTenantId())
                : Long.toString(actor.tenantId());
        String subject = actor.username() != null && !actor.username().isBlank()
                ? actor.username().trim()
                : (actor.userId() != null ? "user-" + actor.userId() : "tianquan-user");
        String roleCode = actor.superAdmin() ? "SYSTEM_SUPER_ADMIN" : "TENANT_YUHENG_USER";
        String roleId = actor.superAdmin() ? "1" : "2";
        Instant now = Instant.now();
        Instant expiresAt = now.plusSeconds(3600);

        String tokenId = TOKEN_ID_PREFIX + tenantId + "-" + UUID.randomUUID();
        IdentityPrincipal identity = new IdentityPrincipal(
                subject,
                tenantId,
                tokenId,
                BRIDGE_SCOPES,
                now,
                expiresAt,
                AuthenticationContext.password()
        );

        CatalogScope catalogScope = registryMetadata.resolveScope(tenantId);
        EffectivePermissionSnapshot permissionSnapshot = new EffectivePermissionSnapshot(
                "https://tianquan.stellar.internal/tenants/" + tenantId,
                subject,
                catalogScope,
                "1",
                "1",
                "1",
                new EffectivePermissionSnapshot.ActiveRoleContext("yuheng", List.of(roleId), List.of(roleId)),
                List.copyOf(YUHENG_PERMISSIONS),
                expiresAt
        );
        SystemAuthorizationSnapshot snapshot = new SystemAuthorizationSnapshot(
                tenantId,
                subject,
                actor.userId() != null ? Long.toString(actor.userId()) : subject,
                "yuheng",
                1L,
                1L,
                List.of(roleId),
                List.of(new ActiveRoleDescriptor(roleId, roleCode, "yuheng")),
                null,
                YUHENG_PERMISSIONS,
                registryMetadata.resourceCodes(),
                Map.of(),
                Map.of(),
                "tianquan-session-bridge",
                now,
                expiresAt,
                permissionSnapshot,
                registryMetadata.policyBinding()
        );
        Rbac3UserDetails userDetails = new Rbac3UserDetails(identity, snapshot);
        LinkedHashSet<GrantedAuthority> authorities = new LinkedHashSet<>(userDetails.getAuthorities());
        for (String authority : BRIDGE_AUTHORITIES) {
            authorities.add(new SimpleGrantedAuthority(authority));
        }
        UsernamePasswordAuthenticationToken auth =
                UsernamePasswordAuthenticationToken.authenticated(userDetails, null, authorities);
        SecurityContextHolder.getContext().setAuthentication(auth);

        HttpServletRequest sanitized = new AuthorizationStrippedRequestWrapper(request);
        VerifiedUserTokenCarrier.set(sanitized, rawBearer);
        ACTIVE_BRIDGED_SNAPSHOTS.put(tokenId, snapshot);
        try {
            if (meDataScope != null) {
                try (TianquanDataScopeContext.ScopeToken ignored = TianquanDataScopeContext.openActor(meDataScope)) {
                    filterChain.doFilter(sanitized, response);
                }
            } else {
                filterChain.doFilter(sanitized, response);
            }
        } finally {
            ACTIVE_BRIDGED_SNAPSHOTS.remove(tokenId);
            VerifiedUserTokenCarrier.clear(sanitized);
        }
    }

    private VerifiedSession verifyTianquanJwtLocally(String rawToken, HttpServletRequest request) {
        final TianquanVerifiedJwtVO verified;
        try {
            verified = jwtVerifier.verifyAccessToken(rawToken);
        } catch (TianquanJwtVerificationException ex) {
            throw YuhengTianquanSessionException.unauthorized(ex.getMessage());
        }
        if (verified.kind() == TianquanVerifiedJwtVO.TokenKind.USER_ACCESS) {
            String headerTenantId = request.getHeader(TianquanClientCredentialsClient.HEADER_TENANT_ID);
            if (headerTenantId != null && !headerTenantId.isBlank()
                    && !headerTenantId.trim().equals(String.valueOf(verified.tenantId()))) {
                throw YuhengTianquanSessionException.forbidden("请求头租户与当前登录令牌租户不匹配");
            }
            String headerTenantCode = request.getHeader(TianquanClientCredentialsClient.HEADER_TENANT_CODE);
            if (headerTenantCode != null && !headerTenantCode.isBlank()
                    && verified.tenantCode() != null && !verified.tenantCode().isBlank()
                    && !headerTenantCode.trim().equalsIgnoreCase(verified.tenantCode())) {
                throw YuhengTianquanSessionException.forbidden("请求头租户编码与当前登录令牌租户不匹配");
            }
            TianquanMeDataScopeVO dataScope = loadUserDataScope(rawToken);
            Set<String> subscribedApps = (dataScope != null && !dataScope.subscribedApps().isEmpty())
                    ? dataScope.subscribedApps()
                    : Set.of(APP_CODE);
            boolean superAdmin = verified.superAdmin() || (dataScope != null && dataScope.superAdmin());
            YuhengTianquanActor actor = new YuhengTianquanActor(
                    verified.tenantId(),
                    verified.tenantCode() == null ? "" : verified.tenantCode(),
                    superAdmin,
                    verified.userId(),
                    verified.username() == null ? "" : verified.username(),
                    subscribedApps
            );
            return new VerifiedSession(actor, dataScope);
        }
        if (verified.kind() == TianquanVerifiedJwtVO.TokenKind.SERVICE_ACCESS) {
            if (!verified.audience().contains(APP_CODE) && !verified.audience().contains("stellar-internal")) {
                throw YuhengTianquanSessionException.forbidden("服务客户端令牌未获授访问玉衡网关资源 (audience=yuheng)");
            }
            long tenantId = resolveHeaderLong(request.getHeader(TianquanClientCredentialsClient.HEADER_TENANT_ID),
                    persistenceProperties != null && persistenceProperties.getIdentityTenantId() != null
                            ? persistenceProperties.getIdentityTenantId()
                            : 1L);
            String tenantCode = request.getHeader(TianquanClientCredentialsClient.HEADER_TENANT_CODE);
            String normalizedTenantCode = tenantCode == null ? "" : tenantCode.trim();
            Long actingUserId = resolveOptionalLong(request.getHeader(TianquanClientCredentialsClient.HEADER_ACTING_USER_ID));
            YuhengTianquanActor actor = new YuhengTianquanActor(
                    tenantId,
                    normalizedTenantCode,
                    true,
                    actingUserId,
                    "client:" + verified.clientId(),
                    Set.of(APP_CODE)
            );
            TianquanMeDataScopeVO serviceScope = TianquanMeDataScopeVO.serviceAll(
                    tenantId,
                    normalizedTenantCode,
                    verified.clientId()
            );
            return new VerifiedSession(actor, serviceScope);
        }
        throw YuhengTianquanSessionException.unauthorized("不支持的天权令牌类型");
    }

    private TianquanMeDataScopeVO loadUserDataScope(String rawToken) {
        if (dataScopeProvider == null) {
            return null;
        }
        try {
            Optional<TianquanMeDataScopeVO> loaded = dataScopeProvider.load(rawToken, APP_CODE);
            if (loaded == null || loaded.isEmpty()) {
                throw YuhengTianquanSessionException.forbidden("当前账号缺少玉衡网关数据权限上下文");
            }
            return loaded.get();
        } catch (YuhengTianquanSessionException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.warn("Failed to load Tianquan DataScope for Yuheng: {}", ex.getMessage());
            throw YuhengTianquanSessionException.unauthorized("天权数据权限校验服务暂不可用");
        }
    }

    private record VerifiedSession(YuhengTianquanActor actor, TianquanMeDataScopeVO dataScope) {
    }

    private static long resolveHeaderLong(String headerVal, long fallback) {
        Long parsed = resolveOptionalLong(headerVal);
        return parsed != null && parsed > 0L ? parsed : fallback;
    }

    private static Long resolveOptionalLong(String headerVal) {
        if (headerVal == null || headerVal.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(headerVal.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private void writeError(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setHeader("Cache-Control", "no-store");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", status == 403 ? "YUHENG_ADMIN_CAPABILITY_REQUIRED" : "YUHENG_ADMIN_AUTHENTICATION_REQUIRED");
        body.put("message", message);
        body.put("timestamp", Instant.now().toString());
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }

    private record RegistryMetadata(
            List<CatalogScope> expectedScopes,
            RuntimePolicyBinding policyBinding,
            Set<String> resourceCodes
    ) {
        CatalogScope resolveScope(String tenantId) {
            if (!expectedScopes.isEmpty()) {
                for (CatalogScope scope : expectedScopes) {
                    if (tenantId.equals(scope.tenantId())) {
                        return scope;
                    }
                }
                CatalogScope template = expectedScopes.getFirst();
                return new CatalogScope(
                        template.catalogScopeId(),
                        tenantId,
                        template.businessCode(),
                        template.applicationCode(),
                        template.namespaceCode(),
                        template.environment());
            }
            return new CatalogScope("1", tenantId, "xingyuan", "yuheng", "default", "test");
        }

        @SuppressWarnings("unchecked")
        static RegistryMetadata extract(PermissionPolicyRegistry registry) {
            if (registry == null) {
                String fallback = "0".repeat(64);
                return new RegistryMetadata(
                        List.of(),
                        new RuntimePolicyBinding("yuheng-java", "1", fallback, fallback, fallback),
                        Set.of());
            }
            try {
                PermissionManifest manifest = (PermissionManifest) readField(registry, "manifest");
                ManifestDigests digests = (ManifestDigests) readField(registry, "digests");
                String artifactDigest = (String) readField(registry, "artifactDigest");
                Map<String, ?> resources = (Map<String, ?>) readField(registry, "resources");
                List<CatalogScope> scopes = (List<CatalogScope>) readField(registry, "expectedScopes");
                String safeArtifactDigest = artifactDigest != null && artifactDigest.matches("[0-9a-f]{64}")
                        ? artifactDigest
                        : "0".repeat(64);
                RuntimePolicyBinding binding = manifest != null && digests != null && artifactDigest != null
                        ? new RuntimePolicyBinding(
                                manifest.producer().id(),
                                "1",
                                safeArtifactDigest,
                                digests.policyDigest(),
                                digests.manifestDigest())
                        : new RuntimePolicyBinding(
                                "yuheng-java",
                                "1",
                                safeArtifactDigest,
                                safeArtifactDigest,
                                safeArtifactDigest);
                Set<String> keys = resources == null ? Set.of() : Set.copyOf(resources.keySet());
                List<CatalogScope> safeScopes = scopes == null ? List.of() : List.copyOf(scopes);
                log.info("Initialized Yuheng Tianquan session bridge metadata: scopes={}, resources={}, bindingPresent={}",
                        safeScopes.size(), keys.size(), binding != null);
                return new RegistryMetadata(safeScopes, binding, keys);
            } catch (Exception ex) {
                log.warn("Failed to extract PermissionPolicyRegistry metadata for Yuheng Tianquan session bridge: {}", ex.getMessage());
                String fallback = "0".repeat(64);
                return new RegistryMetadata(
                        List.of(),
                        new RuntimePolicyBinding("yuheng-java", "1", fallback, fallback, fallback),
                        Set.of());
            }
        }

        private static Object readField(Object target, String name) throws Exception {
            Field f = target.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return f.get(target);
        }
    }

    private static final class AuthorizationStrippedRequestWrapper extends HttpServletRequestWrapper {
        AuthorizationStrippedRequestWrapper(HttpServletRequest request) {
            super(request);
        }

        @Override
        public String getHeader(String name) {
            if (HttpHeaders.AUTHORIZATION.equalsIgnoreCase(name)) {
                return null;
            }
            return super.getHeader(name);
        }

        @Override
        public Enumeration<String> getHeaders(String name) {
            if (HttpHeaders.AUTHORIZATION.equalsIgnoreCase(name)) {
                return Collections.emptyEnumeration();
            }
            return super.getHeaders(name);
        }
    }
}
