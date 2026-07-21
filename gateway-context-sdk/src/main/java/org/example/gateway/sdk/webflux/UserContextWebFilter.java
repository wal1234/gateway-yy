package org.example.gateway.sdk.webflux;

import org.example.gateway.sdk.UserContext;
import org.example.gateway.sdk.UserContextResolver;
import org.springframework.core.Ordered;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;
import reactor.util.context.Context;

/**
 * WebFlux 用户上下文过滤器。
 *
 * <p>从请求 header 解析 {@link UserContext}，存入两处供响应式链取用：
 * <ul>
 *   <li>{@link ServerWebExchange} 属性（key = {@link #EXCHANGE_ATTRIBUTE}）--
 *       Controller 注入 exchange 时用 {@link UserContextWebFluxAccess#from}；</li>
 *   <li>Reactor Context（key = {@link #CONTEXT_KEY}）--
 *       响应式链内用 {@link UserContextWebFluxAccess#current()} 取。</li>
 * </ul>
 *
 * <p>响应式下避免静态 {@link ThreadLocal}（线程跨请求共享不安全）。
 */
public class UserContextWebFilter implements WebFilter, Ordered {

    /** exchange 属性 key（存 UserContext 实例）。 */
    public static final String EXCHANGE_ATTRIBUTE = UserContext.class.getName() + ".attribute";

    /** Reactor Context key（存 UserContext 实例）。 */
    public static final String CONTEXT_KEY = UserContext.class.getName();

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        var request = exchange.getRequest();
        UserContext ctx = UserContextResolver.resolve(request.getHeaders()::getFirst);
        exchange.getAttributes().put(EXCHANGE_ATTRIBUTE, ctx);
        return chain.filter(exchange).contextWrite(Context.of(CONTEXT_KEY, ctx));
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
