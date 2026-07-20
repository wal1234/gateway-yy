package org.example.gateway.handler;

import lombok.extern.slf4j.Slf4j;
import org.example.gateway.constant.GatewayConstants;
import org.example.gateway.util.ResponseUtil;
import org.springframework.boot.web.reactive.error.ErrorWebExceptionHandler;
import org.springframework.cloud.gateway.support.NotFoundException;
import org.springframework.cloud.gateway.support.TimeoutException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * 全局异常处理器（响应式）。见设计文档 附录「统一响应格式」与错误码总表。
 *
 * <p>覆盖设计文档差异说明 #7 所列「未实现」的 404 / 502 / 504 统一 JSON 响应：
 * <ul>
 *   <li>{@link NotFoundException}（无匹配路由）-> 404 NOT_FOUND；</li>
 *   <li>{@link TimeoutException}（网关 response-timeout 超时）-> 504 GATEWAY_TIMEOUT；</li>
 *   <li>{@link ResponseStatusException}：504 仍按超时处理，其余 5xx 归 502 BAD_GATEWAY，
 *       4xx 透传状态码并归 BAD_REQUEST；</li>
 *   <li>其它未预期 {@link Throwable} -> 502 BAD_GATEWAY 兜底。</li>
 * </ul>
 *
 * <p>实现 {@link ErrorWebExceptionHandler}，并以 {@code @Order(-2)} 优先于
 * Spring Boot 默认的 {@code DefaultErrorWebExceptionHandler}（其 {@code @Order(-1)}）。
 * 由于后者以 {@code @ConditionalOnMissingBean(ErrorWebExceptionHandler.class)} 注册，
 * 本 Bean 存在即替代默认实现，无需手动排他。
 *
 * <p>注：被前置过滤器（IP 黑名单 / JWT / Sentinel 降级）短路返回的请求不会进入此处理器——
 * 它们通过 {@code ResponseUtil.writeError} 直接 {@code writeWith}，不抛异常。
 * 本处理器只处理过滤器链抛出或传播上来的异常。
 */
@Slf4j
@Component
@Order(-2)
public class GatewayErrorWebExceptionHandler implements ErrorWebExceptionHandler {

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable ex) {
        // 响应已提交（如被下游部分写入）则保留原始错误，避免二次写入
        if (exchange.getResponse().isCommitted()) {
            return Mono.error(ex);
        }

        String traceId = (String) exchange.getAttribute(GatewayConstants.ATTR_TRACE_ID);

        HttpStatus status;
        int code;
        String errorCode;
        String message;

        if (ex instanceof NotFoundException) {
            // 1. 无匹配路由
            status = HttpStatus.NOT_FOUND;
            code = HttpStatus.NOT_FOUND.value();
            errorCode = GatewayConstants.ERR_NOT_FOUND;
            message = "请求的资源不存在";
        } else if (ex instanceof TimeoutException) {
            // 2. 网关响应超时（SCG TimeoutException 无内置状态码）
            status = HttpStatus.GATEWAY_TIMEOUT;
            code = HttpStatus.GATEWAY_TIMEOUT.value();
            errorCode = GatewayConstants.ERR_GATEWAY_TIMEOUT;
            message = "网关请求超时";
        } else if (ex instanceof ResponseStatusException rse) {
            // 3. 响应状态异常：按状态码分流
            HttpStatusCode httpStatus = rse.getStatusCode();
            int sc = httpStatus.value();
            if (sc == HttpStatus.GATEWAY_TIMEOUT.value()) {
                status = HttpStatus.GATEWAY_TIMEOUT;
                code = sc;
                errorCode = GatewayConstants.ERR_GATEWAY_TIMEOUT;
                message = "网关请求超时";
            } else if (sc >= 500) {
                status = HttpStatus.BAD_GATEWAY;
                code = HttpStatus.BAD_GATEWAY.value();
                errorCode = GatewayConstants.ERR_BAD_GATEWAY;
                message = "上游服务异常";
            } else {
                // 4xx 等：透传状态码，统一为 BAD_REQUEST 风格
                HttpStatus resolved = HttpStatus.resolve(sc);
                status = resolved != null ? resolved : HttpStatus.BAD_REQUEST;
                code = sc;
                errorCode = GatewayConstants.ERR_BAD_REQUEST;
                message = rse.getReason() != null ? rse.getReason() : "请求错误";
            }
        } else {
            // 4. 未预期异常兜底
            status = HttpStatus.BAD_GATEWAY;
            code = HttpStatus.BAD_GATEWAY.value();
            errorCode = GatewayConstants.ERR_BAD_GATEWAY;
            message = "网关错误";
        }

        log.warn("[{}] 网关异常: {} | {} | {} | {}",
                traceId, errorCode, status, ex.getClass().getSimpleName(), ex.getMessage());

        return ResponseUtil.writeError(exchange, status, code, message, errorCode, traceId);
    }
}
