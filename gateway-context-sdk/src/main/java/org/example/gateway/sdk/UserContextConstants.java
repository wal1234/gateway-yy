package org.example.gateway.sdk;

/**
 * 用户上下文 header 常量。
 *
 * <p><b>必须与网关 {@code GatewayConstants} 中的同名常量保持一致</b>：
 * {@code X-User-Id} / {@code X-User-Name} / {@code X-User-Roles} / {@code X-User-Permissions}。
 * 网关 {@code JwtAuthGlobalFilter} 注入这些 header（并剥离外部伪造值），本 SDK 解析。
 * 两处各自硬编码，改动时需同步。
 */
public final class UserContextConstants {

    private UserContextConstants() {
    }

    public static final String HEADER_USER_ID = "X-User-Id";
    public static final String HEADER_USER_NAME = "X-User-Name";
    public static final String HEADER_USER_ROLES = "X-User-Roles";
    public static final String HEADER_USER_PERMISSIONS = "X-User-Permissions";
}
