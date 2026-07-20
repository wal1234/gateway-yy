package org.example.gateway.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.ReactiveValueOperations;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.Duration;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * TokenBlacklistService 单元测试。见设计文档 §5.5。
 *
 * <p>覆盖：jti 在黑名单->true；不在->false；jti 为空->直接 false 且不查 Redis；
 * revoke 以剩余 TTL 写入 Redis。
 */
@ExtendWith(MockitoExtension.class)
class TokenBlacklistServiceTest {

    private static final String KEY_PREFIX = "blacklist:token:";

    @Mock
    private ReactiveStringRedisTemplate redisTemplate;

    @Mock
    private ReactiveValueOperations<String, String> valueOps;

    @InjectMocks
    private TokenBlacklistService service;

    @Test
    void isRevoked_trueWhenKeyExists() {
        when(redisTemplate.hasKey(KEY_PREFIX + "jti-1")).thenReturn(Mono.just(true));

        StepVerifier.create(service.isRevoked("jti-1"))
                .expectNext(true)
                .verifyComplete();
    }

    @Test
    void isRevoked_falseWhenKeyAbsent() {
        when(redisTemplate.hasKey(KEY_PREFIX + "jti-2")).thenReturn(Mono.just(false));

        StepVerifier.create(service.isRevoked("jti-2"))
                .expectNext(false)
                .verifyComplete();
    }

    @Test
    void isRevoked_blankJtiReturnsFalseWithoutRedisCall() {
        StepVerifier.create(service.isRevoked(""))
                .expectNext(false)
                .verifyComplete();
        StepVerifier.create(service.isRevoked(null))
                .expectNext(false)
                .verifyComplete();

        verify(redisTemplate, never()).hasKey(any());
    }

    @Test
    void revoke_writesWithRemainingTtl() {
        when(valueOps.set(eq(KEY_PREFIX + "jti-3"), eq("revoked"), any(Duration.class)))
                .thenReturn(Mono.just(true));
        when(redisTemplate.opsForValue()).thenReturn(valueOps);

        StepVerifier.create(service.revoke("jti-3", 60000L))
                .expectNext(true)
                .verifyComplete();

        verify(redisTemplate).opsForValue();
        verify(valueOps).set(eq(KEY_PREFIX + "jti-3"), eq("revoked"), any(Duration.class));
    }
}
