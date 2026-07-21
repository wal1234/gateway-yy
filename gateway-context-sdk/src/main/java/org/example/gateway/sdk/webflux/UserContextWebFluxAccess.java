package org.example.gateway.sdk.webflux;

import org.example.gateway.sdk.UserContext;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * WebFlux 下用户上下文访问入口。
 *
 * <p>响应式环境避免静态 {@link ThreadLocal}（EventLoop 线程跨请求共享，会导致上下文串号），
 * 改从 {@link ServerWebExchange} 属性或 Reactor Context 取用：
 * <ul>
 *   <li>注入 exchange 时：{@code UserContextWebFluxAccess.from(exchange)}；</li>
 *   <li>响应式链内：{@code UserContextWebFluxAccess.current()}
 *       （从 Reactor Context 取，返回 {@code Mono<UserContext>}，可能为空 Mono）。</li>
 * </ul>
 */
public final class UserContextWebFluxAccess {

    private UserContextWebFluxAccess() {
    }

    /** 从 exchange 属性取；未配置过滤器或缺失时返回空上下文（字段全空）。 */
    public static UserContext from(ServerWebExchange exchange) {
        Object ctx = exchange.getAttribute(UserContextWebFilter.EXCHANGE_ATTRIBUTE);
        return ctx instanceof UserContext userContext ? userContext : empty();
    }

    /**
     * 从 Reactor Context 取当前用户上下文。
     *
     * <p>典型用法：
     * <pre>{@code
     * return UserContextWebFluxAccess.current()
     *         .flatMap(ctx -> /* 用 ctx.userId() *\/ ...);
     * }</pre>
     *
     * @return 含上下文的 Mono，若链中无上下文则为空 Mono
     */
    public static Mono<UserContext> current() {
        return Mono.deferContextual(context -> {
            Object ctx = context.getOrDefault(UserContextWebFilter.CONTEXT_KEY, null);
            return Mono.justOrEmpty((UserContext) ctx);
        });
    }

    private static UserContext empty() {
        return new UserContext(null, null, List.of(), List.of());
    }
}
