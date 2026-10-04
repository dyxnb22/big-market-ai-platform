package com.dyx.market.domain.activity.adapter.port;

import com.dyx.market.domain.activity.application.ActivityDrawRequestEntity;
import com.dyx.market.domain.activity.model.entity.UserRaffleOrderEntity;
import com.dyx.market.domain.strategy.model.entity.RaffleAwardEntity;

/** Published pools fence admission and freeze prizes around the existing draw transaction. */
public interface IActivityPrizePoolPort {
    interface DrawLock extends AutoCloseable { @Override void close(); }
    boolean manages(Long activityId);
    void checkExchange(String userId, Long sku, String outBusinessNo);
    DrawLock lock(ActivityDrawRequestEntity request);
    /** Persist an admission and its original order ID before quota or stock effects. */
    UserRaffleOrderEntity begin(ActivityDrawRequestEntity request);
    boolean startPartake(UserRaffleOrderEntity order);
    void admit(UserRaffleOrderEntity order);
    void creationFailed(UserRaffleOrderEntity order, Exception cause);
    RaffleAwardEntity recordedPrize(UserRaffleOrderEntity order);
    RaffleAwardEntity freezePrize(UserRaffleOrderEntity order, RaffleAwardEntity prize);
    boolean awardPersisted(UserRaffleOrderEntity order);
    void complete(UserRaffleOrderEntity order);
    /** Fence the user order before releasing stock; inconclusive reads retain both. */
    void fail(UserRaffleOrderEntity order, RaffleAwardEntity prize);
}
