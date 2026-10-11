package com.dyx.market.starter.web.config;

import com.dyx.market.domain.auth.service.AuthService;
import com.dyx.market.domain.auth.util.JwtTokenUtils;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.JwtException;

import java.time.Instant;
import java.util.Date;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.OctetSequenceKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.proc.SecurityContext;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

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
        javax.crypto.SecretKey key = JwtTokenUtils.buildSigningKey(secret);
        JwtEncoder encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(
                new OctetSequenceKey.Builder(key).keyUse(KeyUse.SIGNATURE).algorithm(JWSAlgorithm.HS256).build())));
        var jwsHeader = org.springframework.security.oauth2.jwt.JwsHeader.with(org.springframework.security.oauth2.jose.jws.MacAlgorithm.HS256).build();
        var claims = org.springframework.security.oauth2.jwt.JwtClaimsSet.builder()
                .subject("account-id")
                .expiresAt(Instant.now().minusSeconds(120))
                .build();
        String token = encoder.encode(JwtEncoderParameters.from(jwsHeader, claims)).getTokenValue();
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
