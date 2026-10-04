package com.dyx.market.market.pool;

import com.dyx.market.domain.activity.adapter.port.IActivityPrizePoolPort;
import com.dyx.market.domain.activity.adapter.port.IActivityAccountPort;
import com.dyx.market.domain.activity.adapter.repository.IActivityRepository;
import com.dyx.market.domain.activity.application.ActivityDrawRequestEntity;
import com.dyx.market.domain.activity.model.entity.UserRaffleOrderEntity;
import com.dyx.market.domain.strategy.model.entity.RaffleAwardEntity;
import com.dyx.market.domain.strategy.repository.IStrategyRepository;
import com.dyx.market.market.reward.RewardClaim;
import com.dyx.market.market.reward.RewardRepository;
import com.dyx.market.types.enums.ResponseCode;
import com.dyx.market.types.exception.AppException;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.TimeUnit;

import static com.dyx.market.market.pool.ActivityPoolRules.invalid;

/** User/activity serialization complements SQL admission, operation and stock ledgers. */
@Component
public class ActivityPoolDrawAdapter implements IActivityPrizePoolPort {
    private final ActivityPoolRepository repository;
    private final RewardRepository rewards;
    private final IActivityAccountPort accounts;
    private final IStrategyRepository stocks;
    private final RedissonClient redis;
    private final IActivityRepository activities;
    @Value("${rewards.pools.storage-enabled:false}") private boolean storageEnabled;
    @Value("${rewards.storage-enabled:false}") private boolean rewardStorageEnabled;
    @Value("${rewards.pools.enabled:false}") private boolean admissionsEnabled;

