package com.dyx.market.domain.reward.port;

import com.dyx.market.domain.reward.model.RewardGrantMessage;

/** 与领取单进入派发状态的本地事务共同追加 Outbox，既有 message-job 负责投递。 */
public interface IRewardGrantOutboxPort {
    void append(RewardGrantMessage message);
}
