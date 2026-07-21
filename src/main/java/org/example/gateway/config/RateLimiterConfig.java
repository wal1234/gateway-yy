package org.example.gateway.config;

import org.example.gateway.constant.GatewayConstants;
import org.example.gateway.util.ClientIpResolver;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Mono;

import lombok.extern.slf4j.Slf4j;

/**
 * 限流 Key 解析器。见设计文档 第4.3、4.5节（五维度限流）。
 *
 * <p>路由配置通过 {@code key-resolver: "#{@userKeyResolver}"} 等引用。
 */
@Slf4j
@Configuration
public class RateLimiterConfig {

    /** 全局维度：保护网关总容量（所有请求共用一个桶） */
    @Bean
    public KeyResolver globalKeyResolver() {
        return exchange -> Mono.just("GLOBAL");
    }

    /** 路由维度：每个服务独立限流 */
    @Bean
    public KeyResolver routeKeyResolver() {
        return exchange -> Mono.just(exchange.getRequest().getPath().toString());
    }

    /**
     * 用户维度：按 X-User-Id，缺失时回退到客户端 IP（防匿名刷接口）。
     * 设为 {@code @Primary}，作为默认 key-resolver。
     */
    @Bean
    @Primary
    public KeyResolver userKeyResolver() {
        log.info("限流 KeyResolver 已注册 | 默认=userKeyResolver(@Primary)");
        return exchange -> {
            ServerHttpRequest request = exchange.getRequest();
            String userId = request.getHeaders().getFirst(GatewayConstants.HEADER_USER_ID);
            if (!StringUtils.hasText(userId)) {
                userId = ClientIpResolver.resolve(request);
            }
            return Mono.just(userId);
        };
    }

    /** IP 维度：防爬虫 / CC 攻击 */
    @Bean
    public KeyResolver ipKeyResolver() {
        return exchange -> Mono.just(ClientIpResolver.resolve(exchange.getRequest()));
    }

    /** 接口维度：精确到具体 API 路径 */
    @Bean
    public KeyResolver apiKeyResolver() {
        return exchange -> Mono.just(exchange.getRequest().getURI().getPath());
    }
}
