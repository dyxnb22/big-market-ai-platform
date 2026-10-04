package com.dyx.market.domain.auth.service;

import java.util.Set;

/** Authoritative account state; roles and version are read again for every authenticated request. */
public record AuthSession(String userId, String loginName, String status, Set<String> roles,
                          long sessionVersion, boolean initialized) {
    public AuthSession {
        roles = roles == null ? Set.of() : Set.copyOf(roles);
    }
    public boolean active() { return initialized && "active".equals(status); }
    public boolean hasRole(String role) { return roles.contains(role); }
}
