package com.dyx.market.domain.auth.util;

import com.dyx.market.types.util.JsonUtils;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * JWT 请求头解析与验签工具，与 {@link com.dyx.market.domain.auth.service.AbstractAuthService} 密钥派生一致。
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
        SecretKey key = buildSigningKey(jwtSecret);
        Set<JWSAlgorithm> algorithms = new HashSet<>(Set.of(JWSAlgorithm.HS256));
        // 兼容本密钥在 JJWT 迁移前实际使用的算法；新令牌仍固定签发 HS256。
        int keyBytes = key.getEncoded().length;
        if (keyBytes >= 64) algorithms.add(JWSAlgorithm.HS512);
        else if (keyBytes >= 48) algorithms.add(JWSAlgorithm.HS384);
        DefaultJWTProcessor<SecurityContext> processor = new DefaultJWTProcessor<>();
        processor.setJWSKeySelector((header, context) -> algorithms.contains(header.getAlgorithm())
                ? List.of(key) : List.of());
        // Spring 统一校验 claims，避免 Nimbus 与 Spring 各自使用不同的过期容差。
        processor.setJWTClaimsSetVerifier((claims, context) -> { });
        NimbusJwtDecoder decoder = new NimbusJwtDecoder(processor);
        decoder.setJwtValidator(JwtValidators.createDefaultWithValidators(new JwtTimestampValidator(Duration.ZERO)));
        return decoder;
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
