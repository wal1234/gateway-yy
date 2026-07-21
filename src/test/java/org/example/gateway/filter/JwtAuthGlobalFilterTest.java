package org.example.gateway.filter;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.MalformedJwtException;
import org.example.gateway.constant.GatewayConstants;
import org.example.gateway.service.TokenBlacklistService;
import org.example.gateway.util.JwtUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * JWT 鉴权过滤器单元测试。见设计文档 §5.3。
 *
 * <p>覆盖：白名单放行；缺 Token->401 MISSING_TOKEN；过期->401 TOKEN_EXPIRED；
 * 非法->401 INVALID_TOKEN；吊销->401 TOKEN_REVOKED；有效->注入下游 X-User-* 头并放行。
 */
@ExtendWith(MockitoExtension.class)
class JwtAuthGlobalFilterTest {

    @Mock
    private JwtUtil jwtUtil;

    @Mock
    private TokenBlacklistService tokenBlacklistService;

    @InjectMocks
    private JwtAuthGlobalFilter filter;

    private MockServerWebExchange exchange(MockServerHttpRequest request) {
        return MockServerWebExchange.from(request);
    }

    // ---------- 白名单 ----------

    @Test
    void whitelistPath_passesThroughWithoutToken() {
        MockServerWebExchange exchange = exchange(MockServerHttpRequest.get("/api/auth/login").build());
        GatewayFilterChain chain = mock(GatewayFilterChain.class);
        when(chain.filter(any())).thenReturn(Mono.empty());

        filter.filter(exchange, chain).block();

        verify(chain).filter(any());
        verifyNoInteractions(jwtUtil, tokenBlacklistService);
    }

    @Test
    void publicWildcardPath_passesThrough() {
        MockServerWebExchange exchange = exchange(MockServerHttpRequest.get("/api/public/info").build());
        GatewayFilterChain chain = mock(GatewayFilterChain.class);
        when(chain.filter(any())).thenReturn(Mono.empty());

        filter.filter(exchange, chain).block();

        verify(chain).filter(any());
    }

    // ---------- 缺少 Token ----------

    @Test
    void missingToken_rejectsWith401MissingToken() {
        MockServerWebExchange exchange = exchange(MockServerHttpRequest.get("/api/order/1").build());
        GatewayFilterChain chain = mock(GatewayFilterChain.class);

        filter.filter(exchange, chain).block();

        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        assertTrue(exchange.getResponse().getBodyAsString().block().contains(GatewayConstants.ERR_MISSING_TOKEN));
        verifyNoInteractions(chain);
    }

    // ---------- 过期 ----------

    @Test
    void expiredToken_rejectsWith401TokenExpired() {
        when(jwtUtil.parseToken(any())).thenThrow(new ExpiredJwtException(null, null, "expired"));
        MockServerWebExchange exchange = exchange(MockServerHttpRequest.get("/api/order/1")
                .header(HttpHeaders.AUTHORIZATION, "Bearer expired.jwt.token").build());
        GatewayFilterChain chain = mock(GatewayFilterChain.class);

        filter.filter(exchange, chain).block();

        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        assertTrue(exchange.getResponse().getBodyAsString().block().contains(GatewayConstants.ERR_TOKEN_EXPIRED));
        verifyNoInteractions(chain);
    }

    // ---------- 非法 ----------

    @Test
    void invalidToken_rejectsWith401InvalidToken() {
        when(jwtUtil.parseToken(any())).thenThrow(new MalformedJwtException("bad"));
        MockServerWebExchange exchange = exchange(MockServerHttpRequest.get("/api/order/1")
                .header(HttpHeaders.AUTHORIZATION, "Bearer bad.token").build());
        GatewayFilterChain chain = mock(GatewayFilterChain.class);

        filter.filter(exchange, chain).block();

        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        assertTrue(exchange.getResponse().getBodyAsString().block().contains(GatewayConstants.ERR_INVALID_TOKEN));
        verifyNoInteractions(chain);
    }

    // ---------- 吊销 ----------

    @Test
    void revokedToken_rejectsWith401TokenRevoked() {
        Claims claims = mock(Claims.class);
        when(claims.getId()).thenReturn("jti-revoked");
        when(jwtUtil.parseToken(any())).thenReturn(claims);
        when(tokenBlacklistService.isRevoked(eq("jti-revoked"))).thenReturn(Mono.just(true));

        MockServerWebExchange exchange = exchange(MockServerHttpRequest.get("/api/order/1")
                .header(HttpHeaders.AUTHORIZATION, "Bearer revoked.jwt").build());
        GatewayFilterChain chain = mock(GatewayFilterChain.class);

        filter.filter(exchange, chain).block();

        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        assertTrue(exchange.getResponse().getBodyAsString().block().contains(GatewayConstants.ERR_TOKEN_REVOKED));
        verifyNoInteractions(chain);
    }

