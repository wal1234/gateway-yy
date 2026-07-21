package org.example.gateway.sdk;

import java.util.List;

/**
 * 用户上下文：网关鉴权后注入的当前用户信息（不可变）。
 *
 * <p>由 {@link UserContextResolver} 从网关注入的 {@code X-User-*} header 解析填充。
 * 业务代码取用方式取决于下游技术栈：
 * <ul>
 *   <li>Servlet：{@code org.example.gateway.sdk.servlet.ServletUserContextHolder.get()}；</li>
 *   <li>WebFlux：{@code org.example.gateway.sdk.webflux.UserContextWebFluxAccess.from(exchange)} 或
 *       {@code UserContextWebFluxAccess.current()}（Reactor Context）。</li>
 * </ul>
 *
 * @param userId      用户 ID（JWT sub，解析失败为 null）
 * @param username    用户名（缺失为空串）
 * @param roles       角色列表（缺失为空列表）
 * @param permissions 权限列表（缺失为空列表）
 */
public record UserContext(
        Long userId,
        String username,
        List<String> roles,
        List<String> permissions
) {
}
