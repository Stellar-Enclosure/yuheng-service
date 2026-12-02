package top.egon.cola.component.yuheng.admin.tenantingress.service;

import top.egon.cola.component.yuheng.admin.tenantingress.config.TenantIngressPublisherProperties.ServiceEndpointBO;

import java.time.Duration;

/** An access token is bound to the configured receiver or authority, requested scope and caller budget. */
@FunctionalInterface
public interface TenantIngressPublisherTokenProvider {
    String bearer(ServiceEndpointBO endpoint, String scope, Duration remaining);

    default void invalidate(ServiceEndpointBO endpoint, String scope, Duration remaining) { }
}
