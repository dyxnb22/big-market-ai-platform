package com.dyx.market.domain.auth.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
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

    private static AuthSession session(String id,String status,long version,boolean initialized) {
        return new AuthSession(id,"login-name",status,Set.of("USER"),version,initialized);
    }
}
