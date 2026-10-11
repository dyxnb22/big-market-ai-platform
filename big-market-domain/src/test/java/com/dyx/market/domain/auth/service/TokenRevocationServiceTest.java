package com.dyx.market.domain.auth.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * InMemoryTokenRevocationService 单元测试，校验 Token 吊销的基本生命周期。
 */
public class TokenRevocationServiceTest {

    @Test
    public void testRevokeAndIsRevoked() {
        ITokenRevocationService svc = new InMemoryTokenRevocationService();

        String jti1 = "test-jti-001";
        String jti2 = "test-jti-002";
        long futureExpiry = System.currentTimeMillis() + 60_000L;

        assertFalse(svc.isRevoked(jti1), "jti should not be revoked initially");

        svc.revoke(jti1, futureExpiry);
        assertTrue(svc.isRevoked(jti1), "jti should be revoked after revoke()");
        assertFalse(svc.isRevoked(jti2), "other jti should not be affected");
        assertEquals(1, svc.size(), "size should be 1");
    }

    @Test
    public void testIdempotentRevoke() {
        ITokenRevocationService svc = new InMemoryTokenRevocationService();

        String jti = "test-jti-idempotent";
        long futureExpiry = System.currentTimeMillis() + 60_000L;

        svc.revoke(jti, futureExpiry);
        svc.revoke(jti, futureExpiry);
        assertTrue(svc.isRevoked(jti), "jti should still be revoked after duplicate revoke()");
    }

    @Test
    public void testExpiredTokenNotRevoked() {
        ITokenRevocationService svc = new InMemoryTokenRevocationService();

        String jti = "test-jti-expired";
        long pastExpiry = System.currentTimeMillis() - 1_000L;

        svc.revoke(jti, pastExpiry);
        assertFalse(svc.isRevoked(jti), "expired token should not be considered revoked");
    }

    @Test
    public void testMultipleRevocations() {
        ITokenRevocationService svc = new InMemoryTokenRevocationService();

        long future = System.currentTimeMillis() + 60_000L;
        for (int i = 0; i < 10; i++) {
            svc.revoke("jti-" + i, future);
        }

        assertEquals(10, svc.size(), "size should be 10");
        for (int i = 0; i < 10; i++) {
            assertTrue(svc.isRevoked("jti-" + i), "jti-" + i + " should be revoked");
        }
    }

    @Test
    public void testSizeDecreasesAfterExpiry() {
        ITokenRevocationService svc = new InMemoryTokenRevocationService();

        String jti = "test-jti-size-decrease";
        long pastExpiry = System.currentTimeMillis() - 1_000L;

        svc.revoke(jti, pastExpiry);
        svc.isRevoked(jti); // 访问时触发过期条目淘汰。
        assertEquals(0, svc.size(), "size should be 0 after expired entry evicted");
    }
}
