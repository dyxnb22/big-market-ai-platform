package com.dyx.market.domain.auth.service;

import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertTrue;

public class RedisTokenRevocationServiceTest {

    @Test
    void revocationDoesNotExpireBeforeTheTokensRemainingMilliseconds() {
        FakeRedisson client = new FakeRedisson();
        RedisTokenRevocationService service = new RedisTokenRevocationService(client);
        long tokenExpiresAt = System.currentTimeMillis() + 60_999;

        service.revoke("revoked-session", tokenExpiresAt);

        assertTrue(client.bucket.expiresAt >= tokenExpiresAt,
                "Rounding to seconds must not revive a token before its original expiry");
        assertTrue(service.isRevoked("revoked-session"));
    }

    public static class FakeRedisson {
        final FakeBucket bucket = new FakeBucket();

        public FakeBucket getBucket(String key) {
            return bucket;
        }
    }

    public static class FakeBucket {
        long expiresAt;

        public void set(Object value, long ttl, TimeUnit unit) {
            expiresAt = System.currentTimeMillis() + unit.toMillis(ttl);
        }

        public boolean isExists() {
            return System.currentTimeMillis() < expiresAt;
        }
    }
}
