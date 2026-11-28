package com.dyx.market.auth.user.mapper;

import com.dyx.market.auth.user.AuthUser;
import org.apache.ibatis.annotations.Param;

/** MyBatis mapper for the Auth-owned {@code auth_user} table. */
public interface AuthUserMapper {

    AuthUser findByUserId(@Param("userId") String userId);

    int upsertSeed(@Param("userId") String userId,
                   @Param("passwordHash") String passwordHash);
}
