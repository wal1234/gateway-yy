package org.example.gateway.constant;

/**
 * 网关全局常量。集中管理 Header 名、属性 Key、错误码等，避免散落硬编码。
 * 见设计文档 第2.3节、第5.3节、附录错误码表。
 */
public final class GatewayConstants {

    private GatewayConstants() {
    }

    /** 请求开始时间 (ms)，存入 exchange attributes 供响应阶段计算耗时 */
    public static final String ATTR_START_TIME = "startTime";

    /** 链路追踪 ID，贯穿请求日志与下游 Header */
    public static final String ATTR_TRACE_ID = "traceId";

    /** 客户端真实 IP */
    public static final String ATTR_CLIENT_IP = "clientIp";

    // ===== 下游注入 Header =====
    public static final String HEADER_TRACE_ID = "X-Trace-Id";
    public static final String HEADER_USER_ID = "X-User-Id";
    public static final String HEADER_USER_NAME = "X-User-Name";
    public static final String HEADER_USER_ROLES = "X-User-Roles";
    public static final String HEADER_USER_PERMISSIONS = "X-User-Permissions";

    // ===== 客户端 IP 相关 Header =====
    public static final String HEADER_X_FORWARDED_FOR = "X-Forwarded-For";
    public static final String HEADER_X_REAL_IP = "X-Real-IP";

    // ===== Redis Key 前缀 =====
    public static final String KEY_TOKEN_BLACKLIST = "blacklist:token:";
    public static final String KEY_IP_BLACKLIST = "gateway:ip:blacklist";

    /** Content-Type: application/json; UTF-8 */
    public static final String JSON_UTF_8 = "application/json;charset=UTF-8";

    // ===== 错误码 (附录错误码总表) =====
    public static final String ERR_BAD_REQUEST = "BAD_REQUEST";
    public static final String ERR_MISSING_TOKEN = "MISSING_TOKEN";
    public static final String ERR_TOKEN_EXPIRED = "TOKEN_EXPIRED";
    public static final String ERR_INVALID_TOKEN = "INVALID_TOKEN";
    public static final String ERR_TOKEN_REVOKED = "TOKEN_REVOKED";
    public static final String ERR_IP_FORBIDDEN = "IP_FORBIDDEN";
    public static final String ERR_NOT_FOUND = "NOT_FOUND";
    public static final String ERR_RATE_LIMITED = "RATE_LIMITED";
    public static final String ERR_SERVICE_DEGRADED = "SERVICE_DEGRADED";
    public static final String ERR_BAD_GATEWAY = "BAD_GATEWAY";
    public static final String ERR_GATEWAY_TIMEOUT = "GATEWAY_TIMEOUT";
}
