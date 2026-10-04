package com.dyx.market.trigger.api;

import com.dyx.market.trigger.api.dto.CreditRewardGrantReceiptResponseDTO;
import com.dyx.market.trigger.api.dto.CreditRewardGrantRequestDTO;
import com.dyx.market.trigger.api.response.Response;

/**
 * 新奖励账户合同。调用方核对 data.state 与输入摘要，外层 0000 仅表示处理有确定结果。
 * 超时先查询；NOT_FOUND 不能作为永久无效证明，取消须建立同编号拒绝凭据。
 */
public interface IAccountRewardGrantService {
    Response<CreditRewardGrantReceiptResponseDTO> grant(CreditRewardGrantRequestDTO request);

    Response<CreditRewardGrantReceiptResponseDTO> query(String userId, String operationId);

    Response<CreditRewardGrantReceiptResponseDTO> cancel(CreditRewardGrantRequestDTO originalRequest);
}
