package com.dyx.market.trigger.rpc;

import com.dyx.market.market.reward.RewardApplicationService;
import com.dyx.market.trigger.api.IMarketRewardFulfillmentService;
import com.dyx.market.trigger.api.dto.CreditRewardGrantRequestDTO;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.trigger.api.support.ApiResponses;
import org.apache.dubbo.config.annotation.DubboService;

/** 此实现只编译进 market launcher；保持既有 Dubbo provider 扫描边界。 */
@DubboService(version = "1.0")
public class RewardFulfillmentServiceRPC implements IMarketRewardFulfillmentService {
    private final RewardApplicationService application;

    public RewardFulfillmentServiceRPC(RewardApplicationService application) {
        this.application = application;
    }

    @Override
    public Response<CreditRewardGrantRequestDTO> prepareGrant(String userId, String claimId, String operationId) {
        return ApiResponses.execute(() -> application.prepareGrant(userId, claimId, operationId));
    }

    @Override
    public Response<Boolean> confirm(String userId, String claimId, String operationId) {
        return ApiResponses.execute(() -> application.confirm(userId, claimId, operationId));
    }

    @Override
    public Response<Integer> recover(int dbIndex, int limit) {
        return ApiResponses.execute(() -> application.recover(dbIndex, limit));
    }
}
