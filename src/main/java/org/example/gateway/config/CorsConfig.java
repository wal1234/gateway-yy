package org.example.gateway.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsWebFilter;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;

import lombok.extern.slf4j.Slf4j;

import java.util.List;

/**
 * CORS 跨域配置。见设计文档 第7.2节。
 *
 * <p>采用精确域名控制（非 {@code *}），并允许携带凭证。
 * 启动期打印生效来源，便于排查跨域误配。
 */
@Slf4j
@Configuration
public class CorsConfig {

    @Value("${gateway.cors.allowed-origins:https://www.example.com,https://app.example.com}")
    private List<String> allowedOrigins;

    @Bean
    public CorsWebFilter corsWebFilter() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(allowedOrigins);
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setAllowCredentials(true);
        config.setMaxAge(3600L); // 预检缓存 1 小时

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        log.info("CORS 已启用 | allowedOrigins={} | maxAge={}s", allowedOrigins, config.getMaxAge());
        return new CorsWebFilter(source);
    }
}
