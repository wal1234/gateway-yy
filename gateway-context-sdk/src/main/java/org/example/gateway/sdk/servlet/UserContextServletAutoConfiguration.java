package org.example.gateway.sdk.servlet;

import jakarta.servlet.Filter;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;

/**
 * Servlet 用户上下文自动配置。
 *
 * <p>下游为 Servlet Web 应用时生效，注册 {@link UserContextServletFilter}（order 尽量靠前，
 * 在业务 Filter 之前解析出上下文）。WebFlux 环境因 {@link Filter} 类不在类路径而自动跳过。
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(Filter.class)
public class UserContextServletAutoConfiguration {

    /** 留出余量靠前执行，但允许下游覆盖顺序。 */
    private static final int FILTER_ORDER = Integer.MIN_VALUE + 100;

    @Bean
    FilterRegistrationBean<UserContextServletFilter> userContextServletFilterRegistration() {
        FilterRegistrationBean<UserContextServletFilter> registration = new FilterRegistrationBean<>();
        registration.setFilter(new UserContextServletFilter());
        registration.setOrder(FILTER_ORDER);
        registration.addUrlPatterns("/*");
        registration.setName("userContextServletFilter");
        return registration;
    }
}
