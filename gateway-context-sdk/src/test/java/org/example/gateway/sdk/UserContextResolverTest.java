package org.example.gateway.sdk;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link UserContextResolver} 单元测试。
 */
class UserContextResolverTest {

    @Test
    void resolve_populatesAllFields() {
        Map<String, String> headers = new HashMap<>();
        headers.put(UserContextConstants.HEADER_USER_ID, "1001");
        headers.put(UserContextConstants.HEADER_USER_NAME, "alice");
        headers.put(UserContextConstants.HEADER_USER_ROLES, "ADMIN,USER");
        headers.put(UserContextConstants.HEADER_USER_PERMISSIONS, "user:read,order:write");

        UserContext ctx = UserContextResolver.resolve(headers::get);

        assertEquals(1001L, ctx.userId());
        assertEquals("alice", ctx.username());
        assertEquals(List.of("ADMIN", "USER"), ctx.roles());
        assertEquals(List.of("user:read", "order:write"), ctx.permissions());
    }

    @Test
    void resolve_trimsRolesAndFiltersBlanks() {
        Map<String, String> headers = new HashMap<>();
        headers.put(UserContextConstants.HEADER_USER_ROLES, "  ADMIN ,, , USER ");

        UserContext ctx = UserContextResolver.resolve(headers::get);

        assertEquals(List.of("ADMIN", "USER"), ctx.roles());
    }

    @Test
    void resolve_missingHeaders_yieldsEmptyDefaults() {
        Map<String, String> empty = new HashMap<>();

        UserContext ctx = UserContextResolver.resolve(empty::get);

        assertNull(ctx.userId());
        assertEquals("", ctx.username());
        assertTrue(ctx.roles().isEmpty());
        assertTrue(ctx.permissions().isEmpty());
    }

    @Test
    void resolve_invalidUserId_isNull() {
        Map<String, String> headers = new HashMap<>();
        headers.put(UserContextConstants.HEADER_USER_ID, "not-a-number");

        UserContext ctx = UserContextResolver.resolve(headers::get);

        assertNull(ctx.userId());
    }

    @Test
    void resolve_nullHeaderValues_areHandled() {
        Function<String, String> nullGetter = name -> null;

        UserContext ctx = UserContextResolver.resolve(nullGetter);

        assertNull(ctx.userId());
        assertEquals("", ctx.username());
        assertTrue(ctx.roles().isEmpty());
        assertTrue(ctx.permissions().isEmpty());
    }
}
