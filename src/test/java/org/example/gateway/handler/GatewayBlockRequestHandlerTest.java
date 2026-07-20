package org.example.gateway.handler;

import com.alibaba.csp.sentinel.adapter.gateway.sc.callback.BlockRequestHandler;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeException;
import com.alibaba.csp.sentinel.slots.block.flow.FlowException;
import org.example.gateway.constant.GatewayConstants;
import org.example.gateway.test.TestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.reactive.function.server.ServerResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Sentinel 限流/熔断降级处理器单元测试。见设计文档 §6.3。
 *
 * <p>覆盖：DegradeException->503 SERVICE_DEGRADED；FlowException->429 RATE_LIMITED；
 * 响应体含对应 error 码。
 */
class GatewayBlockRequestHandlerTest {

    private final BlockRequestHandler handler = new GatewayBlockRequestHandler();

    @Test
    void degradeException_returns503WithServiceDegradedCode() {
        MockServerWebExchange exchange = TestSupport.get("/api/order/1");
        ServerResponse response = handler.handleRequest(exchange, new DegradeException("circuit open")).block();

        assertEquals(503, response.statusCode().value());
        assertTrue(TestSupport.body(response).contains(GatewayConstants.ERR_SERVICE_DEGRADED));
    }

    @Test
    void flowException_returns429WithRateLimitedCode() {
        MockServerWebExchange exchange = TestSupport.get("/api/order/1");
        ServerResponse response = handler.handleRequest(exchange, new FlowException("rate limited")).block();

        assertEquals(429, response.statusCode().value());
        assertTrue(TestSupport.body(response).contains(GatewayConstants.ERR_RATE_LIMITED));
    }
}
