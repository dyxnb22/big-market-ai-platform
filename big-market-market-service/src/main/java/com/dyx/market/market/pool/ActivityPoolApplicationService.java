package com.dyx.market.market.pool;

import com.dyx.market.domain.activity.application.ActivityDrawRequestEntity;
import com.dyx.market.domain.activity.application.ActivityDrawResponseEntity;
import com.dyx.market.domain.activity.application.RaffleApplicationService;
import com.dyx.market.domain.strategy.service.armory.IStrategyArmory;
import com.dyx.market.domain.activity.service.armory.IActivityArmory;
import com.dyx.market.market.reward.RewardApplicationService;
import com.dyx.market.market.reward.RewardClaim;
import com.dyx.market.market.reward.RewardRepository;
import com.dyx.market.trigger.api.dto.ActivityPoolDraftRequestDTO;
import org.springframework.beans.factory.annotation.Value;
import com.dyx.market.infrastructure.redis.IRedisService;
import com.dyx.market.types.common.Constants;
import org.springframework.stereotype.Service;
import lombok.extern.slf4j.Slf4j;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.LocalDateTime;
import java.util.List;

import static com.dyx.market.market.pool.ActivityPoolRules.invalid;

@Slf4j
@Service
public class ActivityPoolApplicationService {
    public record View(String poolId, long activityId, long sku, int version, String title, String description,
                       String state, OffsetDateTime displayFrom, OffsetDateTime displayUntil, OffsetDateTime opensAt,
                       OffsetDateTime closesAt, int perUserLimit, int perDayLimit, BigDecimal entryCredit,
                       BigDecimal maximumCredit, BigDecimal heldCredit, BigDecimal usedCredit, List<ActivityPool.Prize> prizes) {}
    public record History(String requestId, String orderId, long activityId, String title, String state,
                          String awardTitle, BigDecimal rewardCredit, String creditOrderId, String message) {}
    private final ActivityPoolRepository repository;
    private final ActivityPoolDrawAdapter draws;
    private final RaffleApplicationService raffles;
    private final IStrategyArmory armory;
    private final IActivityArmory activityArmory;
    private final IRedisService redis;
    private final RewardRepository rewards;
    private final RewardApplicationService rewardApplication;
    @Value("${rewards.pools.storage-enabled:false}") private boolean storageEnabled;
    @Value("${rewards.storage-enabled:false}") private boolean rewardStorageEnabled;

