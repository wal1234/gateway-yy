package org.example.gateway.util;

import org.example.gateway.constant.GatewayConstants;
import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;

import java.net.InetSocketAddress;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 客户端真实 IP 解析单元测试。见设计文档 §7.1 {@code getClientIp}。
 *
 * <p>覆盖优先级：X-Forwarded-For 首段 > X-Real-IP > remoteAddress > "unknown"。
 */
class ClientIpResolverTest {

    @Test
    void xForwardedForFirstSegmentWins() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/")
                .header(GatewayConstants.HEADER_X_FORWARDED_FOR, "1.1.1.1, 2.2.2.2")
                .header(GatewayConstants.HEADER_X_REAL_IP, "3.3.3.3")
                .build();
        assertEquals("1.1.1.1", ClientIpResolver.resolve(request));
    }

    @Test
    void xRealIpUsedWhenNoXff() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/")
                .header(GatewayConstants.HEADER_X_REAL_IP, "2.2.2.2")
                .build();
        assertEquals("2.2.2.2", ClientIpResolver.resolve(request));
    }

    @Test
    void remoteAddressUsedWhenNoHeaders() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/")
                .remoteAddress(new InetSocketAddress("9.9.9.9", 1234))
                .build();
        assertEquals("9.9.9.9", ClientIpResolver.resolve(request));
    }

    @Test
    void unknownWhenNoIpInfo() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/").build();
        assertEquals("unknown", ClientIpResolver.resolve(request));
    }
}
