package org.example.gateway.handler;

import com.alibaba.csp.sentinel.adapter.gateway.sc.callback.BlockExceptionHandler;
import com.alibaba.csp.sentinel.adapter.gateway.sc.callback.GatewayCallbackManager;
import com.alibaba.csp.sentinel.slots.block.BlockException;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeException;
import com.alibaba.csp.sentinel.slots.block.flow.FlowException;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.example.gateway.constant.GatewayConstants;
import org.example.gateway.util.ResponseUtil;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Sentinel 限流 / 熔断统一降级响应处理器。见设计文档 第6.3节。
 *
 * <p>通过 {@link GatewayCallbackManager} 注册，对 {@code BlockException}
 * 返回标准 JSON（503 / 429），避免直接吐露 Sentinel 默认文本。
 */
@Slf4j
@Component
public class GatewayBlockExceptionHandler implements BlockExceptionHandler {

    @PostConstruct
    public void register() {
        GatewayCallbackManager.setBlockExceptionHandler(this);
        log.info("Sentinel Gateway 降级处理器已注册: {}", this.getClass().getSimpleName());
    }

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, BlockException ex) {
        HttpStatus status;
        int code;
        String errorCode;
        String message;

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
        } else {
            status = HttpStatus.SERVICE_UNAVAILABLE;
            code = 503;
            errorCode = "BLOCKED";
            message = "请求被拒绝";
        }

        log.warn("[{}] Sentinel 拦截: {} | resource={}",
                exchange.getAttribute(GatewayConstants.ATTR_TRACE_ID),
                errorCode, ex.getRule() != null ? ex.getRule().getResource() : "unknown");

        return ResponseUtil.writeError(exchange, status, code, message, errorCode, null);
    }
}
