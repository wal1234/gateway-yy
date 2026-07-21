package org.example.gateway.sdk.webflux;

import org.example.gateway.sdk.UserContext;
import org.example.gateway.sdk.UserContextConstants;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * {@link UserContextWebFilter} 单元测试。
 *
 * <p>验证：exchange 属性注入 + Reactor Context 传播（经 {@link UserContextWebFluxAccess#current()} 取回）。
 */
class UserContextWebFilterTest {

    private final UserContextWebFilter filter = new UserContextWebFilter();

    private MockServerWebExchange exchangeWithUserHeaders() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/order/1")
                .header(UserContextConstants.HEADER_USER_ID, "1001")
                .header(UserContextConstants.HEADER_USER_NAME, "alice")
                .header(UserContextConstants.HEADER_USER_ROLES, "ADMIN,USER")
                .header(UserContextConstants.HEADER_USER_PERMISSIONS, "user:read,order:write")
                .build();
        return MockServerWebExchange.from(request);
    }

    @Test
    void filter_populatesExchangeAttributeAndReactorContext() {
        MockServerWebExchange exchange = exchangeWithUserHeaders();

        AtomicReference<UserContext> seenFromContext = new AtomicReference<>();
        WebFilterChain chain = mock(WebFilterChain.class);
        // 下游用 current() 从 Reactor Context 取回，验证 contextWrite 传播
        when(chain.filter(any())).thenAnswer(inv ->
                UserContextWebFluxAccess.current()
                        .doOnNext(seenFromContext::set)
                        .then(Mono.empty()));

        filter.filter(exchange, chain).block();

        // exchange 属性
        UserContext attrCtx = UserContextWebFluxAccess.from(exchange);
        assertEquals(1001L, attrCtx.userId());
        assertEquals("alice", attrCtx.username());
        assertEquals(List.of("ADMIN", "USER"), attrCtx.roles());
        assertEquals(List.of("user:read", "order:write"), attrCtx.permissions());

        // Reactor Context（下游链内）
        UserContext ctxFromChain = seenFromContext.get();
        assertNotNull(ctxFromChain, "下游链应能经 Reactor Context 取到用户上下文");
        assertEquals(1001L, ctxFromChain.userId());
    }

    @Test
    void filter_missingHeaders_yieldsEmptyContextInAttribute() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/order/1").build());

        WebFilterChain chain = mock(WebFilterChain.class);
        when(chain.filter(any())).thenReturn(Mono.empty());

        filter.filter(exchange, chain).block();

        UserContext ctx = UserContextWebFluxAccess.from(exchange);
        assertNull(ctx.userId());
        assertEquals("", ctx.username());
        assertTrue(ctx.roles().isEmpty());
        assertTrue(ctx.permissions().isEmpty());
    }

    @Test
    void filter_passesOriginalHeadersThroughUnchanged() {
        // 确认过滤器不改写请求 header，只读
        MockServerWebExchange exchange = exchangeWithUserHeaders();
        WebFilterChain chain = mock(WebFilterChain.class);
        when(chain.filter(any())).thenReturn(Mono.empty());

        filter.filter(exchange, chain).block();

        HttpHeaders downstream = exchange.getRequest().getHeaders();
        assertEquals("1001", downstream.getFirst(UserContextConstants.HEADER_USER_ID));
        assertEquals("alice", downstream.getFirst(UserContextConstants.HEADER_USER_NAME));
    }
}
