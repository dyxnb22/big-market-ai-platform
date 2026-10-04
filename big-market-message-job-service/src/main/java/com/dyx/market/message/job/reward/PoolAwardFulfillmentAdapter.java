package com.dyx.market.message.job.reward;

import com.dyx.market.domain.award.adapter.port.IBudgetAwardFulfillmentPort;
import com.dyx.market.trigger.api.IMarketActivityPoolService;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.types.enums.ResponseCode;
import org.apache.dubbo.config.annotation.DubboReference;
import org.springframework.stereotype.Component;

@Component
public class PoolAwardFulfillmentAdapter implements IBudgetAwardFulfillmentPort {
    @DubboReference(version = "1.0", check = false, injvm = false, retries = 0)
    private IMarketActivityPoolService market;
    @Override public void prepare(String userId, String orderId, Integer awardId) {
        Response<Boolean> response = market.preparePrize(userId, orderId, awardId);
        if (response == null || !ResponseCode.SUCCESS.getCode().equals(response.getCode()) || !Boolean.TRUE.equals(response.getData()))
            throw new IllegalStateException("Original pool prize handoff is not confirmed");
    }
}
