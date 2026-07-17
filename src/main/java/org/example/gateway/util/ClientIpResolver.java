package org.example.gateway.util;

import org.example.gateway.constant.GatewayConstants;
import org.springframework.http.server.reactive.ServerHttpRequest;

import java.net.InetSocketAddress;

/**
 * 客户端真实 IP 解析工具。见设计文档 第7.1节 {@code getClientIp}。
 *
 * <p>优先级：X-Forwarded-For 首段 -> X-Real-IP -> remoteAddress。
 */
public final class ClientIpResolver {

    private static final String UNKNOWN = "unknown";

    private ClientIpResolver() {
    }

    public static String resolve(ServerHttpRequest request) {
        String ip = firstNonBlank(request.getHeaders().getFirst(GatewayConstants.HEADER_X_FORWARDED_FOR));
        if (ip != null) {
            // 取第一个 IP（客户端真实 IP）
            return ip.split(",")[0].trim();
        }
        ip = firstNonBlank(request.getHeaders().getFirst(GatewayConstants.HEADER_X_REAL_IP));
        if (ip != null) {
            return ip.trim();
        }
        InetSocketAddress remote = request.getRemoteAddress();
        if (remote != null && remote.getAddress() != null) {
            return remote.getAddress().getHostAddress();
        }
        return UNKNOWN;
    }

    private static String firstNonBlank(String s) {
        return (s != null && !s.isBlank()) ? s : null;
    }
}
