package com.dyx.market.market.reward;

import com.dyx.market.domain.reward.model.RewardGrantMessage;
import com.dyx.market.market.pool.ActivityPool;
import com.dyx.market.market.pool.ActivityPoolRepository;
import com.dyx.market.domain.reward.port.IRewardGrantOutboxPort;
import com.dyx.market.domain.rebate.adapter.port.ICalendarSignSnapshotPort;
import com.dyx.market.domain.rebate.model.entity.CalendarSignRewardSnapshot;
import com.dyx.market.middleware.db.router.DBRouterTemplate;
import com.dyx.market.middleware.db.router.DBContextHolder;
import com.dyx.market.middleware.db.router.strategy.IDBRouterStrategy;
import com.dyx.market.trigger.api.dto.CreditRewardGrantRequestDTO;
import com.dyx.market.types.enums.ResponseCode;
import com.dyx.market.types.exception.AppException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/** 用户领取与中央预算各自事务；两者之间用可重复的操作号接续。 */
@Repository
public class RewardRepository {
    public record Rule(int version, String title, String budgetId, BigDecimal amount) {}
    public record SignRule(int version, int minimum, int maximum, BigDecimal threshold, BigDecimal dailyBudget) {}
    private record Reservation(String userId, String claimId, String operationId, String budgetId,
                               String outBusinessNo, BigDecimal amount, String tradeName,
                               BigDecimal threshold, String state) {
        CreditRewardGrantRequestDTO command() {
            return CreditRewardGrantRequestDTO.builder().userId(userId).operationId(operationId)
                    .outBusinessNo(outBusinessNo).amount(amount).tradeName(tradeName).eligibleHoldingBelow(threshold).build();
        }
    }

    private static final RowMapper<RewardClaim> CLAIM = (rs, row) -> RewardClaim.builder()
            .id(rs.getLong("id")).claimId(rs.getString("claim_id")).userId(rs.getString("user_id"))
            .taskId(rs.getString("task_id")).ruleVersion(rs.getInt("rule_version"))
            .windowKey(rs.getString("window_key")).tradeName(rs.getString("trade_name"))
            .holdingThreshold(rs.getBigDecimal("holding_threshold"))
            .signQuotaSku(rs.getObject("sign_quota_sku") == null ? null : rs.getLong("sign_quota_sku"))
            .budgetId(rs.getString("budget_id")).rewardCredit(rs.getBigDecimal("reward_credit"))
            .sourceReference(rs.getString("source_reference")).outBusinessNo(rs.getString("out_business_no"))
            .attempt(rs.getInt("attempt")).operationId(rs.getString("operation_id"))
            .state(rs.getString("state")).creditOrderId(rs.getString("credit_order_id"))
            .lastError(rs.getString("last_error")).reconcileCount(rs.getInt("reconcile_count")).build();

    private static final RowMapper<Reservation> RESERVATION = (rs, row) -> new Reservation(
            rs.getString("user_id"), rs.getString("claim_id"), rs.getString("operation_id"),
            rs.getString("budget_id"), rs.getString("out_business_no"),
            rs.getBigDecimal("reward_credit"), rs.getString("trade_name"),
            rs.getBigDecimal("holding_threshold"), rs.getString("state"));

    private final JdbcTemplate jdbc;
    private final IDBRouterStrategy router;
    private final TransactionTemplate transactions;
    private final IRewardGrantOutboxPort outbox;
    private final ICalendarSignSnapshotPort signSnapshots;
    private final ActivityPoolRepository pools;

