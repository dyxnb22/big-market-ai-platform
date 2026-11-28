package com.dyx.market.auth.user;

import com.dyx.market.auth.user.mapper.AuthUserMapper;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/** MyBatis adapter for the Auth-owned {@code big_market.auth_user} table. */
@Repository
public class MyBatisAuthUserRepository implements AuthUserRepository {

    private final AuthUserMapper authUserMapper;

    public MyBatisAuthUserRepository(AuthUserMapper authUserMapper) {
        this.authUserMapper = authUserMapper;
    }

    @Override
    public Optional<AuthUser> findByUserId(String userId) {
        return Optional.ofNullable(authUserMapper.findByUserId(userId));
    }

    @Override
    public void upsertSeed(String userId, String passwordHash) {
        authUserMapper.upsertSeed(userId, passwordHash);
    }
}
