package com.dyx.market.market.reward;

import com.dyx.market.trigger.adapter.ICalendarSignExtension;
import com.dyx.market.trigger.api.dto.SignInResponseDTO;
import org.springframework.stereotype.Component;

@Component
public class CalendarSignExtension implements ICalendarSignExtension {
    private final CalendarSignRewardApplicationService application;
    public CalendarSignExtension(CalendarSignRewardApplicationService application) { this.application = application; }
    @Override
    public boolean enabled() { return application.randomMode(); }
    @Override
    public SignInResponseDTO sign(String userId) { return application.claim(userId); }
    @Override
    public boolean isSignedToday(String userId) { return Boolean.TRUE.equals(application.status(userId).getSignedToday()); }
}
