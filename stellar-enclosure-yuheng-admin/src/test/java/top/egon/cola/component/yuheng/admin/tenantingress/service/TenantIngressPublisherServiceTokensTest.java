package top.egon.cola.component.yuheng.admin.tenantingress.service;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import top.egon.cola.component.yuheng.admin.tenantingress.config.TenantIngressPublisherProperties;
import top.egon.cola.component.yuheng.admin.tenantingress.config.TenantIngressPublisherProperties.ServiceEndpointBO;
import top.egon.cola.platform.tianquan.shoubing.contract.ServiceTokenContext;
import top.egon.cola.platform.tianquan.shoubing.starter.client.IdpServiceOAuth2Client;
import top.egon.cola.platform.tianquan.shoubing.starter.client.IdpServiceTokenRequest;
import top.egon.cola.platform.tianquan.shoubing.starter.client.ServiceAuthorizationKey;
import top.egon.cola.platform.tianquan.shoubing.starter.ingress.TenantIngressReceiverEnum;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TenantIngressPublisherServiceTokensTest {
    private static final URI ISSUER = URI.create("https://issuer.fixture.invalid/tenants/123");
    private static final String ROUTE_READ = "service:tenant-ingress:route-read";
    private static final String ROUTE_REPORT = "service:tenant-ingress:route-report";
    private static final String ACK = "service:tenant-ingress:ack";
    private static final Duration BUDGET = Duration.ofMillis(375);
    private final IdpServiceOAuth2Client oauth = mock(IdpServiceOAuth2Client.class);
    private final ServiceEndpointBO authority = endpoint("tianshu", "/internal/v1/tenant-ingress/route-publications:resolve");
    private final ServiceEndpointBO receiver = endpoint("jianshen", "/internal/v1/tenant-ingress/preload-acks:resolve");
    private final TenantIngressPublisherProperties properties = TenantIngressPublisherProperties.builder()
            .authority(authority).receivers(Map.of(TenantIngressReceiverEnum.JIANSHEN, receiver)).build();
    private final TenantIngressPublisherServiceTokens tokens = new TenantIngressPublisherServiceTokens(oauth, properties);

    @Test
    void acquiresAndEvictsOnlyTheExactRegistrationAppAudienceContextControlTenantAndScope() {
        var read = request(authority, ROUTE_READ);
        var report = request(authority, ROUTE_REPORT);
        var ack = request(receiver, ACK);
        var bearer = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "fixture-token",
                Instant.parse("2026-12-02T14:00:00Z"), Instant.parse("2026-12-02T14:01:00Z"));
        when(oauth.authorizeBounded(read, ISSUER.toASCIIString(), BUDGET)).thenReturn(bearer);
        assertThat(tokens.bearer(authority, ROUTE_READ, BUDGET)).isEqualTo("fixture-token");
        tokens.invalidate(authority, ROUTE_REPORT, BUDGET);
        tokens.invalidate(receiver, ACK, BUDGET);
        verify(oauth).invalidateBounded(report, ISSUER.toASCIIString(), BUDGET);
        verify(oauth).invalidateBounded(ack, ISSUER.toASCIIString(), BUDGET);
    }

    @Test
    void rejectsInjectedEndpointAndScopeBeforeCallingOAuth() {
        var unbound = endpoint("foreign", "/internal/v1/tenant-ingress/route-publications:resolve");
        assertThatThrownBy(() -> tokens.bearer(unbound, ROUTE_READ, BUDGET)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tokens.bearer(receiver, ROUTE_READ, BUDGET)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tokens.bearer(authority, ACK, BUDGET)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tokens.bearer(authority, "openid", BUDGET)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(oauth);
    }

    @Test
    void resolvesConfiguredAuthorizationKeysWithoutMintingAndRejectsIssuerMismatch() {
        when(oauth.authorizationKey(any())).thenAnswer(call -> ServiceAuthorizationKey.from(
                call.getArgument(0), ISSUER.toASCIIString(), "projected-publisher", 2, "fixture-transport", 1));
        tokens.verifyConfiguration();
        verify(oauth).authorizationKey(request(authority, ROUTE_READ));
        verify(oauth).authorizationKey(request(authority, ROUTE_REPORT));
        verify(oauth).authorizationKey(request(receiver, ACK));
        when(oauth.authorizationKey(request(authority, ROUTE_READ))).thenReturn(ServiceAuthorizationKey.from(
                request(authority, ROUTE_READ), "https://wrong.fixture.invalid/tenants/123", "wrong", 1));
        assertThatThrownBy(tokens::verifyConfiguration).hasMessage("TENANT_INGRESS_SERVICE_BINDING_INVALID");
    }

    @Test
    void preservesTheConfiguredPlatformReceiverContextWithoutATenant() {
        String probe = "service:tenant-ingress:probe";
        URI issuer = URI.create("https://issuer.fixture.invalid/platform");
        var platform = endpoint("shoubing", "/internal/v1/tenant-ingress/preload-acks:resolve")
                .setIssuer(issuer).setContext(ServiceTokenContext.PLATFORM).setControlTenantId(null);
        properties.setReceivers(Map.of(TenantIngressReceiverEnum.SHOUBING, platform));
        tokens.invalidate(platform, probe, BUDGET);
        verify(oauth).invalidateBounded(new IdpServiceTokenRequest(platform.getRegistrationId(), platform.getAppId(),
                platform.getAudience(), ServiceTokenContext.PLATFORM, null, Set.of(probe)), issuer.toASCIIString(), BUDGET);
    }

    private static IdpServiceTokenRequest request(ServiceEndpointBO endpoint, String scope) {
        return new IdpServiceTokenRequest(endpoint.getRegistrationId(), endpoint.getAppId(), endpoint.getAudience(),
                ServiceTokenContext.TENANT, "123", Set.of(scope));
    }

    private static ServiceEndpointBO endpoint(String resource, String path) {
        return new ServiceEndpointBO().setUrl(URI.create("https://" + resource + ".fixture.invalid" + path))
                .setSslBundle("fixture-ca").setRegistrationId(resource + "-publisher").setAppId("publisher-app")
                .setIssuer(ISSUER).setAudience(URI.create("https://" + resource + ".fixture.invalid/api"))
                .setContext(ServiceTokenContext.TENANT).setControlTenantId("123");
    }
}
