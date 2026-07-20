package org.example.gateway.filter;

import org.example.gateway.constant.GatewayConstants;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * IP 黑名单过滤器单元测试。见设计文档 §7.1。
 *
 * <p>覆盖：refreshBlackList 从 Redis 拉取并填充本地缓存；命中黑名单->403 IP_FORBIDDEN 且不转发；
 * 未命中->放行。
 */
@ExtendWith(MockitoExtension.class)
class IpBlackListFilterTest {

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private SetOperations<String, String> setOps;

    @InjectMocks
    private IpBlackListFilter filter;

    private MockServerWebExchange exchangeWithIp(String ip) {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                org.springframework.mock.http.server.reactive.MockServerHttpRequest.get("/api/order/1").build());
        exchange.getAttributes().put(GatewayConstants.ATTR_CLIENT_IP, ip);
        return exchange;
    }

    @Test
    void refresh_loadsBlacklistFromRedisIntoCache() {
        when(redisTemplate.opsForSet()).thenReturn(setOps);
        when(setOps.members(GatewayConstants.KEY_IP_BLACKLIST))
                .thenReturn(Set.of("1.2.3.4", "9.9.9.9"));

        filter.refreshBlackList();

        MockServerWebExchange hit = exchangeWithIp("1.2.3.4");
        GatewayFilterChain chain = mock(GatewayFilterChain.class);

        filter.filter(hit, chain).block();

        assertEquals(HttpStatus.FORBIDDEN, hit.getResponse().getStatusCode());
        assertTrue(hit.getResponse().getBodyAsString().block().contains(GatewayConstants.ERR_IP_FORBIDDEN));
        verifyNoInteractions(chain);
    }

    @Test
    void ipNotInBlacklist_passesThrough() {
        when(redisTemplate.opsForSet()).thenReturn(setOps);
        when(setOps.members(GatewayConstants.KEY_IP_BLACKLIST)).thenReturn(Set.of("1.2.3.4"));

        filter.refreshBlackList();

        MockServerWebExchange exchange = exchangeWithIp("5.6.7.8");
        GatewayFilterChain chain = mock(GatewayFilterChain.class);
        when(chain.filter(any())).thenReturn(Mono.empty());

        filter.filter(exchange, chain).block();

        verify(chain).filter(any());
    }

    @Test
    void refreshFailure_keepsOldCacheAndDoesNotThrow() {
        when(redisTemplate.opsForSet()).thenReturn(setOps);
        when(setOps.members(GatewayConstants.KEY_IP_BLACKLIST)).thenReturn(Set.of("1.2.3.4"));
        filter.refreshBlackList();

        // 第二次刷新抛异常，应在 clear 之前被捕获，保留旧缓存而非清空
        when(setOps.members(GatewayConstants.KEY_IP_BLACKLIST))
                .thenThrow(new RuntimeException("redis down"));
        assertDoesNotThrow(() -> filter.refreshBlackList());

        MockServerWebExchange exchange = exchangeWithIp("1.2.3.4");
        GatewayFilterChain chain = mock(GatewayFilterChain.class);

        filter.filter(exchange, chain).block();

        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
    }
}
