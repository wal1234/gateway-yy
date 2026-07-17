package org.example.gateway.config;

import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRule;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRuleManager;
import com.alibaba.csp.sentinel.slots.block.degrade.circuitbreaker.CircuitBreakerStrategy;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * Sentinel 熔断降级规则配置。见设计文档 第6.2节。
 *
 * <p>以 {@code order-service} 资源为例，加载两类规则：
 * <ul>
 *   <li>慢调用比例熔断（RT 阈值 500ms，慢调用比例 &gt; 60%）</li>
 *   <li>异常比例熔断（异常比例 &gt; 50%）</li>
 * </ul>
 */
@Slf4j
@Configuration
public class SentinelCircuitBreakerConfig {

    @PostConstruct
    public void init() {
        // 慢调用比例熔断规则
        DegradeRule slowCallRule = new DegradeRule("order-service")
                .setGrade(CircuitBreakerStrategy.SLOW_CALL_RATIO.getType())
                .setCount(500)                    // 慢调用阈值 500ms
                .setSlowRatioThreshold(0.6)       // 慢调用比例 > 60%
                .setMinRequestAmount(10)          // 最小请求数 10
                .setStatIntervalMs(10000)         // 统计窗口 10s
                .setTimeWindow(10);               // 熔断持续时间 10s

        // 异常比例熔断规则
        DegradeRule exceptionRule = new DegradeRule("order-service")
                .setGrade(CircuitBreakerStrategy.ERROR_RATIO.getType())
                .setCount(0.5)                    // 异常比例 > 50%
                .setMinRequestAmount(10)
                .setStatIntervalMs(10000)
                .setTimeWindow(15);               // 熔断 15s

        DegradeRuleManager.loadDegradeRules(List.of(slowCallRule, exceptionRule));
        log.info("Sentinel 熔断降级规则已加载，资源: order-service");
    }
}
