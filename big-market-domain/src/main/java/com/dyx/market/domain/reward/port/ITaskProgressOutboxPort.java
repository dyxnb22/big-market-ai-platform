package com.dyx.market.domain.reward.port;

import com.dyx.market.domain.award.model.entity.UserAwardRecordEntity;

/** Append only, inside the award record / used-order transaction on the user's shard. */
public interface ITaskProgressOutboxPort {
    void appendRaffleCompleted(UserAwardRecordEntity award);
}
