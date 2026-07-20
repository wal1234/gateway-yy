package org.example.gateway.handler;

import org.example.gateway.constant.GatewayConstants;
import org.example.gateway.test.TestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.support.NotFoundException;
import org.springframework.cloud.gateway.support.TimeoutException;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 全局异常处理器单元测试。见设计文档 附录「统一响应格式」/ 错误码总表。
 *
 * <p>覆盖：NotFoundException->404；SCG TimeoutException->504；
 * ResponseStatusException 5xx->502、504->504、4xx 透传；其余 Throwable->502 兜底；
 * 响应已提交时不二次写入。
 */
class GatewayErrorWebExceptionHandlerTest {

    private final GatewayErrorWebExceptionHandler handler = new GatewayErrorWebExceptionHandler();

    private String body(MockServerWebExchange exchange) {
        return exchange.getResponse().getBodyAsString().block();
    }

    @Test
    void notFoundException_mapsTo404() {
        MockServerWebExchange exchange = TestSupport.get("/no-such-route");
        handler.handle(exchange, new NotFoundException("no route")).block();

        assertEquals(HttpStatus.NOT_FOUND, exchange.getResponse().getStatusCode());
        assertTrue(body(exchange).contains(GatewayConstants.ERR_NOT_FOUND));
    }

    @Test
    void timeoutException_mapsTo504() {
        MockServerWebExchange exchange = TestSupport.get("/api/order/1");
        handler.handle(exchange, new TimeoutException("downstream slow")).block();

        assertEquals(HttpStatus.GATEWAY_TIMEOUT, exchange.getResponse().getStatusCode());
        assertTrue(body(exchange).contains(GatewayConstants.ERR_GATEWAY_TIMEOUT));
    }

    @Test
    void responseStatusException5xx_mapsTo502() {
        MockServerWebExchange exchange = TestSupport.get("/api/order/1");
        handler.handle(exchange, new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR)).block();

        assertEquals(HttpStatus.BAD_GATEWAY, exchange.getResponse().getStatusCode());
        assertTrue(body(exchange).contains(GatewayConstants.ERR_BAD_GATEWAY));
    }

    @Test
    void responseStatusException504_mapsTo504() {
        MockServerWebExchange exchange = TestSupport.get("/api/order/1");
        handler.handle(exchange, new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT)).block();

        assertEquals(HttpStatus.GATEWAY_TIMEOUT, exchange.getResponse().getStatusCode());
        assertTrue(body(exchange).contains(GatewayConstants.ERR_GATEWAY_TIMEOUT));
    }

    @Test
    void responseStatusException4xx_passesThroughStatus() {
        MockServerWebExchange exchange = TestSupport.get("/api/order/1");
        handler.handle(exchange, new ResponseStatusException(HttpStatus.BAD_REQUEST, "bad input")).block();

        assertEquals(HttpStatus.BAD_REQUEST, exchange.getResponse().getStatusCode());
        assertTrue(body(exchange).contains(GatewayConstants.ERR_BAD_REQUEST));
        assertTrue(body(exchange).contains("bad input"));
    }

    @Test
    void unknownException_mapsTo502Fallback() {
        MockServerWebExchange exchange = TestSupport.get("/api/order/1");
        handler.handle(exchange, new RuntimeException("boom")).block();

        assertEquals(HttpStatus.BAD_GATEWAY, exchange.getResponse().getStatusCode());
        assertTrue(body(exchange).contains(GatewayConstants.ERR_BAD_GATEWAY));
    }

    @Test
    void committedResponse_propagatesOriginalErrorWithoutWriting() {
        MockServerWebExchange exchange = TestSupport.get("/api/order/1");
        exchange.getResponse().setStatusCode(HttpStatus.OK);
        // setComplete 完成提交阶段，使 isCommitted() 为 true
        exchange.getResponse().setComplete().block();
        assertTrue(exchange.getResponse().isCommitted());

        RuntimeException ex = new RuntimeException("boom");

        // 响应已提交 -> 保留原始错误，handle 不二次写入
        reactor.test.StepVerifier.create(handler.handle(exchange, ex))
                .verifyError(RuntimeException.class);
        // 响应状态未被改写
        assertEquals(HttpStatus.OK, exchange.getResponse().getStatusCode());
    }
}
