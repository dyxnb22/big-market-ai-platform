package com.dyx.market.domain.auth.service;

import java.util.Optional;

/** Auth owns the account query; other services use its authenticated internal HTTP contract. */
public interface AuthSessionPolicy {
    Optional<AuthSession> find(String userId);
}
