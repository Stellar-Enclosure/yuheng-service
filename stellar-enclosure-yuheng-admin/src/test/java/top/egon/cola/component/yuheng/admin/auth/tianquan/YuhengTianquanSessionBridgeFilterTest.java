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

    @Test
    void verifiesTianquanUserJwtLocallyViaSessionStoreAndServiceJwtWithoutHttpCallback() throws Exception {
        var kpGen = java.security.KeyPairGenerator.getInstance("RSA");
        kpGen.initialize(2048);
        var kp = kpGen.generateKeyPair();
        var pub = (java.security.interfaces.RSAPublicKey) kp.getPublic();
        var priv = (java.security.interfaces.RSAPrivateKey) kp.getPrivate();

        var props = new top.egon.cola.platform.tianquan.auth.starter.TianquanAuthProperties();
        props.setIssuer("https://tianquan.stellar.internal");
        var sessionStore = new top.egon.cola.platform.tianquan.auth.starter.InMemoryTianquanSessionStore();
        var verifier = new top.egon.cola.platform.tianquan.auth.starter.TianquanJwtVerifier(
                props, sessionStore, () -> java.util.Map.of("kid-1", pub), java.time.Clock.systemUTC());

        java.time.Instant now = java.time.Instant.now();
        sessionStore.saveSession(1L, 100L, "web",
                new top.egon.cola.platform.tianquan.auth.starter.TianquanSessionRecordVO(
                        "sid-1", "at-1", null, 0L, "rt-1", null, 0L,
                        now.plusSeconds(900).toString(), now.plusSeconds(86400).toString(), now.toString(),
                        "127.0.0.1", "Test", "control", "stellar-tester", true, 10L, 1L),
                86400L);

        var userJwt = new com.nimbusds.jwt.SignedJWT(
                new com.nimbusds.jose.JWSHeader.Builder(com.nimbusds.jose.JWSAlgorithm.RS256)
                        .keyID("kid-1").type(new com.nimbusds.jose.JOSEObjectType("at+jwt")).build(),
                new com.nimbusds.jwt.JWTClaimsSet.Builder()
                        .issuer("https://tianquan.stellar.internal")
                        .subject("100")
                        .jwtID("at-1")
                        .issueTime(java.util.Date.from(now))
                        .expirationTime(java.util.Date.from(now.plusSeconds(900)))
                        .claim("sub_type", "USER")
                        .claim("tid", 1L)
                        .claim("tcode", "control")
                        .claim("ch", "web")
                        .claim("sid", "sid-1")
                        .claim("uname", "stellar-tester")
                        .claim("sa", true)
                        .build());
        userJwt.sign(new com.nimbusds.jose.crypto.RSASSASigner(priv));

        // Resolver throws if invoked — proving zero HTTP callback to Tianquan!
        YuhengTianquanActorResolver failingResolver = req -> {
            throw new AssertionError("HTTP actorResolver must NOT be invoked for Tianquan JWT");
        };
        YuhengTianquanSessionBridgeFilter filter = new YuhengTianquanSessionBridgeFilter(
                failingResolver, null, null, verifier);

        MockHttpServletRequest userReq = new MockHttpServletRequest("GET", "/api/v1/yuheng/groups");
        userReq.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + userJwt.serialize());
        MockHttpServletResponse userRes = new MockHttpServletResponse();
        AtomicReference<Object> seenPrincipal = new AtomicReference<>();
        filter.doFilter(userReq, userRes, (req, res) ->
                seenPrincipal.set(SecurityContextHolder.getContext().getAuthentication().getPrincipal()));
        assertEquals(200, userRes.getStatus());
        Rbac3UserDetails userPrincipal = assertInstanceOf(Rbac3UserDetails.class, seenPrincipal.get());
        assertEquals("stellar-tester", userPrincipal.identity().subject());

        // Revoke Redis channel -> immediate 401
        sessionStore.revokeChannel(1L, 100L, "web");
        SecurityContextHolder.clearContext();
        MockHttpServletResponse revokedRes = new MockHttpServletResponse();
        filter.doFilter(userReq, revokedRes, (req, res) -> {
            throw new AssertionError("Revoked JWT must not pass filter");
        });
        assertEquals(401, revokedRes.getStatus());

        // M2M client_credentials JWT (sub_type=CLIENT) verified locally with zero Redis hit
        var m2mJwt = new com.nimbusds.jwt.SignedJWT(
                new com.nimbusds.jose.JWSHeader.Builder(com.nimbusds.jose.JWSAlgorithm.RS256)
                        .keyID("kid-1").type(new com.nimbusds.jose.JOSEObjectType("at+jwt")).build(),
                new com.nimbusds.jwt.JWTClaimsSet.Builder()
                        .issuer("https://tianquan.stellar.internal")
                        .subject("tianji-agent-m2m")
                        .audience("yuheng")
                        .jwtID("m2m-1")
                        .issueTime(java.util.Date.from(now))
                        .expirationTime(java.util.Date.from(now.plusSeconds(1800)))
                        .claim("sub_type", "CLIENT")
                        .claim("client_id", "tianji-agent-m2m")
                        .claim("scope", "gateway:read")
                        .build());
        m2mJwt.sign(new com.nimbusds.jose.crypto.RSASSASigner(priv));

        MockHttpServletRequest m2mReq = new MockHttpServletRequest("GET", "/api/v1/yuheng/groups");
        m2mReq.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + m2mJwt.serialize());
        m2mReq.addHeader("X-Tenant-Id", "2");
        MockHttpServletResponse m2mRes = new MockHttpServletResponse();
        AtomicReference<Object> m2mPrincipal = new AtomicReference<>();
        filter.doFilter(m2mReq, m2mRes, (req, res) ->
                m2mPrincipal.set(SecurityContextHolder.getContext().getAuthentication().getPrincipal()));
        assertEquals(200, m2mRes.getStatus());
        Rbac3UserDetails svcDetails = assertInstanceOf(Rbac3UserDetails.class, m2mPrincipal.get());
        assertEquals("client:tianji-agent-m2m", svcDetails.identity().subject());
        assertEquals("2", svcDetails.identity().tenantId());
    }
}
