package com.dyx.market.admin.service.config;

import com.dyx.market.domain.auth.service.AuthSession;
import com.dyx.market.domain.auth.service.IAuthService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class AdminAuthInterceptorTest {
    private final IAuthService auth=mock(IAuthService.class);
    private final AdminAuthInterceptor interceptor=new AdminAuthInterceptor(auth);

    @Test public void invalidOrWithdrawnSessionReturnsUnauthorized() throws Exception {
        var response=new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(request(),response,new Object()));
        assertEquals(401,response.getStatus());
    }

    @Test public void operatorRoleDoesNotAuthorizePlatformConfiguration() throws Exception {
        when(auth.authenticatedSession("Bearer fixture")).thenReturn(session("OPERATOR"));
        var response=new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(request(),response,new Object()));
        assertEquals(403,response.getStatus());
        verify(auth,times(1)).authenticatedSession("Bearer fixture");
        verifyNoMoreInteractions(auth);
    }

    @Test public void currentAdminRoleUsesCanonicalIdentityWithOnePolicyRead() throws Exception {
        when(auth.authenticatedSession("Bearer fixture")).thenReturn(session("ADMIN"));
        var request=request();
        assertTrue(interceptor.preHandle(request,new MockHttpServletResponse(),new Object()));
        assertEquals("canonical-admin",request.getAttribute("userId"));
        verify(auth,times(1)).authenticatedSession("Bearer fixture");
        verifyNoMoreInteractions(auth);
    }

    private static MockHttpServletRequest request() {
        var request=new MockHttpServletRequest(); request.addHeader("Authorization","Bearer fixture"); return request;
    }
    private static AuthSession session(String role) {
        return new AuthSession("canonical-admin","login-admin","active",Set.of(role),3,true);
    }
}
