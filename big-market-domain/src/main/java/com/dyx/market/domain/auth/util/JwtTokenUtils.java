package com.dyx.market.domain.auth.util;

import com.dyx.market.types.util.JsonUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;

/**
 * JWT 请求头解析与 HS256 验签工具，与 {@link com.dyx.market.domain.auth.service.AbstractAuthService} 密钥派生一致。
 * <p>
 * 签发与解析统一使用 Nimbus（Spring Security 自带），栈内不再有第二套 JWT 实现。
 */
public final class JwtTokenUtils {

    private static final String BEARER_PREFIX = "Bearer ";

    private JwtTokenUtils() {
    }

    /**
     * 支持裸 JWT 或标准 {@code Authorization: Bearer <jwt>} 格式。
     */
    public static String extractToken(String authHeader) {
        if (StringUtils.isBlank(authHeader)) {
            return authHeader;
        }
        String trimmed = authHeader.trim();
        if (trimmed.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            return trimmed.substring(BEARER_PREFIX.length()).trim();
        }
        return trimmed;
    }

    /**
     * 与 {@code AbstractAuthService} 相同的 HS256 密钥材料：≥32 字节用原文，否则 SHA-256 拉伸。
     */
    public static SecretKey buildSigningKey(String jwtSecret) {
        byte[] raw = jwtSecret.getBytes(StandardCharsets.UTF_8);
        byte[] keyMaterial = raw.length >= 32 ? raw : sha256(raw);
        return new SecretKeySpec(keyMaterial, "HmacSHA256");
    }

    /** 解析荷载为键值对；时间类字段（exp/iat）由 Nimbus 转换为 {@link java.time.Instant}。 */
    public static Map<String, Object> parseClaims(String authHeader, String jwtSecret) {
        String token = extractToken(authHeader);
        if (StringUtils.isBlank(token)) {
            return null;
        }
        Jwt jwt = decoderFor(jwtSecret).decode(token);
        return jwt.getClaims();
    }

    public static NimbusJwtDecoder decoderFor(String jwtSecret) {
        return NimbusJwtDecoder.withSecretKey(buildSigningKey(jwtSecret))
                .macAlgorithm(org.springframework.security.oauth2.jose.jws.MacAlgorithm.HS256)
                .build();
    }

    /** 供日志等场景的紧凑序列化；仅输出白名单字段，避免整段 claim 进日志。 */
    public static String claimsToJson(Map<String, Object> claims) {
        return JsonUtils.toJSONString(claims);
    }

    private static byte[] sha256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
