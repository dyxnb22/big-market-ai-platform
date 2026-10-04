package com.dyx.market.auth.user;

import com.dyx.market.domain.auth.service.AuthSession;
import com.dyx.market.domain.auth.service.AuthSessionPolicy;
import com.dyx.market.types.enums.ResponseCode;
import com.dyx.market.types.exception.AppException;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Auth-owned identity and policy. A single statement reads account and roles together. */
@Primary
@Repository
public class JdbcAuthUserRepository implements AuthUserRepository, AuthSessionPolicy {
    private static final Set<String> ROLES = Set.of("USER", "REVIEWER", "OPERATOR", "ADMIN");
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    @org.springframework.beans.factory.annotation.Value("${platform.growth.storage-enabled:false}") private boolean growthStorage;

    public JdbcAuthUserRepository(JdbcTemplate jdbc, org.springframework.transaction.PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(manager);
    }

    @Override public Optional<AuthUser> findByUserId(String userId) { return credentials("user_id", userId); }
    @Override public Optional<AuthUser> findByLoginName(String loginName) { return credentials("login_name", loginName); }

    private Optional<AuthUser> credentials(String column, String value) {
        return jdbc.query("SELECT user_id,password_hash,status,login_name,token_version FROM auth_user WHERE " + column + "=?",
                (rs,n) -> new AuthUser(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getLong(5)), value).stream().findFirst();
    }

    @Override public Optional<AuthSession> find(String userId) { return session(userId); }
    @Override public Optional<AuthSession> session(String userId) {
        return jdbc.query("""
                SELECT u.user_id,u.login_name,u.status,u.token_version,u.roles_initialized,r.role
                FROM auth_user u LEFT JOIN auth_user_role r ON r.user_id=u.user_id WHERE u.user_id=?
                """, rs -> {
            if (!rs.next()) return Optional.<AuthSession>empty();
            String id=rs.getString(1), name=rs.getString(2), status=rs.getString(3);
            long version=rs.getLong(4); boolean initialized=rs.getBoolean(5);
            var roles=new java.util.HashSet<String>();
            do { if (rs.getString(6)!=null) roles.add(rs.getString(6)); } while(rs.next());
            return Optional.of(new AuthSession(id,name,status,roles,version,initialized));
        }, userId);
    }

    @Override public void ensureSeed(String userId, String hash) {
        try {
            jdbc.update("INSERT INTO auth_user (user_id,login_name,password_hash,status,token_version,roles_initialized) VALUES (?,?,?,'active',1,false)",
                    userId,userId,hash);
        } catch (DuplicateKeyException ignored) { /* Existing credentials and access are authoritative. */ }
    }

    @Override public void initializeRoles(Set<String> administrators) {
        transactions.executeWithoutResult(tx -> {
            lockPolicy();
            List<String> users=jdbc.query("SELECT user_id FROM auth_user WHERE roles_initialized=false ORDER BY user_id FOR UPDATE",
                    (rs,n)->rs.getString(1));
            for (String id:users) {
                jdbc.update("DELETE FROM auth_user_role WHERE user_id=?",id);
                jdbc.update("INSERT INTO auth_user_role (user_id,role) VALUES (?,'USER')",id);
                if (administrators.contains(id)) jdbc.update("INSERT INTO auth_user_role (user_id,role) VALUES (?,'ADMIN')",id);
                jdbc.update("UPDATE auth_user SET roles_initialized=true WHERE user_id=?",id);
            }
        });
    }

    @Override public AuthSession register(String loginName,String hash) {
        return register(loginName,hash,null);
    }
    @Override public AuthSession register(String loginName,String hash,String attribution) {
        return transactions.execute(tx -> {
            String id=UUID.randomUUID().toString().replace("-", "");
            try {
                jdbc.update("INSERT INTO auth_user (user_id,login_name,password_hash,status,token_version,roles_initialized) VALUES (?,?,?,'active',1,true)",
                        id,loginName,hash);
            } catch (DuplicateKeyException e) { throw new AppException(ResponseCode.INDEX_DUP.getCode(),"登录名已存在"); }
            jdbc.update("INSERT INTO auth_user_role (user_id,role) VALUES (?,'USER')",id);
            if(growthStorage) jdbc.update("INSERT INTO auth_registration_fact (user_id,registered_at,requested_source) VALUES (?,?,?)",id,System.currentTimeMillis(),attribution);
            return session(id).orElseThrow();
        });
    }

    @Override public AuthSession updateAccess(String operator,String userId,String status,Set<String> roles,long expectedVersion,long operatorVersion) {
        if (!("active".equals(status)||"disabled".equals(status)) || roles==null || roles.isEmpty()
                || !ROLES.containsAll(roles) || expectedVersion<1) throw invalid("账号状态或角色非法");
        return transactions.execute(tx -> {
            lockPolicy();
            jdbc.query("SELECT user_id FROM auth_user WHERE user_id IN (?,?) ORDER BY user_id FOR UPDATE",(rs,n)->rs.getString(1),operator,userId);
            AuthSession actor=session(operator).orElseThrow(()->invalid("操作者不存在"));
            if(actor.sessionVersion()!=operatorVersion) throw new AppException(ResponseCode.Login.TOKEN_ERROR.getCode(),"管理员会话已变化，请重新登录");
            if (!actor.active()||!actor.hasRole("ADMIN")) throw new AppException(ResponseCode.APP_TOKEN_ERROR.getCode(),"需要当前管理员角色");
            AuthSession current=session(userId).orElseThrow(()->invalid("账号不存在"));
            if (!userId.equals(current.userId())) throw invalid("请使用规范用户编号");
            if (current.sessionVersion()!=expectedVersion) throw new AppException(ResponseCode.INDEX_DUP.getCode(),"账号版本已变化，请刷新后再修改");
            if (status.equals(current.status())&&roles.equals(current.roles())) return current;
            if (current.active()&&current.hasRole("ADMIN")&&(!"active".equals(status)||!roles.contains("ADMIN"))) {
                // Current locking read under the central policy lock, not a stale RR count.
                var admins=jdbc.query("SELECT u.user_id FROM auth_user u JOIN auth_user_role r ON u.user_id=r.user_id WHERE u.status='active' AND u.roles_initialized=true AND r.role='ADMIN' FOR UPDATE",
                        (rs,n)->rs.getString(1));
                if (admins.size()<=1) throw invalid("不能移除最后一个启用的管理员");
            }
            if (jdbc.update("UPDATE auth_user SET status=?,token_version=token_version+1 WHERE user_id=? AND token_version=?",
                    status,userId,expectedVersion)!=1) throw new AppException(ResponseCode.INDEX_DUP.getCode(),"账号版本已变化，请刷新后再修改");
            jdbc.update("DELETE FROM auth_user_role WHERE user_id=?",userId);
            for(String role:roles) jdbc.update("INSERT INTO auth_user_role (user_id,role) VALUES (?,?)",userId,role);
            return session(userId).orElseThrow();
        });
    }

    private void lockPolicy() {
        if (jdbc.query("SELECT id FROM auth_identity_lock WHERE id=1 FOR UPDATE",(rs,n)->rs.getInt(1)).size()!=1)
            throw new IllegalStateException("Auth identity policy lock is not initialized");
    }
    private static AppException invalid(String message) { return new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(),message); }
}
