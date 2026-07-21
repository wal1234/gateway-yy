package org.example.gateway.filter;

import lombok.extern.slf4j.Slf4j;
import org.example.gateway.constant.GatewayConstants;
import org.example.gateway.util.ClientIpResolver;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * 请求日志过滤器 (Order=-300，最早执行)。
 * <p>见设计文档 第2.2节 / 第9.1节。
 *
 * <ul>
 *   <li>生成 traceId 并注入 exchange 属性与下游 Header (X-Trace-Id)；</li>
 *   <li>记录请求开始时间，在响应阶段计算耗时；</li>
 *   <li>记录方法、路径、IP、状态码、耗时、命中路由。</li>
 * </ul>
 */
@Slf4j
@Component
public class RequestLogFilter implements GlobalFilter, Ordered {

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String traceId = UUID.randomUUID().toString().replace("-", "");
        long startTime = System.currentTimeMillis();

        exchange.getAttributes().put(GatewayConstants.ATTR_TRACE_ID, traceId);
        exchange.getAttributes().put(GatewayConstants.ATTR_START_TIME, startTime);

        ServerHttpRequest request = exchange.getRequest().mutate()
                .header(GatewayConstants.HEADER_TRACE_ID, traceId)
                .build();

        String clientIp = ClientIpResolver.resolve(exchange.getRequest());
        exchange.getAttributes().put(GatewayConstants.ATTR_CLIENT_IP, clientIp);

        log.info("[{}] -> {} {} | IP: {}",
                traceId,
                request.getMethod(),
                request.getURI().getPath(),
                clientIp);

        return chain.filter(exchange.mutate().request(request).build())
                .doOnSuccess(v -> logResponse(exchange, traceId, startTime, null))
                .doOnError(err -> logResponse(exchange, traceId, startTime, err));
    }

    /**
     * 记录响应日志。异常路径下传入 err（作为最后一个参数，由 SLF4J 自动输出堆栈），
     * 此时响应状态码可能尚未写入，status 可能为 null。
     */
    private void logResponse(ServerWebExchange exchange, String traceId,
                             long startTime, Throwable err) {
        long duration = System.currentTimeMillis() - startTime;
        Object status = exchange.getResponse().getStatusCode();
        Route route = exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
        String routeId = route != null ? route.getId() : null;
        if (err != null) {
            // 末位 Throwable 参数触发堆栈输出，便于定位根因
            log.error("[{}] <- ERROR | {}ms | status={} | route={} | {}",
                    traceId, duration, status, routeId, err.getMessage(), err);
        } else {
            log.info("[{}] <- {} | {}ms | route={}", traceId, status, duration, routeId);
        }
    }

    @Override
    public int getOrder() {
        return -300;
    }
}
