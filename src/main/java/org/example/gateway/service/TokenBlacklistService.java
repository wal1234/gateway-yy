package org.example.gateway.service;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.example.gateway.constant.GatewayConstants;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.Duration;

/**
 * Token 黑名单服务（Redis）。见设计文档 第5.5节。
 *
 * <p>使用 {@link ReactiveStringRedisTemplate} 在响应式上下文中非阻塞查询，
 * 避免在 Netty EventLoop 上执行阻塞 IO。
 *
 * <ul>
 *   <li>{@link #isRevoked(String)} - 网关过滤器调用，查询 jti 是否被吊销；</li>
 *   <li>{@link #revoke(String, long)} - Auth 服务登出时调用，写入黑名单。</li>
 * </ul>
 *
 * <p>容错取舍：Redis 故障时 {@link #isRevoked(String)} 的错误会向上传播（fail-closed），
 * 请求以 502 兜底而非放行潜在已吊销令牌。{@code doOnError} 仅做观测日志，不改变此行为。
 */
@Slf4j
@Service
public class TokenBlacklistService {

    @Resource
    private ReactiveStringRedisTemplate redisTemplate;

    /** Token 是否已被吊销。Redis 查询失败时错误向上传播（fail-closed）。 */
    public Mono<Boolean> isRevoked(String jti) {
        if (jti == null || jti.isBlank()) {
            return Mono.just(false);
        }
        String key = GatewayConstants.KEY_TOKEN_BLACKLIST + jti;
        return redisTemplate.hasKey(key)
                .doOnError(e -> log.warn("Token 黑名单查询失败 | jti={} | {}", jti, e.getMessage(), e));
    }

    /**
     * 吊销 Token。TTL = Token 剩余有效期（毫秒）。
     */
    public Mono<Boolean> revoke(String jti, long expirationMillis) {
        String key = GatewayConstants.KEY_TOKEN_BLACKLIST + jti;
        log.info("Token 已吊销 | jti={} | ttl={}ms", jti, expirationMillis);
        return redisTemplate.opsForValue()
                .set(key, "revoked", Duration.ofMillis(expirationMillis));
    }
}
