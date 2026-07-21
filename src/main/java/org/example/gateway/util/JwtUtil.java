package org.example.gateway.util;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.UUID;

/**
 * JWT 工具类（JJWT 0.12.x 新 API）。
 * <p>
 * 见设计文档 第5.1、5.4 节。
 *
 * <p>说明：本类只负责 JWT 的签发与解析，Token 黑名单逻辑由
 * {@code TokenBlacklistService} 处理，职责分离。
 *
 * <p>算法：HS512，要求密钥 &gt;= 512 bit (64 bytes)。
 * {@code jwt.secret} 支持 base64 编码字符串或原始字符串。
 */
@Component
@Slf4j
public class JwtUtil {

    @Value("${jwt.secret}")
    private String secret;

    @Value("${jwt.access-token-expiration:7200000}")
    private long accessTokenExpiration;

    @Value("${jwt.refresh-token-expiration:604800000}")
    private long refreshTokenExpiration;

    @Value("${jwt.issuer:gateway-auth-service}")
    private String issuer;

    private SecretKey key;

    @PostConstruct
    public void init() {
        byte[] keyBytes = decodeSecret(secret);
        if (keyBytes.length < 64) {
            throw new IllegalStateException(
                    "jwt.secret 长度不足，HS512 要求 >= 64 字节 (512 bit)，当前: " + keyBytes.length);
        }
        this.key = Keys.hmacShaKeyFor(keyBytes);
        // 启动期确认密钥已就绪与令牌过期策略，便于排查密钥配置/有效期异常
        log.info("JWT 密钥已加载 | bits={} | issuer={} | accessToken={}ms | refreshToken={}ms",
                keyBytes.length * 8, issuer, accessTokenExpiration, refreshTokenExpiration);
    }

    /**
     * 生成 Access Token。见设计文档 5.1 / 5.4。
     */
    public String generateAccessToken(Long userId, String username,
                                      List<String> roles, List<String> permissions) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("username", username)
                .claim("roles", roles)
                .claim("permissions", permissions)
                .id(UUID.randomUUID().toString())
                .issuedAt(new Date(now))
                .expiration(new Date(now + accessTokenExpiration))
                .issuer(issuer)
                .signWith(key, Jwts.SIG.HS512)
                .compact();
    }

    /**
     * 生成 Refresh Token（仅含最小声明，不携带业务权限）。
     */
    public String generateRefreshToken(Long userId) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("type", "refresh")
                .id(UUID.randomUUID().toString())
                .issuedAt(new Date(now))
                .expiration(new Date(now + refreshTokenExpiration))
                .issuer(issuer)
                .signWith(key, Jwts.SIG.HS512)
                .compact();
    }

    /**
     * 解析 Token，失败抛 {@link JwtException}（含 {@link ExpiredJwtException}）。
     */
    public Claims parseToken(String token) throws JwtException {
        return Jwts.parser()
                .verifyWith(key)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    public long getAccessTokenExpiration() {
        return accessTokenExpiration;
    }

    public long getRefreshTokenExpiration() {
        return refreshTokenExpiration;
    }

    /** 优先按 base64 解码；非合法 base64 则使用原始字符串字节 */
    private static byte[] decodeSecret(String secret) {
        try {
            return Base64.getDecoder().decode(secret);
        } catch (IllegalArgumentException notBase64) {
            return secret.getBytes(StandardCharsets.UTF_8);
        }
    }
}
