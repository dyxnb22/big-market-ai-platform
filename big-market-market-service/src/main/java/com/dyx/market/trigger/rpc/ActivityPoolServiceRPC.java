package com.dyx.market.trigger.rpc;

import com.dyx.market.market.pool.ActivityPoolApplicationService;
import com.dyx.market.trigger.api.IMarketActivityPoolService;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.trigger.api.support.ApiResponses;
import org.apache.dubbo.config.annotation.DubboService;

@DubboService(version = "1.0")
public class ActivityPoolServiceRPC implements IMarketActivityPoolService {
    private final ActivityPoolApplicationService application;
    public ActivityPoolServiceRPC(ActivityPoolApplicationService application) { this.application = application; }
    @Override public Response<Boolean> preparePrize(String userId, String orderId, Integer awardId) {
        return ApiResponses.execute(() -> { application.preparePrize(userId, orderId, awardId); return true; });
    }
    @Override public Response<Integer> recover(int limit) { return ApiResponses.execute(() -> application.recover(limit)); }
}
