package org.example.gateway.handler;

import com.alibaba.csp.sentinel.adapter.gateway.sc.callback.BlockRequestHandler;
import com.alibaba.csp.sentinel.adapter.gateway.sc.callback.GatewayCallbackManager;
import com.alibaba.csp.sentinel.adapter.gateway.sc.exception.SentinelGatewayBlockExceptionHandler;
import com.alibaba.csp.sentinel.slots.block.BlockException;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeException;
import com.alibaba.csp.sentinel.slots.block.flow.FlowException;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.example.gateway.constant.GatewayConstants;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.server.ServerResponse;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.time.OffsetDateTime;

/**
 * Sentinel 限流 / 熔断统一降级响应处理器。见设计文档 第6.3节。
 *
 * <p>Sentinel 1.8.x 网关适配器的正确 API：
 * <ul>
 *   <li>实现 {@link BlockRequestHandler}（非设计文档中笔误的 {@code BlockExceptionHandler}，该类在本版本不存在）；</li>
 *   <li>方法 {@code handleRequest} 返回 {@code Mono&lt;ServerResponse&gt;}（非 {@code Mono&lt;Void&gt;}）；</li>
 *   <li>注册：{@link GatewayCallbackManager#setBlockHandler(BlockRequestHandler)}。</li>
 * </ul>
 *
 * <p>注：{@code SentinelGatewayBlockExceptionHandler}（实现 {@code WebExceptionHandler}）由
 * {@code SentinelSCGAutoConfiguration} 自动装配为 Bean，在拦截到 {@link BlockException} 时委托
 * {@link GatewayCallbackManager#getBlockHandler()}（即本类）生成响应体。本类无需、也不应再手动
 * 创建该异常处理器 Bean。
 */
@Slf4j
@Configuration
public class GatewayBlockRequestHandler implements BlockRequestHandler {

    @PostConstruct
    public void register() {
        GatewayCallbackManager.setBlockHandler(this);
        log.info("Sentinel Gateway 降级处理器已注册: {}", this.getClass().getSimpleName());
    }

    @Override
    public Mono<ServerResponse> handleRequest(ServerWebExchange exchange, Throwable ex) {
        HttpStatus status;
        int code;
        String errorCode;
        String message;

        // BlockException 才是 Sentinel 拦截；其它异常按 503 兜底
        if (ex instanceof DegradeException) {
            status = HttpStatus.SERVICE_UNAVAILABLE;
            code = 503;
            errorCode = GatewayConstants.ERR_SERVICE_DEGRADED;
            message = "服务暂时不可用，请稍后重试";
        } else if (ex instanceof FlowException) {
            status = HttpStatus.TOO_MANY_REQUESTS;
            code = 429;
            errorCode = GatewayConstants.ERR_RATE_LIMITED;
            message = "请求过于频繁，请稍后重试";
        } else if (ex instanceof BlockException be) {
            status = HttpStatus.SERVICE_UNAVAILABLE;
            code = 503;
            errorCode = "BLOCKED";
            message = "请求被拒绝";
        } else {
            status = HttpStatus.SERVICE_UNAVAILABLE;
            code = 503;
            errorCode = "BLOCKED";
            message = "请求被拒绝";
        }

        String traceId = (String) exchange.getAttribute(GatewayConstants.ATTR_TRACE_ID);
        log.warn("[{}] Sentinel 拦截: {} | {}", traceId, errorCode, ex.getClass().getSimpleName());

        String body = """
                {"code":%d,"message":"%s","error":"%s","traceId":"%s","timestamp":"%s"}
                """.formatted(code, message, errorCode,
                traceId == null ? "" : traceId,
                OffsetDateTime.now().toString());

        return ServerResponse.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body);
    }
}
