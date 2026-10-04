package com.dyx.market.domain.reward.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 消费者按稳定操作号向 market 读取已接受的授予内容，不从消息任意指定金额。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RewardGrantMessage {
    public static final String TOPIC = "reward_grant";
    private String userId;
    private String claimId;
    private String operationId;
}
