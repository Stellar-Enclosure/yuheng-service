package top.egon.cola.component.yuheng.admin.scope.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import top.egon.cola.component.yuheng.admin.group.domain.bo.GatewayGroupBO;
import top.egon.cola.component.yuheng.admin.group.repository.GatewayGroupRepository;
import top.egon.cola.component.yuheng.admin.scope.domain.dto.GatewayScopeQueryDTO;
import top.egon.cola.component.yuheng.admin.scope.service.GatewayScopeBindingReader.BindingVO;
import top.egon.cola.component.yuheng.admin.application.domain.bo.GatewayApplicationBO;
import top.egon.cola.component.yuheng.admin.application.repository.GatewayApplicationRepository;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GatewayScopeServiceTest {

    private GatewayScopeBindingReader client;

    private GatewayApplicationRepository applications;

    private GatewayScopeService service;

    @BeforeEach
    void setUp() {
        client = mock(GatewayScopeBindingReader.class);
        applications = mock(GatewayApplicationRepository.class);
        service = new GatewayScopeService(client, applications);
    }

    @Test
    void mapsTwoNamespaceBindingsToOneGatewayApplication() {
        when(client.bindings(any())).thenReturn(List.of(
                binding("binding-default", "default", true),
                binding("binding-ops", "ops", true)
        ));
        when(applications.findAllByDeletedFalseOrderByCreatedAtDesc())
                .thenReturn(List.of(application("yuheng-order")));

        assertThat(service.list())
                .extracting(
                        top.egon.cola.component.yuheng.admin.scope.domain.vo.GatewayScopeVO::namespace,
                        top.egon.cola.component.yuheng.admin.scope.domain.vo.GatewayScopeVO::gatewayApplicationId
                )
                .containsExactly(
                        tuple("default", "yuheng-order"),
                        tuple("ops", "yuheng-order")
                );
    }

    @Test
    void reportsDdcFailureInsteadOfReturningStaticScopes() {
        when(client.bindings(any()))
                .thenThrow(new IllegalStateException("offline"));

        assertThatThrownBy(service::list)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Tianshu scope catalog");
    }

    @Test
    @SuppressWarnings("unchecked")
    void synthesizesLocalScopesFromApplicationsGroupsAndDefaultsWhenLogicalCatalogDisabled() {
        ObjectProvider<GatewayScopeBindingReader> noReader = mock(ObjectProvider.class);
        when(noReader.getIfAvailable()).thenReturn(null);
        GatewayGroupRepository groups = mock(GatewayGroupRepository.class);
        when(groups.findAllByDeletedFalseOrderByCreatedAtDesc()).thenReturn(List.of(
                GatewayGroupBO.builder().id("101").gatewayGroupCode("ziwei-edge").displayName("Ziwei Edge")
                        .env("test").namespace("ziwei-test").enabled(true).build()
        ));
        ObjectProvider<GatewayGroupRepository> groupProvider = mock(ObjectProvider.class);
        when(groupProvider.getIfAvailable()).thenReturn(groups);
        when(applications.findAllByDeletedFalseOrderByCreatedAtDesc())
                .thenReturn(List.of(application("yuheng-order")));

        GatewayScopeService localService = new GatewayScopeService(
                noReader, applications, groupProvider, "xingyuan", "ziwei-test", "test", "yuheng");

        var scopes = localService.list();
        assertThat(scopes)
                .extracting(
                        top.egon.cola.component.yuheng.admin.scope.domain.vo.GatewayScopeVO::bizCode,
                        top.egon.cola.component.yuheng.admin.scope.domain.vo.GatewayScopeVO::namespace,
                        top.egon.cola.component.yuheng.admin.scope.domain.vo.GatewayScopeVO::env,
                        top.egon.cola.component.yuheng.admin.scope.domain.vo.GatewayScopeVO::gatewayApplicationId
                )
                .contains(
                        tuple("retail", "default", "local", "yuheng-order"),
                        tuple("xingyuan", "ziwei-test", "test", null)
                );

        BindingVO created = localService.requireEnabled(
                new GatewayScopeQueryDTO("xingyuan", "ziwei-test", "test", "demo-api"));
        assertThat(created.enabled()).isTrue();
        assertThat(created.appCode()).isEqualTo("demo-api");
    }

    private BindingVO binding(
            String bindingId,
            String namespace,
            boolean enabled) {
        return new BindingVO(
                bindingId,
                "retail",
                namespace,
                "local",
                "tianshu-order",
                "order",
                "Order",
                enabled
        );
    }

    private GatewayApplicationBO application(String id) {
        return new GatewayApplicationBO(
                id,
                "retail",
                "order",
                "Order",
                "local",
                "default",
                null,
                "admin",
                Instant.parse("2026-08-01T00:00:00Z")
        );
    }
}
