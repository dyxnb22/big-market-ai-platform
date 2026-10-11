package com.dyx.market.domain.auth.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * JWT 签发与校验；会话须匹配当前账号状态和版本，角色以 Auth 当前记录为准。
 */
@Slf4j
@Service
public class AuthService extends AbstractAuthService {

    private static final long TOKEN_TTL_MILLIS = 24 * 60 * 60 * 1000L;

    /** 兼容旧启动器；微服务场景由 TokenRevocationConfig 注入。 */
    @Autowired(required = false)
    private ITokenRevocationService tokenRevocationService;

    @Autowired(required = false)
    private AuthSessionPolicy sessionPolicy;
    @Value("${app.auth.session-check-enabled:true}")
    private boolean sessionCheckEnabled;

    public AuthService(@Value("${app.jwt.secret:change-me-in-dev-only}") String jwtSecret) {
        super(jwtSecret);
    }

    @Override
    public String createToken(String openid) {
        java.util.Map<String, Object> claims = new java.util.HashMap<>();
        claims.put("openId", openid);
        if (sessionCheckEnabled) {
            AuthSession session = sessionPolicy == null ? null : sessionPolicy.find(openid).orElse(null);
            if (session == null || !session.active() || !openid.equals(session.userId()) || session.sessionVersion() < 1)
                throw new IllegalStateException("Account session is not active");
            claims.put("tokenVersion", session.sessionVersion());
        }
        return encode(openid, TOKEN_TTL_MILLIS, claims);
    }

    @Override
    public boolean checkToken(String token) {
        return authenticatedSession(token) != null;
    }

    @Override
    public AuthSession authenticatedSession(String token) {
        try {
            Map<String, Object> claims = decode(token);
            String userId = (String) claims.get("openId");
            if (userId == null || userId.isBlank() || (claims.get("jti") == null || claims.get("jti").toString().isBlank())
                    || claims.get("exp") == null) return null;
            if (tokenRevocationService != null && tokenRevocationService.isRevoked(String.valueOf(claims.get("jti")))) return null;
            if (!sessionCheckEnabled) return new AuthSession(userId, userId, "active", java.util.Set.of(), 0, true);
            Number version = claims.get("tokenVersion") instanceof Number number ? number : null;
            if (version == null || version.longValue() < 1 || version.doubleValue() != version.longValue()
                    || sessionPolicy == null) return null;
            AuthSession session = sessionPolicy.find(userId).orElse(null);
            return session != null && session.active() && userId.equals(session.userId())
                    && version.longValue() == session.sessionVersion() ? session : null;
        } catch (Exception e) { return null; }
    }

    @Override
    public String openid(String token) {
        Map<String, Object> claims = decode(token);
        return String.valueOf(claims.get("openId"));
    }

    @Override
    public String extractJti(String token) {
        return extractJtiFromToken(token);
    }

    @Override
    public long extractExpiration(String token) {
        return extractExpirationFromToken(token);
    }
}
