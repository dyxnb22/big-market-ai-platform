package com.dyx.market.domain.credit.model.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/** 新奖励授予的操作身份；成功交易仍使用原 outBusinessNo。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CreditGrantCommand {
    private String operationId;
    private String inputHash;
    /** 达到此持有量时拒绝本次授予；null 表示不使用签到门槛。 */
    private BigDecimal eligibleHoldingBelow;
}
