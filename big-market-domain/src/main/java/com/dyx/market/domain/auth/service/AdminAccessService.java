package com.dyx.market.domain.auth.service;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 运营鉴权：独立静态令牌，或具有当前 ADMIN／OPERATOR 角色的会话。
 */
@Slf4j
@Service
public class AdminAccessService {

    @Value("${erp.admin.token:${app.admin.token:admin-dev-token}}")
    private String adminToken;

    private final IAuthService authService;

    @Autowired
    public AdminAccessService(IAuthService authService) {
        this.authService = authService;
    }

    /** 单元测试用：注入独立运营令牌。 */
    AdminAccessService(IAuthService authService, String adminToken) {
        this.authService = authService;
        this.adminToken = adminToken;
    }

    public boolean hasAdminAccess(String xAdminToken, String authorizationHeader) {
        return authenticatedOperator(xAdminToken, authorizationHeader) != null;
    }

    /** Returns an audit identity, never the admin token itself. */
    public String authenticatedOperator(String xAdminToken, String authorizationHeader) {
        if (StringUtils.isNotBlank(xAdminToken) && adminToken.equals(xAdminToken)) {
            return "admin-token";
        }
        if (StringUtils.isBlank(authorizationHeader)) {
            return null;
        }
        try {
            AuthSession session = authService.authenticatedSession(authorizationHeader);
            return session != null && session.active() && (session.hasRole("ADMIN") || session.hasRole("OPERATOR"))
                    ? session.userId() : null;
        } catch (Exception e) {
            log.warn("AdminAccessService JWT check failed: {}", e.getMessage());
            return null;
        }
    }

}
