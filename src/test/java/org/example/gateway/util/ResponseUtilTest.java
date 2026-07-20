package org.example.gateway.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.gateway.constant.GatewayConstants;
import org.example.gateway.test.TestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.server.MockServerWebExchange;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 统一响应工具单元测试。见设计文档 附录「统一响应格式」。
 *
 * <p>覆盖：writeError 产出含 code/message/error/traceId/timestamp 的标准 JSON；
 * traceId 为 null 时自动从 exchange 属性回退。
 */
class ResponseUtilTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private JsonNode json(MockServerWebExchange exchange) throws Exception {
        return mapper.readTree(exchange.getResponse().getBodyAsString().block());
    }

    @Test
    void writeError_producesJsonWithAllFields() throws Exception {
        MockServerWebExchange exchange = TestSupport.get("/");

        ResponseUtil.writeError(exchange, HttpStatus.UNAUTHORIZED, 401,
                "令牌已过期", GatewayConstants.ERR_TOKEN_EXPIRED, "trace-abc").block();

        JsonNode node = json(exchange);
        assertEquals(401, node.get("code").asInt());
        assertEquals("令牌已过期", node.get("message").asText());
        assertEquals(GatewayConstants.ERR_TOKEN_EXPIRED, node.get("error").asText());
        assertEquals("trace-abc", node.get("traceId").asText());
        assertNotNull(node.get("timestamp"));
        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
    }

    @Test
    void writeError_traceIdFallsBackToExchangeAttribute() throws Exception {
        MockServerWebExchange exchange = TestSupport.get("/");
        exchange.getAttributes().put(GatewayConstants.ATTR_TRACE_ID, "attr-trace");

        ResponseUtil.writeError(exchange, HttpStatus.FORBIDDEN, 403,
                "IP 地址被禁止访问", GatewayConstants.ERR_IP_FORBIDDEN, null).block();

        JsonNode node = json(exchange);
        assertEquals(403, node.get("code").asInt());
        assertEquals("attr-trace", node.get("traceId").asText());
    }
}
