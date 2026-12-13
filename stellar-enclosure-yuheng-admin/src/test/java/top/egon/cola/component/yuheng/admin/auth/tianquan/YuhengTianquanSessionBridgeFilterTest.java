package top.egon.cola.component.yuheng.admin.auth.tianquan;

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import top.egon.cola.component.yuheng.admin.config.GatewayPersistenceProperties;
import top.egon.cola.component.yuheng.admin.permission.GatewayPermissionCodes;
import top.egon.cola.platform.tianquan.jianshen.starter.security.Rbac3UserDetails;

import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class YuhengTianquanSessionBridgeFilterTest {

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void bridgesOpaqueTianquanTokenIntoRbac3SecurityContext() throws Exception {
        GatewayPersistenceProperties persistence = new GatewayPersistenceProperties();
        persistence.setIdentityTenantId(119667689788309504L);
        YuhengTianquanActorResolver resolver = req -> new YuhengTianquanActor(
                1L, "control", true, 100L, "admin", Set.of("yuheng"));
        YuhengTianquanSessionBridgeFilter filter = new YuhengTianquanSessionBridgeFilter(resolver, null, persistence);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/yuheng/groups");
        request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer tq_opaque_token_123");
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicReference<HttpServletRequest> seenRequest = new AtomicReference<>();
        AtomicReference<Object> seenPrincipal = new AtomicReference<>();
        FilterChain chain = (req, res) -> {
            seenRequest.set((HttpServletRequest) req);
            seenPrincipal.set(SecurityContextHolder.getContext().getAuthentication().getPrincipal());
        };

        filter.doFilter(request, response, chain);

        assertEquals(200, response.getStatus());
        assertNotNull(seenRequest.get());
        assertNull(seenRequest.get().getHeader(HttpHeaders.AUTHORIZATION));
        Rbac3UserDetails principal = assertInstanceOf(Rbac3UserDetails.class, seenPrincipal.get());
        assertEquals("119667689788309504", principal.identity().tenantId());
        assertEquals("admin", principal.identity().subject());
        assertTrue(principal.snapshot().permissions().contains(GatewayPermissionCodes.READ));
        assertTrue(principal.snapshot().permissions().contains(GatewayPermissionCodes.GROUPS_WRITE));
    }

    @Test
    void skipsJwtTokensAndRejectsUnsubscribedUser() throws Exception {
        YuhengTianquanActorResolver resolver = req -> new YuhengTianquanActor(
                2L, "test2", false, 200L, "bob", Set.of("portal"));
        YuhengTianquanSessionBridgeFilter filter = new YuhengTianquanSessionBridgeFilter(resolver, null, null);

        MockHttpServletRequest jwtRequest = new MockHttpServletRequest("GET", "/api/v1/yuheng/groups");
        jwtRequest.addHeader(HttpHeaders.AUTHORIZATION, "Bearer header.payload.signature");
        MockHttpServletResponse jwtResponse = new MockHttpServletResponse();
        AtomicReference<String> seenHeader = new AtomicReference<>();
        filter.doFilter(jwtRequest, jwtResponse, (req, res) ->
                seenHeader.set(((HttpServletRequest) req).getHeader(HttpHeaders.AUTHORIZATION)));
        assertEquals("Bearer header.payload.signature", seenHeader.get());

        MockHttpServletRequest unsubRequest = new MockHttpServletRequest("GET", "/api/v1/yuheng/groups");
        unsubRequest.addHeader(HttpHeaders.AUTHORIZATION, "Bearer tq_unsub_token");
        MockHttpServletResponse unsubResponse = new MockHttpServletResponse();
        filter.doFilter(unsubRequest, unsubResponse, (req, res) -> {
            throw new AssertionError("Should not reach filter chain");
        });
        assertEquals(403, unsubResponse.getStatus());
    }
}
