package org.example.gateway.service;

import jakarta.annotation.Resource;
import org.example.gateway.constant.GatewayConstants;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.util.concurrent.TimeUnit;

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
 */
@Service
public class TokenBlacklistService {

    @Resource
    private ReactiveStringRedisTemplate redisTemplate;

    /** Token 是否已被吊销 */
    public Mono<Boolean> isRevoked(String jti) {
        if (jti == null || jti.isBlank()) {
            return Mono.just(false);
        }
        return redisTemplate.hasKey(GatewayConstants.KEY_TOKEN_BLACKLIST + jti);
    }

    /**
     * 吊销 Token。TTL = Token 剩余有效期（毫秒）。
     */
    public Mono<Boolean> revoke(String jti, long expirationMillis) {
        String key = GatewayConstants.KEY_TOKEN_BLACKLIST + jti;
        return redisTemplate.opsForValue()
                .set(key, "revoked", expirationMillis, TimeUnit.MILLISECONDS);
    }
}