    public ActivityPoolApplicationService(ActivityPoolRepository repository, ActivityPoolDrawAdapter draws,
                                         RaffleApplicationService raffles, IStrategyArmory armory,
                                         RewardRepository rewards, RewardApplicationService rewardApplication, IActivityArmory activityArmory, IRedisService redis) {
        this.repository = repository; this.draws = draws; this.raffles = raffles; this.armory = armory;
        this.rewards = rewards; this.rewardApplication = rewardApplication; this.activityArmory = activityArmory; this.redis = redis;
    }
    public List<View> list(boolean operational) {
        if (!storageEnabled) return List.of();
        return repository.visible(operational).stream().map(this::view).toList();
    }
    public View create(ActivityPoolDraftRequestDTO draft, String operator) { requireStorage(); return view(repository.create(draft, operator)); }
    public View publish(long activityId, String operator) {
        requireStorage();
        ActivityPool pool = repository.allocate(activityId, operator);
        if ("ARMING".equals(pool.state())) {
            if (!activityArmory.assembleActivitySku(pool.sku())) throw invalid("活动兑换库存装配尚未确认");
            if (!armory.assembleLotteryStrategy(pool.strategyId())) throw invalid("活动策略装配尚未确认");
            repository.publish(activityId, operator);
        }
        redis.remove(Constants.RedisKey.ACTIVITY_KEY + activityId);
        return view(repository.find(activityId));
    }
    public View pause(long activityId, boolean paused, String operator) { requireStorage(); repository.pause(activityId, paused, operator); return view(repository.find(activityId)); }
    public View close(long activityId, String operator) { requireStorage(); repository.close(activityId, operator); return view(repository.find(activityId)); }
    public List<History> history(String userId) {
        requireStorage();
        if (userId == null || userId.isBlank() || userId.length() > 32) throw invalid("用户标识非法");
        return repository.history(userId).stream().map(this::history).toList();
    }
    public History continueOriginal(String userId, String orderId) {
        requireStorage();
        ActivityPool.Ticket ticket = repository.byOrder(userId, orderId);
        if (ticket == null) throw invalid("活动参与记录不存在");
        resume(ticket);
        return history(repository.byOrder(userId, orderId));
    }
    public void preparePrize(String userId, String orderId, Integer awardId) {
        requireStorage();
        ActivityPool.Ticket ticket = repository.byOrder(userId, orderId);
        if (ticket == null || !java.util.Objects.equals(awardId, ticket.awardId())) throw invalid("中奖消息与原奖品快照不一致");
        try (var ignored = draws.lock(request(ticket))) { draws.complete(ActivityPoolRepository.order(ticket)); }
    }
    public int recover(int limit) {
        requireStorage();
        if (limit < 1 || limit > 20) throw invalid("活动巡检批量须为 1–20");
        List<ActivityPool.Ticket> pending = repository.pending(limit);
        for (ActivityPool.Ticket ticket : pending) {
            repository.attempted(ticket);
            try { resume(ticket); }
            catch (Exception e) { log.warn("Pool recovery pending orderId:{} state:{}", ticket.orderId(), ticket.state(), e); }
        }
        return pending.size();
    }
    private void resume(ActivityPool.Ticket ticket) {
        if ("STORED".equals(ticket.state()) || "DELIVERED".equals(ticket.state()) || "DECLINED".equals(ticket.state())) {
            preparePrize(ticket.userId(), ticket.orderId(), ticket.awardId());
            RewardClaim claim = rewards.find(ticket.userId(), ticket.claimId());
            if (claim != null) rewardApplication.progress(claim);
        } else if (!"FAILED".equals(ticket.state())) {
            raffles.executeDraw(request(ticket));
        }
    }
    private static ActivityDrawRequestEntity request(ActivityPool.Ticket ticket) {
        return ActivityDrawRequestEntity.builder().userId(ticket.userId()).activityId(ticket.activityId()).requestId(ticket.requestId()).build();
    }
    private History history(ActivityPool.Ticket ticket) {
        RewardClaim claim = ticket.awardId() == null ? null : rewards.find(ticket.userId(), ticket.claimId());
        String message = switch (ticket.state()) {
            case "DELIVERED" -> "中奖积分已到账";
            case "DECLINED" -> "本次积分未发放，原操作已确认拒绝";
            case "FAILED" -> "本次未产生奖励；参与次数未扣减或已返还";
            case "FAILING" -> "活动名额不足，正在确认参与次数返还";
            case "CREATING" -> "参与次数结果待确认，请继续查询原请求";
            case "STORED" -> "中奖金额已确定，积分正在发放或等待确认";
            default -> "原活动请求处理中，请继续确认";
        };
        return new History(ticket.requestId(), ticket.orderId(), ticket.activityId(), repository.find(ticket.activityId()).title(),
                ticket.state(), ticket.awardTitle(), ticket.amount(), claim == null ? null : claim.getCreditOrderId(), message);
    }
    private View view(ActivityPool pool) {
        return new View(pool.poolId(), pool.activityId(), pool.sku(), pool.version(), pool.title(), pool.description(), pool.state(),
                offset(pool.displayFrom()), offset(pool.displayUntil()), offset(pool.opensAt()), offset(pool.closesAt()),
                pool.perUserLimit(), pool.perDayLimit(), pool.entryCredit(), pool.maximumCredit(), pool.heldCredit(), pool.usedCredit(), repository.prizes(pool.poolId()));
    }
    private static OffsetDateTime offset(LocalDateTime time) { return time.atZone(ActivityPoolRules.SITE_ZONE).toOffsetDateTime(); }
    private void requireStorage() {
        if (!storageEnabled || !rewardStorageEnabled) throw invalid("活动奖池与奖励存储尚未启用");
    }
}
