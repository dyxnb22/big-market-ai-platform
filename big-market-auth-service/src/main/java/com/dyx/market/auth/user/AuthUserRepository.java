package com.dyx.market.auth.user;

import java.util.Optional;

/** Auth-owned persistence seam for login credentials and local demo account seeds. */
public interface AuthUserRepository {

    Optional<AuthUser> findByUserId(String userId);

    void upsertSeed(String userId, String passwordHash);
}
