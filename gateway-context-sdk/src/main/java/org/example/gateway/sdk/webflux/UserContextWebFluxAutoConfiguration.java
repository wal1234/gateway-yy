package org.example.gateway.sdk.webflux;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;

/**
 * WebFlux 用户上下文自动配置。
 *
 * <p>下游为 WebFlux（Reactive）应用时生效，注册 {@link UserContextWebFilter}。
 * Spring Boot 自动将 WebFilter bean 加入过滤器链。
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
public class UserContextWebFluxAutoConfiguration {

    @Bean
    UserContextWebFilter userContextWebFilter() {
        return new UserContextWebFilter();
    }
}
