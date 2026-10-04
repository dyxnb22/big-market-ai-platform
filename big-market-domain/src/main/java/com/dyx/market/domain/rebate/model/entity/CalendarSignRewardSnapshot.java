package com.dyx.market.domain.rebate.model.entity;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;

/** 已接受的积分金额和可选 SKU；日期与成功业务键继续使用原签到命名空间。 */
@Data
@Builder
public class CalendarSignRewardSnapshot {
    private String userId;
    private String day;
    private BigDecimal credit;
    private Long quotaSku;
}
