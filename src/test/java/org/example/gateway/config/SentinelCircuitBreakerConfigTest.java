package org.example.gateway.config;

import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRule;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRuleManager;
import com.alibaba.csp.sentinel.slots.block.degrade.circuitbreaker.CircuitBreakerStrategy;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Sentinel 熔断规则配置单元测试。见设计文档 §6.2。
 *
 * <p>覆盖：init() 加载 order-service 资源的两类规则（慢调用比例 + 异常比例），
 * 且阈值/比例/统计窗口等参数与设计一致。
 */
class SentinelCircuitBreakerConfigTest {

    private static final String RESOURCE = "order-service";

    @Test
    void init_loadsTwoRulesWithCorrectParams() {
        new SentinelCircuitBreakerConfig().init();

        Set<DegradeRule> rules = DegradeRuleManager.getRulesOfResource(RESOURCE);
        assertEquals(2, rules.size());

        DegradeRule slow = rules.stream()
                .filter(r -> r.getGrade() == CircuitBreakerStrategy.SLOW_REQUEST_RATIO.getType())
                .findFirst().orElseThrow();
        assertEquals(500, slow.getCount(), 0.001);
        assertEquals(0.6, slow.getSlowRatioThreshold(), 0.001);
        assertEquals(10, slow.getMinRequestAmount());
        assertEquals(10000, slow.getStatIntervalMs());
        assertEquals(10, slow.getTimeWindow());

        DegradeRule exc = rules.stream()
                .filter(r -> r.getGrade() == CircuitBreakerStrategy.ERROR_RATIO.getType())
                .findFirst().orElseThrow();
        assertEquals(0.5, exc.getCount(), 0.001);
        assertEquals(10, exc.getMinRequestAmount());
        assertEquals(15, exc.getTimeWindow());

        assertTrue(rules.stream().allMatch(r -> RESOURCE.equals(r.getResource())));
    }
}