    public RewardRepository(@Qualifier("mysqlDataSource") DataSource dataSource, IDBRouterStrategy router,
                            TransactionTemplate transactions, IRewardGrantOutboxPort outbox,
                            ICalendarSignSnapshotPort signSnapshots, ActivityPoolRepository pools) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.router = router;
        this.transactions = transactions;
        this.outbox = outbox;
        this.signSnapshots = signSnapshots;
        this.pools = pools;
    }

    public Rule rule() {
        return rule("first_draw");
    }
    public Rule rule(String taskId) {
        return central(() -> {
            List<Rule> rows = jdbc.query("""
                    SELECT version, title, budget_id, reward_credit FROM reward_rule
                    WHERE rule_id = ? AND state = 'ACTIVE' ORDER BY version DESC LIMIT 1
                    """, (rs, row) -> new Rule(rs.getInt("version"), rs.getString("title"),
                    rs.getString("budget_id"), rs.getBigDecimal("reward_credit")),taskId);
            return rows.isEmpty() ? null : rows.get(0);
        });
    }
    /** Only Owner-verified facts call this seam. No HTTP payload chooses a reward amount. */
    public RewardClaim eligibility(String userId,String task,String scope,String window) {
        return user(userId,()->first(jdbc.query("SELECT * FROM user_reward_claim WHERE user_id=? AND task_id=? AND scope_key=? AND window_key=?",CLAIM,userId,task,scope,window)));
    }
    public RewardClaim createEligibility(String userId,String task,String scope,String window,String source,Rule rule) {
        if(!java.util.Set.of("first_model_use","first_game","game_prize","contribution","campaign_code","invite_contributor","invite_inviter","resource_feedback").contains(task))throw invalid("未知的事实奖励类型");
        com.dyx.market.trigger.api.support.AssetCommands.identifier(scope,64);com.dyx.market.trigger.api.support.AssetCommands.identifier(window,32);
        com.dyx.market.trigger.api.support.AssetCommands.identifier(source,64);
        return user(userId,()->{
            String id=UUID.randomUUID().toString().replace("-","");
            try {jdbc.update("""
                INSERT INTO user_reward_claim (claim_id,user_id,task_id,scope_key,window_key,rule_version,budget_id,reward_credit,
                  source_reference,out_business_no,trade_name,attempt,operation_id,state)
                VALUES (?,?,?,?,?,?,?,?,?,?,'TASK_REWARD',1,?,'prepared')
                """,id,userId,task,scope,window,rule.version(),rule.budgetId(),rule.amount(),source,"reward_"+id,id+":1");
            }catch(DuplicateKeyException e){if(eligibility(userId,task,scope,window)==null)throw e;}
            return eligibility(userId,task,scope,window);
        });
    }

    public RewardClaim find(String userId, String claimId) {
        return user(userId, () -> first(jdbc.query(
                "SELECT * FROM user_reward_claim WHERE user_id = ? AND claim_id = ?", CLAIM, userId, claimId)));
    }

    public String title(RewardClaim claim) {
        if ("pool_prize".equals(claim.getTaskId())) return "活动中奖积分";
        if ("daily_sign".equals(claim.getTaskId())) return "每日积分签到";
        return central(() -> {
            List<String> rows = jdbc.query("SELECT title FROM reward_rule WHERE rule_id = ? AND version = ?",
                    (rs, row) -> rs.getString("title"), claim.getTaskId(), claim.getRuleVersion());
            return rows.isEmpty() ? "首次参与抽奖" : rows.get(0);
        });
    }

    public RewardClaim findFirstDraw(String userId) {
        return user(userId, () -> first(jdbc.query("""
                SELECT * FROM user_reward_claim WHERE user_id = ? AND task_id = 'first_draw'
                  AND scope_key = 'global' AND window_key = 'lifetime'
                """, CLAIM, userId)));
    }

    public RewardClaim createFirstDraw(String userId, String sourceOrderId, Rule rule) {
        return user(userId, () -> {
            String id = UUID.randomUUID().toString().replace("-", "");
            try {
                jdbc.update("""
                        INSERT INTO user_reward_claim (claim_id, user_id, task_id, scope_key, window_key,
                          rule_version, budget_id, reward_credit, source_reference, out_business_no,
                          trade_name, attempt, operation_id, state)
                        VALUES (?, ?, 'first_draw', 'global', 'lifetime', ?, ?, ?, ?, ?, 'TASK_REWARD', 1, ?, 'prepared')
                        """, id, userId, rule.version(), rule.budgetId(), rule.amount(), sourceOrderId,
                        "reward_" + id, id + ":1");
            } catch (DuplicateKeyException e) {
                if (findFirstDraw(userId) == null) throw e;
            }
            return findFirstDraw(userId);
        });
    }

    public SignRule signRule() {
        return central(() -> {
            List<SignRule> rows = jdbc.query("""
                    SELECT version, min_credit, max_credit, holding_threshold, daily_budget_credit
                    FROM reward_sign_rule WHERE state = 'ACTIVE' ORDER BY version DESC LIMIT 1
                    """, (rs, row) -> new SignRule(rs.getInt("version"), rs.getInt("min_credit"),
                    rs.getInt("max_credit"), rs.getBigDecimal("holding_threshold"), rs.getBigDecimal("daily_budget_credit")));
            return rows.isEmpty() ? null : rows.get(0);
        });
    }

    public RewardClaim findDailySign(String userId, String day) {
        return user(userId, () -> first(jdbc.query("""
                SELECT * FROM user_reward_claim WHERE user_id = ? AND task_id = 'daily_sign'
                  AND scope_key = 'global' AND window_key = ?
                """, CLAIM, userId, day)));
    }

    public RewardClaim createDailySign(String userId, String day, BigDecimal amount, Long quotaSku, SignRule rule) {
        String budgetId = "daily_sign_" + day;
        central(() -> jdbc.update("""
                INSERT INTO reward_budget (budget_id, total_credit) VALUES (?, ?)
                ON DUPLICATE KEY UPDATE budget_id = budget_id
                """, budgetId, rule.dailyBudget()));
        return user(userId, () -> {
            String id = UUID.randomUUID().toString().replace("-", "");
            String source = userId + "_integral_" + day;
            try {
                jdbc.update("""
                        INSERT INTO user_reward_claim (claim_id, user_id, task_id, scope_key, window_key,
                          rule_version, budget_id, reward_credit, source_reference, out_business_no,
                          trade_name, holding_threshold, sign_quota_sku, attempt, operation_id, state)
                        VALUES (?, ?, 'daily_sign', 'global', ?, ?, ?, ?, ?, ?, 'REBATE', ?, ?, 1, ?, 'prepared')
                        """, id, userId, day, rule.version(), budgetId, amount, day, source,
                        rule.threshold(), quotaSku, id + ":1");
            } catch (DuplicateKeyException e) {
                if (findDailySign(userId, day) == null) throw e;
            }
            return findDailySign(userId, day);
        });
    }

    public RewardClaim createPoolPrize(ActivityPool pool, ActivityPool.Ticket ticket) {
        return user(ticket.userId(), () -> {
            try {
                jdbc.update("""
                        INSERT INTO user_reward_claim (claim_id, user_id, task_id, scope_key, window_key,
                          rule_version, budget_id, reward_credit, source_reference, out_business_no,
                          trade_name, attempt, operation_id, state)
                        VALUES (?, ?, 'pool_prize', ?, ?, ?, ?, ?, ?, ?, 'AWARD', 1, ?, 'prepared')
                        """, ticket.claimId(), ticket.userId(), pool.poolId(), ticket.orderId(), pool.version(),
                        pool.budgetId(), ticket.amount(), ticket.orderId(), ticket.orderId(), ticket.claimId() + ":1");
            } catch (DuplicateKeyException e) {
                if (find(ticket.userId(), ticket.claimId()) == null) throw e;
            }
            RewardClaim claim = find(ticket.userId(), ticket.claimId());
            if (!"pool_prize".equals(claim.getTaskId()) || !ticket.orderId().equals(claim.getOutBusinessNo())
                    || !pool.budgetId().equals(claim.getBudgetId()) || ticket.amount().compareTo(claim.getRewardCredit()) != 0)
                throw invalid("活动中奖领取快照冲突");
            return claim;
        });
    }

    public RewardClaim retryDeclined(RewardClaim claim) {
        if ("pool_prize".equals(claim.getTaskId())) throw invalid("奖池奖励拒绝已结算，不能重新预留原奖品");
        return user(claim.getUserId(), () -> {
            int next = claim.getAttempt() + 1;
            jdbc.update("""
                    UPDATE user_reward_claim SET attempt = ?, operation_id = ?, state = 'prepared',
                      last_error = NULL, credit_order_id = NULL, reconcile_count = 0,
                      next_reconcile_time = CURRENT_TIMESTAMP(3), update_time = CURRENT_TIMESTAMP(3)
                    WHERE user_id = ? AND claim_id = ? AND attempt = ? AND state = 'declined'
                    """, next, claim.getClaimId() + ":" + next,
                    claim.getUserId(), claim.getClaimId(), claim.getAttempt());
            return find(claim.getUserId(), claim.getClaimId());
        });
    }

    public List<RewardClaim> signHistory(String userId, String beforeDay, int limit) {
        return user(userId, () -> jdbc.query("""
                SELECT * FROM user_reward_claim WHERE user_id = ? AND task_id = 'daily_sign'
                  AND window_key < ? ORDER BY window_key DESC LIMIT ?
                """, CLAIM, userId, beforeDay, limit));
    }

    public boolean reserve(RewardClaim claim) {
        try {
            boolean accepted = central(() -> transactions.execute(status -> {
                if ("pool_prize".equals(claim.getTaskId())) pools.lockClaim(claim.getClaimId());
                List<Reservation> existing = reservation(claim.getUserId(), claim.getClaimId(), claim.getOperationId(), false);
                if (!existing.isEmpty()) {
                    return checkReservation(claim, existing.get(0));
                }
                // These Owners reserve before accepting the fact, and transfer that exact hold.
                // A crash after the user claim insert must not create a second budget hold here.
                if(java.util.Set.of("game_prize","contribution","campaign_code","invite_contributor","invite_inviter","resource_feedback").contains(claim.getTaskId()))return false;
                if ("pool_prize".equals(claim.getTaskId())) {
                    pools.validateClaimHold(claim);
                } else {
                int updated = jdbc.update("""
                    UPDATE reward_budget SET held_credit = held_credit + ?, update_time = CURRENT_TIMESTAMP(3)
                    WHERE budget_id = ? AND state = 'OPEN' AND used_credit + held_credit + ? <= total_credit
                    """, claim.getRewardCredit(), claim.getBudgetId(), claim.getRewardCredit());
                if (updated != 1) return false;
                }
                jdbc.update("""
                    INSERT INTO reward_budget_reservation (operation_id, user_id, claim_id, budget_id,
                      reward_credit, out_business_no, trade_name, holding_threshold, state)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'HELD')
                    """, claim.getOperationId(), claim.getUserId(), claim.getClaimId(), claim.getBudgetId(),
                    claim.getRewardCredit(), claim.getOutBusinessNo(), claim.getTradeName(), claim.getHoldingThreshold());
                return true;
            }));
            // 最后一份额度的并发重复申请可能先看到空预留，再等待同一预算行。
            // 退出该事务快照后核对胜出的预留，避免错误返回“预算不足”。
            return accepted || central(() -> {
                List<Reservation> rows = reservation(claim.getUserId(), claim.getClaimId(), claim.getOperationId(), false);
                return !rows.isEmpty() && checkReservation(claim, rows.get(0));
            });
        } catch (DuplicateKeyException e) {
            // 两个首次预留争同一操作；失败事务连同 held 增量回滚后读取胜出者。
            return central(() -> {
                List<Reservation> rows = reservation(claim.getUserId(), claim.getClaimId(), claim.getOperationId(), false);
                if (rows.isEmpty()) throw e;
                return checkReservation(claim, rows.get(0));
            });
        }
    }

    public void stageDispatch(RewardClaim claim) {
        user(claim.getUserId(), () -> transactions.execute(status -> {
            int updated = jdbc.update("""
                    UPDATE user_reward_claim SET state = 'dispatching', last_dispatch_time = CURRENT_TIMESTAMP(3),
                      last_error = NULL, update_time = CURRENT_TIMESTAMP(3)
                    WHERE user_id = ? AND claim_id = ? AND operation_id = ? AND state = 'prepared'
                    """, claim.getUserId(), claim.getClaimId(), claim.getOperationId());
            if (updated == 1) {
                if ("daily_sign".equals(claim.getTaskId())) {
                    signSnapshots.stage(CalendarSignRewardSnapshot.builder().userId(claim.getUserId())
                            .day(claim.getWindowKey()).credit(claim.getRewardCredit()).quotaSku(claim.getSignQuotaSku()).build());
                }
                outbox.append(RewardGrantMessage.builder().userId(claim.getUserId())
                        .claimId(claim.getClaimId()).operationId(claim.getOperationId()).build());
            }
            return null;
        }));
    }

    public void requeue(RewardClaim claim) {
        user(claim.getUserId(), () -> transactions.execute(status -> {
            int updated = jdbc.update("""
                    UPDATE user_reward_claim SET last_dispatch_time = CURRENT_TIMESTAMP(3)
                    WHERE user_id = ? AND claim_id = ? AND operation_id = ? AND state = 'dispatching'
                      AND last_dispatch_time <= TIMESTAMPADD(SECOND, -30, CURRENT_TIMESTAMP(3))
                    """, claim.getUserId(), claim.getClaimId(), claim.getOperationId());
            if (updated == 1) outbox.append(RewardGrantMessage.builder().userId(claim.getUserId())
                    .claimId(claim.getClaimId()).operationId(claim.getOperationId()).build());
            return null;
        }));
    }

    public CreditRewardGrantRequestDTO command(String userId, String claimId, String operationId) {
        return central(() -> {
            List<Reservation> rows = reservation(userId, claimId, operationId, false);
            if (rows.isEmpty()) throw invalid("未找到已接受的奖励预算预留");
            return rows.get(0).command();
        });
    }

    public boolean grantAllowed(String userId, String claimId, String operationId) {
        RewardClaim claim = find(userId, claimId);
        if (claim == null || !operationId.equals(claim.getOperationId()) || !"dispatching".equals(claim.getState())) return false;
        return central(() -> {
            List<Reservation> rows = reservation(userId, claimId, operationId, false);
            return !rows.isEmpty() && "HELD".equals(rows.get(0).state());
        });
    }

    private List<Reservation> reservation(String userId, String claimId, String operationId, boolean lock) {
        return jdbc.query("""
                SELECT * FROM reward_budget_reservation
                WHERE user_id = ? AND claim_id = ? AND operation_id = ?
                """ + (lock ? " FOR UPDATE" : ""), RESERVATION, userId, claimId, operationId);
    }

    private static boolean checkReservation(RewardClaim claim, Reservation reservation) {
        if (!claim.getOutBusinessNo().equals(reservation.outBusinessNo())
                || !claim.getBudgetId().equals(reservation.budgetId())
                || !claim.getTradeName().equals(reservation.tradeName())
                || !sameAmount(claim.getHoldingThreshold(), reservation.threshold())
                || claim.getRewardCredit().compareTo(reservation.amount()) != 0) throw invalid("奖励预算预留内容冲突");
        if ("RELEASED".equals(reservation.state())) throw invalid("该奖励操作已拒绝，需要按新尝试领取");
        return true;
    }

    public void confirmClaim(String userId, String claimId, String operationId,
                              boolean granted, String orderId, String reason) {
        RewardClaim original = find(userId, claimId);
        ActivityPool.Ticket ticket = original != null && "pool_prize".equals(original.getTaskId())
                ? pools.byOrder(userId, original.getOutBusinessNo()) : null;
        user(userId, () -> transactions.execute(status -> {
            jdbc.update("""
                UPDATE user_reward_claim SET state = ?, credit_order_id = ?, last_error = ?,
                  update_time = CURRENT_TIMESTAMP(3)
                WHERE user_id = ? AND claim_id = ? AND operation_id = ? AND state = 'dispatching'
                """, granted ? "delivered" : "declined", orderId, truncate(reason), userId, claimId, operationId);
            if (ticket != null && operationId.equals(original.getOperationId())) {
                String table = DBContextHolder.getTBKey();
                if (table == null || !table.matches("00[0-3]")) throw new IllegalStateException("Missing user award shard");
                jdbc.update("UPDATE user_award_record_" + table + " SET award_state = ?, update_time = CURRENT_TIMESTAMP(3)"
                        + " WHERE user_id = ? AND order_id = ? AND award_id = ? AND award_state = 'create'",
                        granted ? "completed" : "fail", userId, ticket.orderId(), ticket.awardId());
            }
            return null;
        }));
    }

    public void settleBudget(String userId, String claimId, String operationId, boolean granted) {
        central(() -> transactions.execute(status -> {
            List<Reservation> snapshot = reservation(userId, claimId, operationId, false);
            if (snapshot.isEmpty()) throw invalid("奖励预算预留缺失");
            boolean poolPrize = "AWARD".equals(snapshot.get(0).tradeName());
            if (poolPrize) pools.lockClaim(claimId);
            List<Reservation> rows = reservation(userId, claimId, operationId, true);
            if (rows.isEmpty()) throw invalid("奖励预算预留缺失");
            Reservation reservation = rows.get(0);
            String target = granted ? "USED" : "RELEASED";
            if (target.equals(reservation.state())) return null;
            if (!"HELD".equals(reservation.state())) throw invalid("奖励预算终态冲突");
            BigDecimal amount = reservation.amount();
            if (poolPrize) {
                pools.settleClaim(userId, claimId, reservation.outBusinessNo(), reservation.budgetId(), amount, granted);
            } else {
            int updated = jdbc.update("""
                    UPDATE reward_budget SET held_credit = held_credit - ?, used_credit = used_credit + ?,
                      update_time = CURRENT_TIMESTAMP(3) WHERE budget_id = ? AND held_credit >= ?
                    """, amount, granted ? amount : BigDecimal.ZERO, reservation.budgetId(), amount);
            if (updated != 1) throw invalid("奖励预算余额与预留不一致");
            }
            jdbc.update("UPDATE reward_budget_reservation SET state = ?, update_time = CURRENT_TIMESTAMP(3) WHERE operation_id = ?",
                    target, operationId);
            return null;
        }));
    }

    public List<RewardClaim> pending(int dbIndex, int limit) {
        return DBRouterTemplate.executeOnDb(router, dbIndex, () -> jdbc.query("""
                SELECT * FROM user_reward_claim WHERE state IN ('prepared', 'dispatching')
                  AND reconcile_count < 8 AND next_reconcile_time <= CURRENT_TIMESTAMP(3)
                ORDER BY next_reconcile_time, id LIMIT ?
                """, CLAIM, limit));
    }

    public void markRecoveryAttempt(RewardClaim claim) {
        long delay = Math.min(1800L, 30L * (1L << Math.min(claim.getReconcileCount(), 6)));
        user(claim.getUserId(), () -> jdbc.update("""
                UPDATE user_reward_claim SET reconcile_count = reconcile_count + 1,
                  next_reconcile_time = TIMESTAMPADD(SECOND, ?, CURRENT_TIMESTAMP(3))
                WHERE user_id = ? AND claim_id = ? AND operation_id = ?
                  AND state IN ('prepared', 'dispatching') AND reconcile_count = ?
                """, delay, claim.getUserId(), claim.getClaimId(), claim.getOperationId(), claim.getReconcileCount()));
    }

    public void resumeRecovery(RewardClaim claim) {
        user(claim.getUserId(), () -> jdbc.update("""
                UPDATE user_reward_claim SET reconcile_count = 0, next_reconcile_time = CURRENT_TIMESTAMP(3)
                WHERE user_id = ? AND claim_id = ? AND operation_id = ? AND state IN ('prepared', 'dispatching')
                """, claim.getUserId(), claim.getClaimId(), claim.getOperationId()));
    }

    public void notePending(RewardClaim claim, String reason) {
        user(claim.getUserId(), () -> jdbc.update("""
                UPDATE user_reward_claim SET last_error = ?, update_time = CURRENT_TIMESTAMP(3)
                WHERE user_id = ? AND claim_id = ? AND operation_id = ? AND state IN ('prepared', 'dispatching')
                """, truncate(reason), claim.getUserId(), claim.getClaimId(), claim.getOperationId()));
    }

    public void noteAwaitingBudget(RewardClaim claim) {
        user(claim.getUserId(), () -> jdbc.update("""
                UPDATE user_reward_claim SET last_error = ?, update_time = CURRENT_TIMESTAMP(3)
                WHERE user_id = ? AND claim_id = ? AND operation_id = ? AND state = 'prepared'
                """, "奖励预算暂不可用，尚未派发积分；可稍后继续申请",
                claim.getUserId(), claim.getClaimId(), claim.getOperationId()));
    }

    private static String truncate(String value) { return value == null ? null : value.substring(0, Math.min(256, value.length())); }
    private static boolean sameAmount(BigDecimal left, BigDecimal right) {
        return left == null ? right == null : right != null && left.compareTo(right) == 0;
    }

    private <T> T user(String userId, Supplier<T> action) { return DBRouterTemplate.executeOnShard(router, userId, action); }
    private <T> T central(Supplier<T> action) { return DBRouterTemplate.executeOnDb(router, 0, action); }
    private static RewardClaim first(List<RewardClaim> rows) { return rows.isEmpty() ? null : rows.get(0); }
    private static AppException invalid(String message) { return new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), message); }
}
