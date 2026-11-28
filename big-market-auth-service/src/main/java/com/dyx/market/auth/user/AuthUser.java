package com.dyx.market.auth.user;

/** Credentials needed by the login use case; never returned from an HTTP endpoint. */
public record AuthUser(String userId, String passwordHash, String status) {

    public boolean isActive() {
        return "active".equalsIgnoreCase(status);
    }
}
