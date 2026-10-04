package com.dyx.market.trigger.adapter;

import com.dyx.market.trigger.api.dto.SignInResponseDTO;

/** market launcher 提供可选的新签到机制；选择后原 HTTP/RPC 入口也进入同一合同。 */
public interface ICalendarSignExtension {
    boolean enabled();
    SignInResponseDTO sign(String userId);
    boolean isSignedToday(String userId);
}
