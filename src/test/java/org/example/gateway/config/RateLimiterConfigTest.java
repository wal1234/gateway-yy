package org.example.gateway.config;

import org.example.gateway.constant.GatewayConstants;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 限流 Key 解析器单元测试。见设计文档 §4.3 / §4.5（五维度限流）。
 *
 * <p>覆盖：global / route / ip / api 维度返回正确 key；user 维度优先取 X-User-Id，
 * 缺失时回退到客户端真实 IP（防匿名刷接口）。
 */
class RateLimiterConfigTest {

    private final RateLimiterConfig config = new RateLimiterConfig();

    private MockServerWebExchange exchange(MockServerHttpRequest request) {
        return MockServerWebExchange.from(request);
    }

    @Test
    void globalKeyResolver_returnsConstant() {
        KeyResolver resolver = config.globalKeyResolver();
        assertEquals("GLOBAL",
                resolver.resolve(exchange(MockServerHttpRequest.get("/api/order/1").build())).block());
    }

    @Test
    void routeKeyResolver_returnsPath() {
        KeyResolver resolver = config.routeKeyResolver();
        assertEquals("/api/order/1",
                resolver.resolve(exchange(MockServerHttpRequest.get("/api/order/1").build())).block());
    }

    @Test
    void apiKeyResolver_returnsFullPathWithoutQuery() {
        KeyResolver resolver = config.apiKeyResolver();
        // getURI().getPath() 按 java.net.URI 语义剥离 query
        assertEquals("/api/order/1",
                resolver.resolve(exchange(MockServerHttpRequest.get("/api/order/1?x=1").build())).block());
    }

    @Test
    void userKeyResolver_prefersUserIdHeader() {
        KeyResolver resolver = config.userKeyResolver();
        MockServerWebExchange exchange = exchange(MockServerHttpRequest.get("/api/order/1")
                .header(GatewayConstants.HEADER_USER_ID, "user-1001")
                .build());
        assertEquals("user-1001", resolver.resolve(exchange).block());
    }

    @Test
    void userKeyResolver_fallsBackToIpWhenUserIdAbsent() {
        KeyResolver resolver = config.userKeyResolver();
        MockServerWebExchange exchange = exchange(MockServerHttpRequest.get("/api/order/1")
                .header("X-Forwarded-For", "203.0.113.5")
                .build());
        // 无 X-User-Id 时回退到客户端真实 IP（取 XFF 首段）
        assertEquals("203.0.113.5", resolver.resolve(exchange).block());
    }

    @Test
    void ipKeyResolver_returnsClientIp() {
        KeyResolver resolver = config.ipKeyResolver();
        MockServerWebExchange exchange = exchange(MockServerHttpRequest.get("/api/order/1")
                .header("X-Forwarded-For", "198.51.100.7")
                .build());
        assertEquals("198.51.100.7", resolver.resolve(exchange).block());
    }
}
