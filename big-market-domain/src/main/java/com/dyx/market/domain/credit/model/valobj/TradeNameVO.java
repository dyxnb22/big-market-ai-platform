package com.dyx.market.domain.credit.model.valobj;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * @author Fuzhengwei bugstack.cn @小傅哥
 * @description 交易名称枚举值
 * @create 2024-06-01 09:04
 */
@Getter
@AllArgsConstructor
public enum TradeNameVO {

    REBATE("行为返利"),
    TASK_REWARD("任务奖励"),
    CONVERT_SKU("兑换抽奖"),
    /** 由奖品积分 Outbox 轮询任务发放的积分。 */
    AWARD_CREDIT("奖品积分发放"),
    OPENAI_PAY("AI对话消耗"),
    RESOURCE_PACKAGE("模型资源包兑换"),

    ;

    private final String name;

}
