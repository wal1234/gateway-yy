package org.example.gateway.sdk.servlet;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.example.gateway.sdk.UserContext;
import org.example.gateway.sdk.UserContextResolver;

import java.io.IOException;

/**
 * Servlet 用户上下文过滤器。
 *
 * <p>从请求 header 解析 {@link UserContext} 放入 {@link ServletUserContextHolder}（ThreadLocal），
 * 请求结束后在 {@code finally} 中清理，防止线程池复用导致上下文串号。
 *
 * <p>非 HTTP 请求直接放行。
 */
public class UserContextServletFilter implements Filter {

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        if (request instanceof HttpServletRequest httpRequest) {
            UserContext ctx = UserContextResolver.resolve(httpRequest::getHeader);
            try {
                ServletUserContextHolder.set(ctx);
                chain.doFilter(request, response);
            } finally {
                ServletUserContextHolder.clear();
            }
        } else {
            chain.doFilter(request, response);
        }
    }
}
