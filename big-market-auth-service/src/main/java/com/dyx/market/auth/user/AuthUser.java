package com.dyx.market.auth.user;

/** Credentials needed by the login use case; never returned from an HTTP endpoint. */
public record AuthUser(String userId, String passwordHash, String status, String loginName, long sessionVersion) {

    public AuthUser(String userId, String passwordHash, String status) {
        this(userId, passwordHash, status, userId, 1);
    }

    public boolean isActive() {
        return "active".equalsIgnoreCase(status);
    }
}
