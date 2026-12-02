package top.egon.cola.component.yuheng.admin.tenantingress.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import top.egon.cola.component.yuheng.admin.tenantingress.config.TenantIngressPublisherProperties;
import top.egon.cola.component.yuheng.admin.tenantingress.config.TenantIngressPublisherProperties.ServiceEndpointBO;
import top.egon.cola.platform.tianquan.shoubing.contract.ServiceTokenContext;
import top.egon.cola.platform.tianquan.shoubing.starter.client.IdpServiceOAuth2Client;
import top.egon.cola.platform.tianquan.shoubing.starter.client.IdpServiceTokenRequest;
import top.egon.cola.platform.tianquan.shoubing.starter.ingress.TenantIngressReceiverEnum;

import java.time.Duration;
import java.util.Set;

@Slf4j
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public final class TenantIngressPublisherServiceTokens implements TenantIngressPublisherTokenProvider {
    static final String ROUTE_READ = "service:tenant-ingress:route-read";
    static final String ROUTE_REPORT = "service:tenant-ingress:route-report";
    private static final String ACK = "service:tenant-ingress:ack";
    private static final String PROBE = "service:tenant-ingress:probe";

    @Qualifier("tenantIngressPublisherOAuth") private final IdpServiceOAuth2Client oauth;
    private final TenantIngressPublisherProperties properties;

    /** Resolves the local credential-projection keys without requesting access tokens. */
    public void verifyConfiguration() {
        verify(properties.getAuthority(), ROUTE_READ);
        verify(properties.getAuthority(), ROUTE_REPORT);
        properties.getReceivers().forEach((receiver, endpoint) -> {
            verify(endpoint, ACK);
            if (probes(receiver)) verify(endpoint, PROBE);
        });
    }

    @Override
    public String bearer(ServiceEndpointBO endpoint, String scope, Duration remaining) {
        var request = request(endpoint, scope);
        try {
            var token = oauth.authorizeBounded(request, endpoint.getIssuer().toASCIIString(), remaining);
            if (token != null && token.getTokenValue() != null && !token.getTokenValue().isBlank()) {
                return token.getTokenValue();
            }
        } catch (RuntimeException failure) {
            log.debug("Tenant ingress publisher authorization unavailable: {}", failure.getClass().getSimpleName());
        }
        throw new IllegalStateException("TENANT_INGRESS_SERVICE_AUTHORIZATION_UNAVAILABLE");
    }

    @Override
    public void invalidate(ServiceEndpointBO endpoint, String scope, Duration remaining) {
        var request = request(endpoint, scope);
        try {
            oauth.invalidateBounded(request, endpoint.getIssuer().toASCIIString(), remaining);
        } catch (RuntimeException failure) {
            log.debug("Tenant ingress publisher token invalidation unavailable: {}", failure.getClass().getSimpleName());
            throw new IllegalStateException("TENANT_INGRESS_SERVICE_AUTHORIZATION_UNAVAILABLE");
        }
    }

    private void verify(ServiceEndpointBO endpoint, String scope) {
        try {
            var key = oauth.authorizationKey(request(endpoint, scope));
            if (key != null && endpoint.getIssuer().toASCIIString().equals(key.issuer())
                    && key.credentialVersion() > 0 && key.bindingVersion() > 0 && !key.bindingId().isBlank()) return;
        } catch (RuntimeException failure) {
            log.debug("Tenant ingress service binding unavailable: {}", failure.getClass().getSimpleName());
        }
        throw invalid();
    }

    private IdpServiceTokenRequest request(ServiceEndpointBO endpoint, String scope) {
        if (endpoint == null || scope == null || !bound(endpoint, scope) || endpoint.getContext() == null
                || endpoint.getIssuer() == null || !endpoint.isControlIdentityValid()
                || (ROUTE_READ.equals(scope) || ROUTE_REPORT.equals(scope)) && endpoint.getContext() != ServiceTokenContext.TENANT) {
            throw invalid();
        }
        try {
            return new IdpServiceTokenRequest(endpoint.getRegistrationId(), endpoint.getAppId(), endpoint.getAudience(),
                    endpoint.getContext(), endpoint.getControlTenantId(), Set.of(scope));
        } catch (RuntimeException malformed) {
            throw invalid();
        }
    }

    private boolean bound(ServiceEndpointBO endpoint, String scope) {
        return switch (scope) {
            case ROUTE_READ, ROUTE_REPORT -> endpoint.equals(properties.getAuthority());
            case ACK -> properties.getReceivers().containsValue(endpoint);
            case PROBE -> properties.getReceivers().entrySet().stream()
                    .anyMatch(receiver -> probes(receiver.getKey()) && endpoint.equals(receiver.getValue()));
            default -> false;
        };
    }

    private static boolean probes(TenantIngressReceiverEnum receiver) {
        return receiver == TenantIngressReceiverEnum.TIANSHU || receiver == TenantIngressReceiverEnum.SHOUBING;
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("TENANT_INGRESS_SERVICE_BINDING_INVALID");
    }
}
