package com.dyx.market.trigger.api;

import com.dyx.market.trigger.api.response.Response;

/** message-job delegates pool facts and recovery to their market owner. */
public interface IMarketActivityPoolService {
    Response<Boolean> preparePrize(String userId, String orderId, Integer awardId);
    Response<Integer> recover(int limit);
}
