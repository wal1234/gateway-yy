package org.example.gateway.util;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.example.gateway.constant.GatewayConstants;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;

/**
 * 统一响应工具类：将错误信息以标准 JSON 格式写回客户端。
 * <p>
 * 见设计文档 附录「统一响应格式」。
 *
 * <pre>
 * {
 *   "code": 401,
 *   "message": "令牌已过期",
 *   "error": "TOKEN_EXPIRED",
 *   "traceId": "a1b2c3d4e5f6",
 *   "timestamp": "2026-07-17T15:20:30+08:00"
 * }
 * </pre>
 */
@Slf4j
public final class ResponseUtil {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .setSerializationInclusion(JsonInclude.Include.NON_NULL);

    private ResponseUtil() {
    }

    /**
     * 写入 JSON 错误响应并短路返回。
     *
     * @param exchange  请求上下文
     * @param status    HTTP 状态码
     * @param code      业务 code (一般与 status 一致)
     * @param message   提示信息
     * @param error     错误码枚举字符串
     * @param traceId   链路追踪 ID (可为 null，自动从 exchange 取)
     * @return Mono&lt;Void&gt; 用于 filter 短路
     */
    public static Mono<Void> writeError(ServerWebExchange exchange, HttpStatus status,
                                        int code, String message, String error, String traceId) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);

        if (traceId == null) {
            traceId = (String) exchange.getAttributes().get(GatewayConstants.ATTR_TRACE_ID);
        }

        ErrorBody body = new ErrorBody(code, message, error, traceId, OffsetDateTime.now().toString());
        byte[] bytes = toJsonBytes(body);

        DataBuffer buffer = response.bufferFactory().wrap(bytes);
        return response.writeWith(Mono.just(buffer));
    }

    /** 带请求体的 JSON 响应（用于自定义成功/失败响应） */
    public static Mono<Void> writeRaw(ServerWebExchange exchange, HttpStatus status, Object body) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        byte[] bytes = toJsonBytes(body);
        DataBuffer buffer = response.bufferFactory().wrap(bytes);
        return response.writeWith(Mono.just(buffer));
    }

    private static byte[] toJsonBytes(Object body) {
        try {
            return MAPPER.writeValueAsString(body).getBytes(StandardCharsets.UTF_8);
        } catch (JsonProcessingException e) {
            // 序列化失败不应静默：记录告警并返回兜底 500 体，避免向客户端暴露内部异常细节
            log.warn("响应序列化失败，返回兜底 500 | type={} | {}", body.getClass().getName(), e.getMessage(), e);
            return ("{\"code\":500,\"message\":\"序列化失败: " + e.getMessage() + "\"}")
                    .getBytes(StandardCharsets.UTF_8);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ErrorBody(int code, String message, String error, String traceId, String timestamp) {
    }
}
