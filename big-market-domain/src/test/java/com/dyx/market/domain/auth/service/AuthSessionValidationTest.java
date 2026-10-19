package com.dyx.market.domain.auth.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.dyx.market.domain.auth.util.JwtTokenUtils;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

public class AuthSessionValidationTest {
    private AuthService auth;
    private final AtomicReference<AuthSession> current=new AtomicReference<>();
    private InMemoryTokenRevocationService revoked;

    @BeforeEach public void setUp() {
        current.set(session("account-id","active",1,true));
        auth=new AuthService("session-fixture-secret-at-least-32-bytes");
        revoked=new InMemoryTokenRevocationService();
        ReflectionTestUtils.setField(auth,"sessionCheckEnabled",true);
        ReflectionTestUtils.setField(auth,"sessionPolicy",(AuthSessionPolicy)id->Optional.ofNullable(current.get()));
        ReflectionTestUtils.setField(auth,"tokenRevocationService",revoked);
    }

    @Test public void stateAndVersionChangesInvalidateTokensWithoutRevivingOldSessions() {
        String original=auth.createToken("account-id");
        assertTrue(auth.checkToken("Bearer "+original));
        current.set(session("account-id","disabled",2,true));
        assertFalse(auth.checkToken(original));
        current.set(session("account-id","active",3,true));
        assertFalse(auth.checkToken(original));
        String newToken=auth.createToken("account-id");
        assertTrue(auth.checkToken(newToken));
        revoked.revoke(auth.extractJti(newToken),auth.extractExpiration(newToken));
        assertFalse(auth.checkToken(newToken));
    }

    @Test public void oldUnversionedTokensAreRejectedAtCutover() {
        AuthService legacy=new AuthService("session-fixture-secret-at-least-32-bytes");
        String unversioned=legacy.createToken("account-id");
        assertTrue(legacy.checkToken(unversioned));
        assertFalse(auth.checkToken(unversioned));
    }

    @Test public void unavailableUninitializedOrDifferentAccountCannotAuthenticateOrMintAToken() {
        String original=auth.createToken("account-id");
        for(AuthSession value:new AuthSession[]{session("another-id","active",1,true),
                session("account-id","active",1,false),null}) {
            current.set(value);
            assertFalse(auth.checkToken(original));
            assertThrows(IllegalStateException.class,()->auth.createToken("account-id"));
        }
        ReflectionTestUtils.setField(auth,"sessionPolicy",(AuthSessionPolicy)id->{throw new IllegalStateException("unreachable");});
        assertFalse(auth.checkToken(original));
    }

    @Test public void aLoggedOutTokenCannotReviveAfterItsRevocationRecordExpires() throws Exception {
        String secret = "session-fixture-secret-at-least-32-bytes";
        Instant expired = Instant.now().minusSeconds(1);
        String jti = "logged-out-session";
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), new JWTClaimsSet.Builder()
                .subject("account-id").claim("openId", "account-id").claim("tokenVersion", 1L)
                .jwtID(jti).issueTime(Date.from(expired.minusSeconds(60)))
                .expirationTime(Date.from(expired)).build());
        jwt.sign(new MACSigner(JwtTokenUtils.buildSigningKey(secret)));
        revoked.revoke(jti, expired.toEpochMilli());
        assertFalse(revoked.isRevoked(jti), "The revocation record has reached the original token expiry");
        assertFalse(auth.checkToken(jwt.serialize()), "An active account must not revive its logged-out expired token");
    }

    private static AuthSession session(String id,String status,long version,boolean initialized) {
        return new AuthSession(id,"login-name",status,Set.of("USER"),version,initialized);
    }
}
