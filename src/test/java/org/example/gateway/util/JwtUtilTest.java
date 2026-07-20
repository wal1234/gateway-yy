package org.example.gateway.util;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.security.SignatureException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * JwtUtil 单元测试。见设计文档 §5.1 / §5.4。
 *
 * <p>覆盖：Access Token 签发→解析往返；claims 正确性；过期抛
 * {@link ExpiredJwtException}；密钥 &lt; 64 字节抛 {@link IllegalStateException}（HS512 要求）；
 * Refresh Token 仅含最小声明。
 */
class JwtUtilTest {

    // base64 解码后为 64 字节（HS512 最小长度），仅供测试。值确定，保证测试可复现。
    private static final String VALID_SECRET =
            "pdRSz67jx4zikNiZhbtmfzgRSRikm+aXjGpeQ0Uhg4joJJCBjkud+NLeh90eM5X96q52CYIvuq8ZmEf6Gsc9cQ==";

    private JwtUtil jwtUtil;

    @BeforeEach
    void setUp() {
        jwtUtil = new JwtUtil();
        ReflectionTestUtils.setField(jwtUtil, "secret", VALID_SECRET);
        ReflectionTestUtils.setField(jwtUtil, "accessTokenExpiration", 7200000L);
        ReflectionTestUtils.setField(jwtUtil, "refreshTokenExpiration", 604800000L);
        ReflectionTestUtils.setField(jwtUtil, "issuer", "gateway-auth-service");
        jwtUtil.init();
    }

    @Test
    @DisplayName("Access Token 签发后可被正确解析，claims 齐全")
    void generateAndParseAccessToken() {
        String token = jwtUtil.generateAccessToken(
                1001L, "alice", List.of("ADMIN", "USER"), List.of("order:read"));

        Claims claims = jwtUtil.parseToken(token);

        assertEquals("1001", claims.getSubject());
        assertEquals("alice", claims.get("username", String.class));
        assertEquals(List.of("ADMIN", "USER"), claims.get("roles", List.class));
        assertEquals(List.of("order:read"), claims.get("permissions", List.class));
        assertEquals("gateway-auth-service", claims.getIssuer());
        assertNotNull(claims.getId());
        assertNotNull(claims.getExpiration());
    }

    @Test
    @DisplayName("Refresh Token 仅含最小声明，不含业务权限")
    void generateRefreshTokenMinimalClaims() {
        String refresh = jwtUtil.generateRefreshToken(1001L);

        Claims claims = jwtUtil.parseToken(refresh);

        assertEquals("1001", claims.getSubject());
        assertEquals("refresh", claims.get("type", String.class));
        assertNull(claims.get("roles"));
        assertNull(claims.get("permissions"));
    }

    @Test
    @DisplayName("过期的 Token 解析抛 ExpiredJwtException")
    void expiredTokenThrowsExpiredJwtException() {
        // 将过期时间设为负值，签发即过期
        ReflectionTestUtils.setField(jwtUtil, "accessTokenExpiration", -1000L);
        jwtUtil.init();
        String expired = jwtUtil.generateAccessToken(1L, "u", List.of(), List.of());

        assertThrows(ExpiredJwtException.class, () -> jwtUtil.parseToken(expired));
    }

    @Test
    @DisplayName("被篡改签名的 Token 解析抛 JwtException")
    void tamperedTokenThrowsJwtException() {
        String token = jwtUtil.generateAccessToken(1L, "u", List.of(), List.of());
        String tampered = token.substring(0, token.length() - 4) + "AAAA";

        assertThrows(SignatureException.class, () -> jwtUtil.parseToken(tampered));
    }

    @Test
    @DisplayName("密钥解码后 < 64 字节，init 抛 IllegalStateException")
    void shortSecretRejected() {
        JwtUtil bad = new JwtUtil();
        ReflectionTestUtils.setField(bad, "secret", "too-short-key");
        ReflectionTestUtils.setField(bad, "accessTokenExpiration", 7200000L);
        ReflectionTestUtils.setField(bad, "refreshTokenExpiration", 604800000L);
        ReflectionTestUtils.setField(bad, "issuer", "issuer");

        IllegalStateException ex = assertThrows(IllegalStateException.class, bad::init);
        assertTrue(ex.getMessage().contains("64"));
    }
}
