package org.example.gateway.sdk;

import org.springframework.util.StringUtils;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

/**
 * 从 HTTP header 解析 {@link UserContext}（框架无关，Servlet / WebFlux 共用）。
 *
 * <p>采用函数式头访问器 {@code Function<String, String>} 注入，避免绑定具体框架类型：
 * <ul>
 *   <li>Servlet：{@code request::getHeader}；</li>
 *   <li>WebFlux：{@code name -> exchange.getRequest().getHeaders().getFirst(name)}。</li>
 * </ul>
 *
 * <p>{@code roles} / {@code permissions} 按逗号分隔（与网关 {@code JwtAuthGlobalFilter.joinClaim} 拼接格式一致），
 * 缺失或为空返回空列表。
 */
public final class UserContextResolver {

    private UserContextResolver() {
    }

    /**
     * @param headerGetter 按头名取首值的访问器，返回值可为 {@code null}
     */
    public static UserContext resolve(Function<String, String> headerGetter) {
        Long userId = parseLong(headerGetter.apply(UserContextConstants.HEADER_USER_ID));
        String username = nullToEmpty(headerGetter.apply(UserContextConstants.HEADER_USER_NAME));
        List<String> roles = splitCsv(headerGetter.apply(UserContextConstants.HEADER_USER_ROLES));
        List<String> permissions = splitCsv(headerGetter.apply(UserContextConstants.HEADER_USER_PERMISSIONS));
        return new UserContext(userId, username, roles, permissions);
    }

    private static Long parseLong(String s) {
        if (!StringUtils.hasText(s)) {
            return null;
        }
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String nullToEmpty(String s) {
        return s != null ? s : "";
    }

    private static List<String> splitCsv(String s) {
        if (!StringUtils.hasText(s)) {
            return Collections.emptyList();
        }
        return Arrays.stream(s.split(","))
                .map(String::trim)
                .filter(StringUtils::hasText)
                .toList();
    }
}
