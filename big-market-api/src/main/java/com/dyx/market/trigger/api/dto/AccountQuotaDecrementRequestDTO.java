package com.dyx.market.trigger.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 延迟扣减额度 RPC 请求对象。
 *
 * <p>账户 Provider 按原抽奖订单号返回幂等扣减结果；市场参与流程已接入。
 * 原号取消后不能重新扣减，UNKNOWN 沿原号查询或对账。</p>
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class AccountQuotaDecrementRequestDTO implements Serializable {

    /** 用户 ID */
    private String userId;

    /** 活动 ID */
    private Long activityId;

    /** 幂等键，与抽奖订单的 outBusinessNo 一致 */
    private String outBusinessNo;

}
