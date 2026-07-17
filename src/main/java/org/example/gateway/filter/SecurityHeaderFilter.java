package org.example.gateway.filter;

import lombok.extern.slf4j.Slf4j;
import org.example.gateway.constant.GatewayConstants;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * 安全响应头注入过滤器 (Post 阶段，最低优先级)。
 * <p>见设计文档 第7.3节。
 */
@Slf4j
@Component
public class SecurityHeaderFilter implements GlobalFilter, Ordered {

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        return chain.filter(exchange).then(Mono.fromRunnable(() -> {
            ServerHttpResponse response = exchange.getResponse();
            HttpHeaders headers = response.getHeaders();

            // 防止 MIME 类型嗅探
            headers.add("X-Content-Type-Options", "nosniff");
            // 防止点击劫持
            headers.add("X-Frame-Options", "DENY");
            // XSS 保护
            headers.add("X-XSS-Protection", "1; mode=block");
            // HSTS 强制 HTTPS
            headers.add("Strict-Transport-Security",
                    "max-age=31536000; includeSubDomains; preload");
            // Referrer 策略
            headers.add("Referrer-Policy", "strict-origin-when-cross-origin");
            // 内容安全策略
            headers.add("Content-Security-Policy", "default-src 'self'");
            // 隐藏服务版本
            headers.remove("Server");
            headers.remove("X-Powered-By");
        })).onErrorResume(Throwable.class, err -> {
            // 响应阶段异常兜底，避免吞掉原始错误信息
            log.error("[{}] 安全响应头阶段异常: {}",
                    exchange.getAttribute(GatewayConstants.ATTR_TRACE_ID), err.getMessage());
            return Mono.error(err);
        });
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
