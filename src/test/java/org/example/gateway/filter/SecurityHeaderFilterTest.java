package org.example.gateway.filter;

import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 安全响应头过滤器单元测试。见设计文档 §7.3。
 *
 * <p>覆盖：Post 阶段注入 nosniff / HSTS / CSP / X-Frame-Options / Referrer-Policy，
 * 并移除 Server / X-Powered-By。
 */
class SecurityHeaderFilterTest {

    @Test
    void injectsSecurityHeaders_andRemovesServerHeader() {
        SecurityHeaderFilter filter = new SecurityHeaderFilter();
        MockServerWebExchange exchange = MockServerWebExchange.from(
                org.springframework.mock.http.server.reactive.MockServerHttpRequest.get("/api/order/1").build());
        // 模拟上游已写入 Server 头，应被移除
        exchange.getResponse().getHeaders().add("Server", "netty");
        exchange.getResponse().getHeaders().add("X-Powered-By", "something");
        GatewayFilterChain chain = mock(GatewayFilterChain.class);
        when(chain.filter(any())).thenReturn(Mono.empty());

        filter.filter(exchange, chain).block();

        var headers = exchange.getResponse().getHeaders();
        assertEquals("nosniff", headers.getFirst("X-Content-Type-Options"));
        assertEquals("DENY", headers.getFirst("X-Frame-Options"));
        assertEquals("1; mode=block", headers.getFirst("X-XSS-Protection"));
        assertNotNull(headers.getFirst("Strict-Transport-Security"));
        assertNotNull(headers.getFirst("Content-Security-Policy"));
        assertEquals("strict-origin-when-cross-origin", headers.getFirst("Referrer-Policy"));
        assertNull(headers.getFirst("Server"));
        assertNull(headers.getFirst("X-Powered-By"));
    }
}