    public ActivityPoolDrawAdapter(ActivityPoolRepository repository, RewardRepository rewards,
                                   IActivityAccountPort accounts, IStrategyRepository stocks, RedissonClient redis, IActivityRepository activities) {
        this.repository = repository; this.rewards = rewards; this.accounts = accounts;
        this.stocks = stocks; this.redis = redis; this.activities = activities;
    }
    @Override public boolean manages(Long activityId) {
        return activityId != null && activityId >= ActivityPoolRules.FIRST_ID && activityId <= ActivityPoolRules.LAST_ID;
    }
    @Override public void checkExchange(String userId, Long sku, String outBusinessNo) {
        if (sku == null || !manages(sku)) return;
        requireStorage();
        if (activities.queryQuotaOrderByOutBusinessNo(userId, outBusinessNo) != null) return;
        if (!admissionsEnabled) throw invalid("限时活动暂停新的积分兑换");
        ActivityPool pool = repository.bySku(sku);
        if (pool == null) throw invalid("限时活动商品不存在");
        repository.checkAdmission(pool, userId);
    }
    @Override public DrawLock lock(ActivityDrawRequestEntity request) {
        requireStorage();
        if (request.getUserId() == null || request.getUserId().isBlank() || request.getUserId().length() > 32
                || request.getRequestId() == null || !request.getRequestId().matches("[A-Za-z0-9_-]{1,64}"))
            throw invalid("限时活动需要有效用户和固定请求编号");
        RLock lock = redis.getLock("pool:draw:" + request.getActivityId() + ":" + request.getUserId());
        try {
            if (!lock.tryLock(0, TimeUnit.SECONDS)) throw unknown("原活动请求正在处理，请稍后按原编号查询");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unknown("活动请求尚未取得执行权");
        }
        return () -> { if (lock.isHeldByCurrentThread()) lock.unlock(); };
    }
    @Override public UserRaffleOrderEntity begin(ActivityDrawRequestEntity request) {
        ActivityPool.Ticket ticket = repository.byRequest(request.getUserId(), request.getActivityId(), request.getRequestId());
        if (ticket == null) {
            if (!admissionsEnabled) throw invalid("限时活动暂未开放新参与");
            ticket = repository.begin(request.getUserId(), request.getActivityId(), request.getRequestId());
        }
        UserRaffleOrderEntity order = ActivityPoolRepository.order(ticket);
        order.setActivityName(repository.find(ticket.activityId()).title());
        return order;
    }
    @Override public boolean startPartake(UserRaffleOrderEntity order) {
        ActivityPool.Ticket ticket = ticket(order);
        if ("FAILED".equals(ticket.state())) throw invalid("原活动请求未产生奖励；请查询已返还的参与次数");
        if ("FAILING".equals(ticket.state())) {
            fail(order, ActivityPoolRepository.rafflePrize(ticket));
            throw invalid("原活动请求名额不足，正在确认次数返还");
        }
        return repository.startPartake(ticket);
    }
    @Override public void admit(UserRaffleOrderEntity order) {
        ActivityPool.Ticket ticket = ticket(order);
        if (!"CREATING".equals(ticket.state())) return;
        if (!"create".equals(repository.orderState(order.getUserId(), order.getOrderId()))
                || repository.quotaRollbackRecorded(ticket))
            throw unknown("参与次数结果待确认；保留原订单，不再次扣减次数");
        repository.admitted(ticket);
    }
    @Override public void creationFailed(UserRaffleOrderEntity order, Exception cause) {
        // Only these replies prove no quota effect. Exceptions and transport failures are UNKNOWN.
        if (cause instanceof AppException app && List.of(ResponseCode.ACCOUNT_QUOTA_ERROR.getCode(),
                ResponseCode.ACCOUNT_MONTH_QUOTA_ERROR.getCode(), ResponseCode.ACCOUNT_DAY_QUOTA_ERROR.getCode()).contains(app.getCode())
                && repository.orderState(order.getUserId(), order.getOrderId()) == null)
            repository.creationRejected(ticket(order));
    }
    @Override public RaffleAwardEntity recordedPrize(UserRaffleOrderEntity order) {
        return ActivityPoolRepository.rafflePrize(ticket(order));
    }
    @Override public RaffleAwardEntity freezePrize(UserRaffleOrderEntity order, RaffleAwardEntity prize) {
        return repository.freeze(order, prize);
    }
    @Override public boolean awardPersisted(UserRaffleOrderEntity order) {
        return repository.awardPersisted(ticket(order));
    }
    @Override public void complete(UserRaffleOrderEntity order) {
        ActivityPool.Ticket ticket = ticket(order);
        if (!repository.awardPersisted(ticket)) throw unknown("中奖记录结果尚未确认，保留原奖品和次数");
        RaffleAwardEntity prize = ActivityPoolRepository.rafflePrize(ticket);
        stocks.confirmAwardStockReservation(prize.getStockReservation());
        repository.stored(ticket);
        ticket = ticket(order);
        RewardClaim claim = rewards.createPoolPrize(repository.find(ticket.activityId()), ticket);
        if ("prepared".equals(claim.getState()) && rewards.reserve(claim)) rewards.stageDispatch(claim);
    }
    @Override public void fail(UserRaffleOrderEntity order, RaffleAwardEntity prize) {
        ActivityPool.Ticket ticket = ticket(order);
        if (repository.awardPersisted(ticket)) { complete(order); return; }
        repository.failing(ticket);
        if ("failed".equals(repository.orderState(order.getUserId(), order.getOrderId())))
            accounts.rollbackQuota(order.getUserId(), order.getActivityId(), order.getOrderId());
        else accounts.compensatePartakeOrder(order.getUserId(), order.getActivityId(), order.getOrderId(), order.getOrderTime());
        if (!"failed".equals(repository.orderState(order.getUserId(), order.getOrderId())))
            throw unknown("原抽奖订单尚未封闭，不能释放奖品库存");
        if (prize != null) stocks.releaseAwardStockReservation(prize.getStockReservation());
        repository.failed(ticket);
    }
    private ActivityPool.Ticket ticket(UserRaffleOrderEntity order) {
        ActivityPool.Ticket ticket = repository.byOrder(order.getUserId(), order.getOrderId());
        if (ticket == null) throw invalid("原活动参与记录缺失");
        return ticket;
    }
    private void requireStorage() {
        if (!storageEnabled || !rewardStorageEnabled) throw invalid("限时活动尚未开放");
    }
    private static AppException unknown(String message) { return new AppException(ResponseCode.UN_ERROR.getCode(), message); }
}
