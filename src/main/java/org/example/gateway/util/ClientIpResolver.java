package org.example.gateway.util;

import org.example.gateway.constant.GatewayConstants;
import org.springframework.http.server.reactive.ServerHttpRequest;

import java.net.InetSocketAddress;

/**
 * 客户端真实 IP 解析工具。见设计文档 第7.1节 {@code getClientIp}。
 *
 * <p>优先级：X-Forwarded-For 首段 -> X-Real-IP -> remoteAddress。
 *
 * <p>假设：网关部署在受信反向代理（Nginx/LB）之后，且代理已覆写 X-Forwarded-For。
 * 否则客户端可伪造该头绕过 IP 维度限流与黑名单。生产环境应在边缘代理层清洗该头，
 * 或在此处增加受信代理 IP 校验。
 *
 * <p>该工具为高频热路径（每请求多调），故不打日志，避免噪声。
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
