package com.dyx.market.trigger.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.math.BigDecimal;

/** 内部奖励授予合同；操作编号与最终成功业务来源分开。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CreditRewardGrantRequestDTO implements Serializable {
    private String userId;
    private String operationId;
    private String outBusinessNo;
    private BigDecimal amount;
    /** REBATE、TASK_REWARD 或 AWARD（有限奖池），未指定时使用 REBATE。 */
    private String tradeName;
    private BigDecimal eligibleHoldingBelow;
}
