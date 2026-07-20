package org.example.gateway.filter;

import org.example.gateway.constant.GatewayConstants;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 请求日志过滤器单元测试。见设计文档 §2.2 / §9.1。
 *
 * <p>覆盖：生成 traceId 并写入 exchange 属性 + 下游 X-Trace-Id 头；
 * 记录 startTime 与 clientIp 属性；请求被转发到下游。
 */
class RequestLogFilterTest {

    @Test
    void assignsTraceId_startTime_clientIp_andInjectsHeader() {
        RequestLogFilter filter = new RequestLogFilter();
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/order/1")
                .header("X-Forwarded-For", "10.0.0.9")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);
        GatewayFilterChain chain = mock(GatewayFilterChain.class);
        when(chain.filter(any())).thenReturn(Mono.empty());

        filter.filter(exchange, chain).block();

        // exchange 属性
        assertNotNull(exchange.getAttribute(GatewayConstants.ATTR_TRACE_ID));
        assertNotNull(exchange.getAttribute(GatewayConstants.ATTR_START_TIME));
        assertEquals("10.0.0.9", exchange.getAttribute(GatewayConstants.ATTR_CLIENT_IP));

        // 下游请求被注入 X-Trace-Id
        ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(chain).filter(captor.capture());
        String downstream = captor.getValue().getRequest().getHeaders()
                .getFirst(GatewayConstants.HEADER_TRACE_ID);
        assertEquals(exchange.getAttribute(GatewayConstants.ATTR_TRACE_ID), downstream);
    }
}
