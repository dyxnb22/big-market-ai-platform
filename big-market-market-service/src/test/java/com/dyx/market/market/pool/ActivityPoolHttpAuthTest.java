package com.dyx.market.market.pool;

import com.dyx.market.domain.auth.service.AdminAccessService;
import com.dyx.market.market.config.OperationalAuthInterceptor;
import com.dyx.market.trigger.support.AuthenticatedUserSupport;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

public class ActivityPoolHttpAuthTest {
    @Test public void mutationsRejectUnauthenticatedOperatorsBeforeOwnerCodeRuns() throws Exception {
        var app = mock(ActivityPoolApplicationService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new ActivityPoolController(app, mock(AuthenticatedUserSupport.class)))
                .addPlaceholderValue("app.config.api-version", "v1").addPlaceholderValue("app.config.cross-origin", "*")
                .addInterceptors(new OperationalAuthInterceptor(mock(AdminAccessService.class))).build();
        mvc.perform(post("/api/v1/raffle/erp/activity-pools/900000001/publish"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("0008"));
        verifyNoInteractions(app);
    }
    @Test public void publicationUsesVerifiedOperatorIdentityForTheAudit() throws Exception {
        var app = mock(ActivityPoolApplicationService.class); var access = mock(AdminAccessService.class);
        when(access.authenticatedOperator(null, "Bearer fixture")).thenReturn("admin");
        var mvc = MockMvcBuilders.standaloneSetup(new ActivityPoolController(app, mock(AuthenticatedUserSupport.class)))
                .addPlaceholderValue("app.config.api-version", "v1").addPlaceholderValue("app.config.cross-origin", "*")
                .addInterceptors(new OperationalAuthInterceptor(access)).build();
        mvc.perform(post("/api/v1/raffle/erp/activity-pools/900000001/publish").header("Authorization", "Bearer fixture"))
                .andExpect(jsonPath("$.code").value("0000"));
        verify(app).publish(900000001L, "admin");
    }
}
