package org.example.gateway.filter;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.example.gateway.constant.GatewayConstants;
import org.example.gateway.service.TokenBlacklistService;
import org.example.gateway.util.JwtUtil;
import org.example.gateway.util.ResponseUtil;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * JWT 鉴权过滤器 (Order=-100)。
 * <p>见设计文档 第5.3节。
 *
 * <p>流程：白名单放行 -> 提取 Token -> 校验 -> 黑名单 -> 注入用户信息下游 Header。
 * 任意阶段失败即短路返回 401。
 */
@Slf4j
@Component
public class JwtAuthGlobalFilter implements GlobalFilter, Ordered {

    @Resource
    private JwtUtil jwtUtil;

    @Resource
    private TokenBlacklistService tokenBlacklistService;

    private static final AntPathMatcher PATH_MATCHER = new AntPathMatcher();

    /** 白名单路径：无需鉴权的公开接口 */
    private static final List<String> WHITE_LIST = List.of(
            "/api/auth/login",
            "/api/auth/register",
            "/api/auth/refresh",
            "/api/public/**",
            "/actuator/health",
            "/actuator/health/**"
    );

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        String path = request.getURI().getPath();

        // 1. 白名单放行
        if (isWhiteListed(path)) {
            return chain.filter(exchange);
        }

        // 2. 提取 Token
        String token = extractToken(request);
        if (!StringUtils.hasText(token)) {
            return reject(exchange, HttpStatus.UNAUTHORIZED,
                    "缺少认证令牌", GatewayConstants.ERR_MISSING_TOKEN);
        }

        // 3. 验证 Token 签名 + 过期
        final Claims claims;
        try {
            claims = jwtUtil.parseToken(token);
        } catch (ExpiredJwtException e) {
            return reject(exchange, HttpStatus.UNAUTHORIZED,
                    "令牌已过期", GatewayConstants.ERR_TOKEN_EXPIRED);
        } catch (JwtException e) {
            return reject(exchange, HttpStatus.UNAUTHORIZED,
                    "令牌无效", GatewayConstants.ERR_INVALID_TOKEN);
        }

        // 4. 检查黑名单（已主动注销的 Token）
        String jti = claims.getId();
        return tokenBlacklistService.isRevoked(jti)
                .flatMap(revoked -> {
                    if (Boolean.TRUE.equals(revoked)) {
                        return reject(exchange, HttpStatus.UNAUTHORIZED,
                                "令牌已被吊销", GatewayConstants.ERR_TOKEN_REVOKED);
                    }
                    // 5. 注入用户信息到下游请求 Header
                    ServerHttpRequest mutated = buildMutatedRequest(request, claims);
                    return chain.filter(exchange.mutate().request(mutated).build());
                });
    }

    private ServerHttpRequest buildMutatedRequest(ServerHttpRequest request, Claims claims) {
        String roles = joinClaim(claims, "roles");
        String permissions = joinClaim(claims, "permissions");
        // 先剥离外部可能伪造的受信 header，再注入网关认证后的值。
        // mutate 的 headers(consumer) 先于 header() 执行，保证下游只拿到网关注入的单值，
        // 防止客户端绕过鉴权伪造 X-User-Id 等身份信息。
        return request.mutate()
                .headers(h -> {
                    h.remove(GatewayConstants.HEADER_USER_ID);
                    h.remove(GatewayConstants.HEADER_USER_NAME);
                    h.remove(GatewayConstants.HEADER_USER_ROLES);
                    h.remove(GatewayConstants.HEADER_USER_PERMISSIONS);
                })
                .header(GatewayConstants.HEADER_USER_ID, claims.getSubject())
                .header(GatewayConstants.HEADER_USER_NAME,
                        claims.get("username", String.class))
                .header(GatewayConstants.HEADER_USER_ROLES, roles)
                .header(GatewayConstants.HEADER_USER_PERMISSIONS, permissions)
                .build();
    }

    /** 将 List 型 claim 拼接为逗号分隔字符串；非 List 或缺失返回空串。 */
    private String joinClaim(Claims claims, String key) {
        Object obj = claims.get(key);
        if (obj instanceof List<?> list) {
            return String.join(",", list.stream().map(String::valueOf).toList());
        }
        return "";
    }

    private boolean isWhiteListed(String path) {
        return WHITE_LIST.stream().anyMatch(p -> PATH_MATCHER.match(p, path));
    }

    private String extractToken(ServerHttpRequest request) {
        String auth = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (StringUtils.hasText(auth) && auth.startsWith("Bearer ")) {
            return auth.substring(7);
        }
        return null;
    }

    private Mono<Void> reject(ServerWebExchange exchange, HttpStatus status,
                             String message, String errorCode) {
        return ResponseUtil.writeError(exchange, status, status.value(), message, errorCode, null);
    }

    @Override
    public int getOrder() {
        return -100;
    }
}
