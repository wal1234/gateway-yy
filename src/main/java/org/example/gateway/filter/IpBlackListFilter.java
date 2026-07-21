package org.example.gateway.filter;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.example.gateway.constant.GatewayConstants;
import org.example.gateway.util.ResponseUtil;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * IP 黑名单过滤器 (Order=-200)。
 * <p>见设计文档 第7.1节。
 *
 * <p>采用「Redis 为准 + 本地缓存」策略：定时（默认 30s）从 Redis 拉取黑名单，
 * 请求阶段仅查询本地内存，避免每次请求都访问 Redis。命黑名单 -> 403。
 *
 * <p>容错取舍（fail-open）：Redis 不可用时 {@link #refreshBlackList()} 捕获异常并沿用旧缓存，
 * 即黑名单命中精度下降但不阻断正常流量；若从未成功加载过，则缓存为空、全部放行。
 */
@Slf4j
@Component
public class IpBlackListFilter implements GlobalFilter, Ordered {

    @Resource
    private StringRedisTemplate redisTemplate;

    /** 本地缓存：ConcurrentHashMap keySet(true) 得到并发安全 Set */
    private final Set<String> blackListCache = ConcurrentHashMap.newKeySet();

    /**
     * 定时刷新本地黑名单缓存。阻塞 IO 在调度线程执行，不占用 EventLoop。
     * 失败时沿用旧缓存（fail-open），仅记录告警。
     */
    @Scheduled(fixedRateString = "${gateway.ip-blacklist.refresh-interval:30000}")
    public void refreshBlackList() {
        try {
            Set<String> ips = redisTemplate.opsForSet().members(GatewayConstants.KEY_IP_BLACKLIST);
            blackListCache.clear();
            if (!CollectionUtils.isEmpty(ips)) {
                blackListCache.addAll(ips);
            }
            log.debug("IP 黑名单已刷新 | 当前数量: {}", blackListCache.size());
        } catch (Exception e) {
            // 末位 Throwable 触发堆栈输出，便于定位 Redis 连接/权限等问题
            log.warn("IP 黑名单刷新失败，沿用旧缓存", e);
        }
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String clientIp = (String) exchange.getAttributes()
                .getOrDefault(GatewayConstants.ATTR_CLIENT_IP, "unknown");

        if (blackListCache.contains(clientIp)) {
            log.warn("[{}] IP 命中黑名单: {}",
                    exchange.getAttribute(GatewayConstants.ATTR_TRACE_ID), clientIp);
            return ResponseUtil.writeError(exchange, HttpStatus.FORBIDDEN,
                    403, "IP 地址被禁止访问", GatewayConstants.ERR_IP_FORBIDDEN, null);
        }
        return chain.filter(exchange);
    }

    @Override
    public int getOrder() {
        return -200;
    }
}
