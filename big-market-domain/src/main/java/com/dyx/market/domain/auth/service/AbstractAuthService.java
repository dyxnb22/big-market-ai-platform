package com.dyx.market.domain.auth.service;

import com.dyx.market.domain.auth.util.JwtTokenUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import javax.crypto.SecretKey;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.OctetSequenceKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.proc.SecurityContext;

/**
 * 鉴权抽象基类：基于 HS256 的 JWT 签发、解析与校验（Nimbus 实现，与 starter-web 校验端同栈）。
 * <p>
 * 子类实现 {@link IAuthService} 的业务入口；本类封装 encode/decode 及 jti、过期时间等载荷提取。
 */
@Slf4j
public abstract class AbstractAuthService implements IAuthService {

    private final SecretKey signingKey;
    private final JwtEncoder jwtEncoder;
    private final NimbusJwtDecoder jwtDecoder;

    protected AbstractAuthService(String jwtSecret) {
        this.signingKey = JwtTokenUtils.buildSigningKey(jwtSecret);
        com.nimbusds.jose.jwk.JWK jwk = new OctetSequenceKey.Builder(this.signingKey)
                .keyUse(KeyUse.SIGNATURE)
                .keyID("auth-signing")
                .algorithm(JWSAlgorithm.HS256)
                .build();
        this.jwtEncoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwk)));
        this.jwtDecoder = NimbusJwtDecoder.withSecretKey(this.signingKey)
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
    }

    /**
     * 签发 JWT 字符串，包含 header、payload（iat/jti/iss/exp 等）与签名三部分。
     */
    protected String encode(String issuer, long ttlMillis, Map<String, Object> claims) {
        // iss 签发人，ttlMillis 生存时间，claims 为荷载中的扩展非隐私字段
        // 防御性拷贝：避免编码过程污染调用方持有的 map
        Map<String, Object> payload = claims != null ? new HashMap<>(claims) : new HashMap<>();
        long nowMillis = System.currentTimeMillis();
        org.springframework.security.oauth2.jwt.JwtClaimsSet.Builder claimsSet =
                org.springframework.security.oauth2.jwt.JwtClaimsSet.builder()
                        .id(UUID.randomUUID().toString())
                        .issuedAt(Instant.ofEpochMilli(nowMillis))
                        .subject(issuer);
        payload.forEach(claimsSet::claim);
        if (ttlMillis > 0) {
            claimsSet.expiresAt(Instant.ofEpochMilli(nowMillis + ttlMillis));
        }
        org.springframework.security.oauth2.jwt.JwsHeader jwsHeader =
                org.springframework.security.oauth2.jwt.JwsHeader.with(MacAlgorithm.HS256).build();
        return jwtEncoder.encode(JwtEncoderParameters.from(jwsHeader, claimsSet.build())).getTokenValue();
    }

    // 解析 jwtToken，得到荷载部分所有键值对；exp/iat 已由 Nimbus 转为 Instant
    protected Map<String, Object> decode(String jwtToken) {
        return jwtDecoder.decode(JwtTokenUtils.extractToken(jwtToken)).getClaims();
    }

    // 判断 jwtToken 是否合法
    protected boolean isVerify(String jwtToken) {
        try {
            decode(jwtToken);
            return true;
        } catch (Exception e) {
            log.error("jwt isVerify Err", e);
            return false;
        }
    }

    protected String extractJtiFromToken(String jwtToken) {
        return extractClaimValue(jwtToken, "jti", String.class, null);
    }

    protected long extractExpirationFromToken(String jwtToken) {
        Object exp = extractClaimValue(jwtToken, "exp", Object.class, null);
        if (exp instanceof Instant instant) return instant.toEpochMilli();
        if (exp instanceof Number number) return number.longValue();
        return 0L;
    }

    private <T> T extractClaimValue(String jwtToken, String claim, Class<T> type, T fallback) {
        try {
            return type.cast(decode(jwtToken).get(claim));
        } catch (Exception e) {
            log.error("Failed to extract claim from token", e);
            return fallback;
        }
    }

}
