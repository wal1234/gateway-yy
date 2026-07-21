package org.example.gateway.sdk.servlet;

import org.example.gateway.sdk.UserContext;

/**
 * Servlet 环境用户上下文持有者（{@link ThreadLocal}）。
 *
 * <p>由 {@link UserContextServletFilter} 在请求开始时 {@link #set}、结束时 {@link #clear}。
 * 业务代码在请求处理线程内同步取用：
 * <pre>{@code
 * UserContext ctx = ServletUserContextHolder.get();
 * if (ctx != null) {
 *     Long userId = ctx.userId();
 *     boolean isAdmin = ctx.roles().contains("ADMIN");
 * }
 * }</pre>
 *
 * <p><b>响应式（WebFlux）下请勿使用</b>：线程跨请求共享会导致上下文串号，
 * WebFlux 环境改用 {@code UserContextWebFluxAccess}。
 */
public final class ServletUserContextHolder {

    private static final ThreadLocal<UserContext> HOLDER = new ThreadLocal<>();

    private ServletUserContextHolder() {
    }

    public static void set(UserContext ctx) {
        HOLDER.set(ctx);
    }

    /** 返回当前请求用户上下文；未在过滤器链内或缺失时为 {@code null}。 */
    public static UserContext get() {
        return HOLDER.get();
    }

    public static void clear() {
        HOLDER.remove();
    }
}
