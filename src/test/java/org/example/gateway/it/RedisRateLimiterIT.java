package org.example.gateway.it;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.gateway.filter.ratelimit.RedisRateLimiter;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Redis 令牌桶限流集成测试。见设计文档 §4.2。
 *
 * <p>验证：Spring Cloud Gateway 内置 {@link RedisRateLimiter}（其 {@code RequestRateLimiter.lua}
 * 原子令牌桶脚本）在真实 Redis 上生效。{@code application-it.yml} 配置低容量桶
 * （replenishRate=1/s, burstCapacity=2），连续发起超过桶容量的请求，断言前两次允许、第三次被拒。
 *
 * <p>前置：Docker 守护进程运行中。首次会拉取 {@code redis:7.2-alpine} 镜像。
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
class RedisRateLimiterIT {

    @Container
    static final GenericContainer<?> REDIS = InfraContainers.REDIS;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        InfraContainers.register(registry);
    }

    @Autowired
    private RedisRateLimiter rateLimiter;

    @Test
    void burstCapacityAllowsFirstRequestsThenRejects() {
        String userId = UUID.randomUUID().toString();
        // 桶容量 2 -> 前两次允许（突发），第三次起拒绝（令牌尚未补充）
        boolean first = isAllowed(userId);
        boolean second = isAllowed(userId);
        boolean third = isAllowed(userId);

        assertTrue(first, "桶容量内第 1 次请求应允许");
        assertTrue(second, "桶容量内第 2 次请求应允许");
        assertFalse(third, "超过桶容量第 3 次请求应被限流");
    }

    private boolean isAllowed(String userId) {
        var response = rateLimiter.isAllowed("order-service", userId).block();
        return response != null && response.isAllowed();
    }
}
