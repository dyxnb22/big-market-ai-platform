package com.dyx.market.domain.auth.service;

import org.junit.jupiter.api.Test;

import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class AdminAccessServiceTest {

    private final IAuthService auth = mock(IAuthService.class);
    private final AdminAccessService access = new AdminAccessService(auth, "operator-fixture-token");

    @Test public void bootstrapTokenHasItsOwnAuditIdentity() {
        assertEquals("admin-token", access.authenticatedOperator("operator-fixture-token", null));
        assertFalse(access.hasAdminAccess("wrong-token", null));
        verifyNoInteractions(auth);
    }

    @Test public void adminNameDoesNotGrantAccessWithoutItsCurrentRole() {
        when(auth.authenticatedSession("Bearer fixture")).thenReturn(session("admin", "USER"));
        assertNull(access.authenticatedOperator(null, "Bearer fixture"));
        verify(auth).authenticatedSession("Bearer fixture");
    }

    @Test public void operatorAndAdminRolesAuthorizeTheirCanonicalIdentity() {
        when(auth.authenticatedSession("operator")).thenReturn(session("canonical-operator", "OPERATOR"));
        when(auth.authenticatedSession("admin")).thenReturn(session("canonical-admin", "ADMIN"));
        assertEquals("canonical-operator", access.authenticatedOperator(null, "operator"));
        assertEquals("canonical-admin", access.authenticatedOperator(null, "admin"));
    }

    @Test public void withdrawnOrUnavailableSessionsAreDenied() {
        when(auth.authenticatedSession("fixture")).thenReturn(session("canonical-admin", "ADMIN"), null);
        assertTrue(access.hasAdminAccess(null, "fixture"));
        assertFalse(access.hasAdminAccess(null, "fixture"));
    }

    private static AuthSession session(String id, String role) {
        return new AuthSession(id, "login", "active", Set.of(role), 1, true);
    }
}
