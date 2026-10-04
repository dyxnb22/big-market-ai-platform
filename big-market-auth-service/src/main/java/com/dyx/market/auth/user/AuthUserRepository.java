package com.dyx.market.auth.user;

import java.util.Optional;
import java.util.Set;
import com.dyx.market.domain.auth.service.AuthSession;

/** Auth-owned persistence seam for login credentials and local demo account seeds. */
public interface AuthUserRepository {

    Optional<AuthUser> findByUserId(String userId);

    /** 只初始化缺失账号；重启不得覆盖已轮换密码或重新激活禁用账号。 */
    void ensureSeed(String userId, String passwordHash);

    default Optional<AuthUser> findByLoginName(String loginName) { return findByUserId(loginName); }
    default Optional<AuthSession> session(String userId) { return Optional.empty(); }
    default void initializeRoles(Set<String> administrators) { }
    default AuthSession register(String loginName, String passwordHash) { throw new UnsupportedOperationException(); }
    default AuthSession register(String loginName,String passwordHash,String attribution){return register(loginName,passwordHash);}
    default AuthSession updateAccess(String operator, String userId, String status, Set<String> roles, long expectedVersion, long operatorVersion) {
        throw new UnsupportedOperationException();
    }
}
