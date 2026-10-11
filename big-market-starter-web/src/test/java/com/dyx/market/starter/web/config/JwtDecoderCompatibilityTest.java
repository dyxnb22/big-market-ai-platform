package com.dyx.market.starter.web.config;

import com.dyx.market.domain.auth.service.AuthService;
import com.dyx.market.domain.auth.util.JwtTokenUtils;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.JwtException;

import java.util.Date;

import static org.junit.jupiter.api.Assertions.*;

class JwtDecoderCompatibilityTest {
    @Test void currentIssuerTokensWorkWithEverySupportedSecretStrength() {
        for (int length : new int[]{16, 32, 48, 64}) {
            String secret = "s".repeat(length);
            String token = new AuthService(secret).createToken("account-id");
            var decoded = HttpSecurityAutoConfiguration.jwtDecoder(secret).decode(token);
            assertEquals("account-id", decoded.getSubject());
            assertEquals("account-id", decoded.getClaimAsString("openId"));
        }
    }

    @Test void anotherSecretCannotAuthenticateEvenWithTheSameAlgorithm() {
        String token = new AuthService("s".repeat(48)).createToken("account-id");
        assertThrows(JwtException.class,
                () -> HttpSecurityAutoConfiguration.jwtDecoder("t".repeat(48)).decode(token));
    }

    @Test void expiredSignedTokensAreRejected() {
        String secret = "s".repeat(48);
        String token = Jwts.builder().subject("account-id")
                .expiration(new Date(System.currentTimeMillis() - 120_000))
                .signWith(JwtTokenUtils.buildSigningKey(secret)).compact();
        assertThrows(JwtException.class,
                () -> HttpSecurityAutoConfiguration.jwtDecoder(secret).decode(token));
    }

    @Test void anUnsignedTokenCannotAuthenticate() {
        // alg=none 的未签名 JWT 固定样例：jjwt 0.12+ 不再允许无签名的 builder 直接 compact()。
        String token = "eyJhbGciOiJub25lIn0.eyJzdWIiOiJhY2NvdW50LWlkIn0.";
        assertThrows(JwtException.class,
                () -> HttpSecurityAutoConfiguration.jwtDecoder("s".repeat(48)).decode(token));
    }
}
