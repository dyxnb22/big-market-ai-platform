package com.dyx.market.account.provider;

import com.dyx.market.account.application.AccountRewardGrantApplicationService;
import com.dyx.market.trigger.api.IAccountRewardGrantService;
import com.dyx.market.trigger.api.dto.CreditRewardGrantReceiptResponseDTO;
import com.dyx.market.trigger.api.dto.CreditRewardGrantRequestDTO;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.trigger.api.support.ApiResponses;
import org.apache.dubbo.config.annotation.DubboService;

@DubboService(version = "1.0")
public class AccountRewardGrantServiceRPC implements IAccountRewardGrantService {
    private final AccountRewardGrantApplicationService application;

    public AccountRewardGrantServiceRPC(AccountRewardGrantApplicationService application) {
        this.application = application;
    }

    @Override
    public Response<CreditRewardGrantReceiptResponseDTO> grant(CreditRewardGrantRequestDTO request) {
        return ApiResponses.execute(() -> application.grant(request));
    }

    @Override
    public Response<CreditRewardGrantReceiptResponseDTO> query(String userId, String operationId) {
        return ApiResponses.execute(() -> application.query(userId, operationId));
    }

    @Override
    public Response<CreditRewardGrantReceiptResponseDTO> cancel(CreditRewardGrantRequestDTO request) {
        return ApiResponses.execute(() -> application.cancel(request));
    }
}