    // ---------- 有效 -> 注入用户信息 ----------

    @Test
    void validToken_injectsUserInfoHeadersAndPassesThrough() {
        Claims claims = mock(Claims.class);
        when(claims.getId()).thenReturn("jti-ok");
        when(claims.getSubject()).thenReturn("1001");
        when(claims.get("username", String.class)).thenReturn("alice");
        when(claims.get("roles")).thenReturn(List.of("ADMIN", "USER"));
        when(claims.get("permissions")).thenReturn(List.of("user:read", "order:write"));
        when(jwtUtil.parseToken(any())).thenReturn(claims);
        when(tokenBlacklistService.isRevoked(eq("jti-ok"))).thenReturn(Mono.just(false));

        MockServerWebExchange exchange = exchange(MockServerHttpRequest.get("/api/order/1")
                .header(HttpHeaders.AUTHORIZATION, "Bearer valid.jwt").build());
        GatewayFilterChain chain = mock(GatewayFilterChain.class);
        when(chain.filter(any())).thenReturn(Mono.empty());

        filter.filter(exchange, chain).block();

        ArgumentCaptor<org.springframework.web.server.ServerWebExchange> captor =
                ArgumentCaptor.forClass(org.springframework.web.server.ServerWebExchange.class);
        verify(chain).filter(captor.capture());

        HttpHeaders downstreamHeaders = captor.getValue().getRequest().getHeaders();
        assertEquals("1001", downstreamHeaders.getFirst(GatewayConstants.HEADER_USER_ID));
        assertEquals("alice", downstreamHeaders.getFirst(GatewayConstants.HEADER_USER_NAME));
        assertEquals("ADMIN,USER", downstreamHeaders.getFirst(GatewayConstants.HEADER_USER_ROLES));
        assertEquals("user:read,order:write", downstreamHeaders.getFirst(GatewayConstants.HEADER_USER_PERMISSIONS));
    }

    @Test
    void forgedUserHeaders_areStrippedBeforeInjection() {
        // 客户端伪造身份 header，企图绕过鉴权；网关应剥离后只注入认证值
        Claims claims = mock(Claims.class);
        when(claims.getId()).thenReturn("jti-ok");
        when(claims.getSubject()).thenReturn("1001");
        when(claims.get("username", String.class)).thenReturn("alice");
        when(claims.get("roles")).thenReturn(List.of("USER"));
        when(claims.get("permissions")).thenReturn(List.of("user:read"));
        when(jwtUtil.parseToken(any())).thenReturn(claims);
        when(tokenBlacklistService.isRevoked(eq("jti-ok"))).thenReturn(Mono.just(false));

        MockServerWebExchange exchange = exchange(MockServerHttpRequest.get("/api/order/1")
                .header(HttpHeaders.AUTHORIZATION, "Bearer valid.jwt")
                .header(GatewayConstants.HEADER_USER_ID, "9999")            // 伪造
                .header(GatewayConstants.HEADER_USER_NAME, "attacker")     // 伪造
                .header(GatewayConstants.HEADER_USER_ROLES, "ROOT")        // 伪造
                .header(GatewayConstants.HEADER_USER_PERMISSIONS, "*")     // 伪造
                .build());
        GatewayFilterChain chain = mock(GatewayFilterChain.class);
        when(chain.filter(any())).thenReturn(Mono.empty());

        filter.filter(exchange, chain).block();

        ArgumentCaptor<org.springframework.web.server.ServerWebExchange> captor =
                ArgumentCaptor.forClass(org.springframework.web.server.ServerWebExchange.class);
        verify(chain).filter(captor.capture());

        HttpHeaders downstreamHeaders = captor.getValue().getRequest().getHeaders();
        // 下游只应保留网关注入的单一值，伪造值被剥离
        assertEquals(1, downstreamHeaders.get(GatewayConstants.HEADER_USER_ID).size());
        assertEquals("1001", downstreamHeaders.getFirst(GatewayConstants.HEADER_USER_ID));
        assertEquals("alice", downstreamHeaders.getFirst(GatewayConstants.HEADER_USER_NAME));
        assertEquals("USER", downstreamHeaders.getFirst(GatewayConstants.HEADER_USER_ROLES));
        assertEquals("user:read", downstreamHeaders.getFirst(GatewayConstants.HEADER_USER_PERMISSIONS));
    }
}
