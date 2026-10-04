package com.dyx.market.trigger.api;

import com.dyx.market.trigger.api.dto.CreditRewardGrantRequestDTO;
import com.dyx.market.trigger.api.response.Response;

/** market 拥有奖励预算与领取结果；message-job 只读取接受快照并推动派发。 */
public interface IMarketRewardFulfillmentService {
    Response<CreditRewardGrantRequestDTO> prepareGrant(String userId, String claimId, String operationId);

    /** market 重新查账户凭据后确认，不接受消费者自行申报成功金额。 */
    Response<Boolean> confirm(String userId, String claimId, String operationId);

    /** message-job 的有界巡检；暂停新领取时仍可接续已接受的领取。 */
    Response<Integer> recover(int dbIndex, int limit);
}
