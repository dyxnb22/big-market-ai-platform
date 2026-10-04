package com.dyx.market.market.pool;

import com.dyx.market.market.reward.RewardClaim;
import com.dyx.market.middleware.db.router.DBContextHolder;
import com.dyx.market.middleware.db.router.DBRouterTemplate;
import com.dyx.market.middleware.db.router.strategy.IDBRouterStrategy;
import com.dyx.market.domain.activity.model.entity.UserRaffleOrderEntity;
import com.dyx.market.domain.activity.model.valobj.UserRaffleOrderStateVO;
import com.dyx.market.domain.strategy.model.entity.RaffleAwardEntity;
import com.dyx.market.domain.strategy.model.valobj.StrategyAwardStockKeyVO;
import com.dyx.market.trigger.api.dto.ActivityPoolDraftRequestDTO;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Date;
import com.dyx.market.types.common.OrderIdGenerator;
import java.util.UUID;
import java.util.function.Supplier;

import static com.dyx.market.market.pool.ActivityPoolRules.invalid;

/** Central pool accounting and user-shard facts are deliberately separate transactions. */
@Repository
public class ActivityPoolRepository {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final RowMapper<ActivityPool> POOL = (rs, row) -> new ActivityPool(
            rs.getString("pool_id"), rs.getLong("activity_id"), rs.getLong("strategy_id"), rs.getLong("sku"),
            rs.getInt("version"), rs.getString("title"), rs.getString("description"), rs.getString("budget_id"),
            rs.getString("state"), rs.getTimestamp("display_from").toLocalDateTime(),
            rs.getTimestamp("display_until").toLocalDateTime(), rs.getTimestamp("opens_at").toLocalDateTime(),
            rs.getTimestamp("closes_at").toLocalDateTime(), rs.getInt("per_user_limit"), rs.getInt("per_day_limit"),
            rs.getInt("fallback_award_id"), rs.getBigDecimal("entry_credit"), rs.getBigDecimal("maximum_credit"),
            rs.getBigDecimal("held_credit"), rs.getBigDecimal("used_credit"));
    private static final RowMapper<ActivityPool.Prize> PRIZE = (rs, row) -> new ActivityPool.Prize(
            rs.getInt("award_id"), rs.getString("title"), rs.getInt("stock"), rs.getInt("allocated"),
            rs.getInt("min_credit"), rs.getInt("max_credit"), rs.getBigDecimal("probability"), rs.getInt("sort"));
    private static final RowMapper<ActivityPool.Ticket> TICKET = (rs, row) -> new ActivityPool.Ticket(
            rs.getString("user_id"), rs.getString("request_id"), rs.getString("order_id"), rs.getString("pool_id"),
            rs.getString("claim_id"), rs.getLong("activity_id"), rs.getLong("strategy_id"), rs.getTimestamp("order_time"),
            rs.getTimestamp("end_time"), rs.getString("state"), (Integer) rs.getObject("award_id"),
            rs.getString("award_title"), (Integer) rs.getObject("award_sort"), rs.getBigDecimal("reward_credit"),
            rs.getBigDecimal("upper_credit"), rs.getObject("stock_surplus") == null ? null : rs.getLong("stock_surplus"),
            rs.getInt("recovery_count"));
    private final JdbcTemplate jdbc;
    private final IDBRouterStrategy router;
    private final TransactionTemplate transactions;

    public ActivityPoolRepository(@Qualifier("mysqlDataSource") DataSource source, IDBRouterStrategy router,
                                  TransactionTemplate transactions) {
        this.jdbc = new JdbcTemplate(source); this.router = router; this.transactions = transactions;
    }

    public ActivityPool find(long activityId) {
        return central(() -> first(jdbc.query("SELECT * FROM activity_prize_pool WHERE activity_id = ?", POOL, activityId)));
    }
    public ActivityPool bySku(long sku) {
        return central(() -> first(jdbc.query("SELECT * FROM activity_prize_pool WHERE sku = ?", POOL, sku)));
    }
    public List<ActivityPool> visible(boolean operational) {
        return central(() -> jdbc.query("SELECT * FROM activity_prize_pool " + (operational ? "" :
                "WHERE state IN ('PUBLISHED','PAUSED') AND display_from <= CURRENT_TIMESTAMP(3) AND display_until > CURRENT_TIMESTAMP(3) ")
                + "ORDER BY activity_id DESC LIMIT 50", POOL));
    }
    public List<ActivityPool.Prize> prizes(String poolId) {
        return central(() -> jdbc.query("SELECT * FROM activity_pool_prize WHERE pool_id = ? ORDER BY sort", PRIZE, poolId));
    }
    public ActivityPool.Ticket byRequest(String userId, long activityId, String requestId) {
        return central(() -> first(jdbc.query("SELECT * FROM activity_pool_ticket WHERE user_id = ? AND activity_id = ? AND request_id = ?",
                TICKET, userId, activityId, requestId)));
    }
    public ActivityPool.Ticket byOrder(String userId, String orderId) {
        return central(() -> first(jdbc.query("SELECT * FROM activity_pool_ticket WHERE user_id = ? AND order_id = ?", TICKET, userId, orderId)));
    }
    private ActivityPool poolLocked(String poolId) {
        ActivityPool pool = first(jdbc.query("SELECT * FROM activity_prize_pool WHERE pool_id = ? FOR UPDATE", POOL, poolId));
        if (pool == null) throw invalid("活动不存在");
        return pool;
    }
    private ActivityPool.Ticket ticketLocked(String userId, String orderId) {
        ActivityPool.Ticket ticket = first(jdbc.query("SELECT * FROM activity_pool_ticket WHERE user_id = ? AND order_id = ? FOR UPDATE",
                TICKET, userId, orderId));
        if (ticket == null) throw invalid("未找到已接受的活动参与记录");
        return ticket;
    }

    public ActivityPool create(ActivityPoolDraftRequestDTO draft) { return create(draft, "system"); }
    public ActivityPool create(ActivityPoolDraftRequestDTO draft, String operator) {
        BigDecimal upper = ActivityPoolRules.validate(draft);
        String poolId = "pool_" + draft.getActivityId() + "_v" + draft.getVersion();
        return central(() -> transactions.execute(status -> {
            // Drafts are immutable. Retrying a creation with the same activity requires reading that draft.
            if (find(draft.getActivityId()) != null) throw invalid("活动编号已存在，请读取原草稿；新版本使用新活动与策略编号");
            jdbc.update("""
                    INSERT INTO activity_prize_pool (pool_id, activity_id, strategy_id, sku, version, title, description,
                      budget_id, display_from, display_until, opens_at, closes_at, per_user_limit, per_day_limit,
                      fallback_award_id, entry_credit, maximum_credit, state)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'DRAFT')
                    """, poolId, draft.getActivityId(), draft.getStrategyId(), draft.getSku(), draft.getVersion(),
                    draft.getTitle(), draft.getDescription(), draft.getBudgetId(), time(draft.getDisplayFrom()),
                    time(draft.getDisplayUntil()), time(draft.getOpensAt()), time(draft.getClosesAt()),
                    draft.getPerUserLimit(), draft.getPerDayLimit(), draft.getFallbackAwardId(), draft.getEntryCredit(), upper);
            if (jdbc.queryForObject("SELECT COUNT(*) FROM strategy WHERE strategy_id = ?", Integer.class, draft.getStrategyId()) != 0)
                throw invalid("策略编号已被使用");
            jdbc.update("INSERT INTO strategy (strategy_id, strategy_desc) VALUES (?, ?)", draft.getStrategyId(), draft.getTitle());
            // Legacy DATETIME columns have second precision. Enclose the exact pool window
            // so MySQL rounding cannot reject an admission already accepted by the pool.
            jdbc.update("""
                    INSERT INTO raffle_activity (activity_id, activity_name, activity_desc, begin_date_time, end_date_time, strategy_id, state)
                    VALUES (?, ?, ?, ?, ?, ?, 'close')
                    """, draft.getActivityId(), draft.getTitle(), draft.getDescription(), time(draft.getOpensAt()).withNano(0),
                    legacyEnd(draft.getClosesAt()), draft.getStrategyId());
            jdbc.update("INSERT INTO rule_tree (tree_id, tree_name, tree_desc, tree_node_rule_key) VALUES (?, ?, ?, 'rule_stock')",
                    poolId, draft.getTitle(), "有限库存及有限兜底");
            jdbc.update("INSERT INTO rule_tree_node (tree_id, rule_key, rule_desc) VALUES (?, 'rule_stock', '有限库存预留')", poolId);
            jdbc.update("""
                    INSERT INTO rule_tree_node (tree_id, rule_key, rule_desc, rule_value)
                    VALUES (?, 'rule_finite_fallback', '有限库存兜底', ?)
                    """, poolId, draft.getFallbackAwardId().toString());
            jdbc.update("""
                    INSERT INTO rule_tree_node_line (tree_id, rule_node_from, rule_node_to, rule_limit_type, rule_limit_value)
                    VALUES (?, 'rule_stock', 'rule_finite_fallback', 'EQUAL', 'ALLOW')
                    """, poolId);
            int sort = 0, stock = 0;
            for (var prize : draft.getPrizes()) {
                stock += prize.getStock(); sort++;
                if (jdbc.queryForObject("SELECT COUNT(*) FROM award WHERE award_id = ?", Integer.class, prize.getAwardId()) != 0)
                    throw invalid("奖品编号已被使用");
                jdbc.update("INSERT INTO award (award_id, award_key, award_config, award_desc) VALUES (?, 'budget_credit', ?, ?)",
                        prize.getAwardId(), prize.getMinimumCredit() + "," + prize.getMaximumCredit(), prize.getTitle());
                jdbc.update("""
                        INSERT INTO strategy_award (strategy_id, award_id, award_title, award_count, award_count_surplus, award_rate, rule_models, sort)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        """, draft.getStrategyId(), prize.getAwardId(), prize.getTitle(), prize.getStock(), prize.getStock(),
                        prize.getProbability(), poolId, sort);
                jdbc.update("""
                        INSERT INTO activity_pool_prize (pool_id, award_id, title, stock, min_credit, max_credit, probability, sort)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        """, poolId, prize.getAwardId(), prize.getTitle(), prize.getStock(), prize.getMinimumCredit(),
                        prize.getMaximumCredit(), prize.getProbability(), sort);
            }
            jdbc.update("INSERT INTO raffle_activity_count (activity_count_id, total_count, day_count, month_count) VALUES (?, 1, 1, 1)", draft.getSku());
            jdbc.update("""
                    INSERT INTO raffle_activity_sku (sku, activity_id, activity_count_id, stock_count, stock_count_surplus, product_amount)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """, draft.getSku(), draft.getActivityId(), draft.getSku(), stock, stock, draft.getEntryCredit());
            audit(poolId, operator, "CREATE", "DRAFT");
            return find(draft.getActivityId());
        }));
    }

    public ActivityPool allocate(long activityId) { return allocate(activityId, "system"); }
    public ActivityPool allocate(long activityId, String operator) {
        return central(() -> transactions.execute(status -> {
            ActivityPool current = find(activityId);
            if (current == null) throw invalid("活动不存在");
            ActivityPool pool = poolLocked(current.poolId());
            if (List.of("ARMING", "PUBLISHED", "PAUSED").contains(pool.state())) return pool;
            if (!"DRAFT".equals(pool.state())) throw invalid("已关闭活动不能再次发布");
            checkProfile(pool);
            if (!LocalDateTime.now(ActivityPoolRules.SITE_ZONE).isBefore(pool.opensAt()))
                throw invalid("首次发布须在参与窗口开始前完成");
            int count = jdbc.update("""
                    UPDATE reward_budget SET held_credit = held_credit + ?, update_time = CURRENT_TIMESTAMP(3)
                    WHERE budget_id = ? AND state = 'OPEN' AND used_credit + held_credit + ? <= total_credit
                    """, pool.maximumCredit(), pool.budgetId(), pool.maximumCredit());
            if (count != 1) throw invalid("活动预算不足或暂停，不能发布有限奖池");
            jdbc.update("UPDATE activity_prize_pool SET held_credit = maximum_credit, state = 'ARMING' WHERE pool_id = ?", pool.poolId());
            audit(pool.poolId(), operator, "ALLOCATE", "ARMING");
            return find(activityId);
        }));
    }
    public void publish(long activityId) { publish(activityId, "system"); }
    public void publish(long activityId, String operator) {
        central(() -> transactions.executeWithoutResult(status -> {
            ActivityPool pool = poolLocked(find(activityId).poolId());
            if ("PUBLISHED".equals(pool.state())) return;
            if (!"ARMING".equals(pool.state())) throw invalid("活动不是待装配状态");
            checkProfile(pool);
            if (!LocalDateTime.now(ActivityPoolRules.SITE_ZONE).isBefore(pool.opensAt())) throw invalid("参与窗口已开始，请关闭未发布草稿并用新编号调整窗口");
            jdbc.update("UPDATE raffle_activity SET state = 'open' WHERE activity_id = ?", activityId);
            jdbc.update("UPDATE activity_prize_pool SET state = 'PUBLISHED' WHERE pool_id = ?", pool.poolId());
            audit(pool.poolId(), operator, "PUBLISH", "PUBLISHED");
        }));
    }
    public void pause(long activityId, boolean pause) { pause(activityId, pause, "system"); }
    public void pause(long activityId, boolean pause, String operator) {
        central(() -> transactions.executeWithoutResult(status -> {
            ActivityPool current = find(activityId);
            if (current == null) throw invalid("活动不存在");
            ActivityPool pool = poolLocked(current.poolId());
            String target = pause ? "PAUSED" : "PUBLISHED";
            if (target.equals(pool.state())) return;
            if (!(pause ? "PUBLISHED" : "PAUSED").equals(pool.state())) throw invalid("当前活动状态不能执行该操作");
            jdbc.update("UPDATE activity_prize_pool SET state = ? WHERE pool_id = ?", target, pool.poolId());
            audit(pool.poolId(), operator, pause ? "PAUSE" : "RESUME", target);
        }));
    }
    public void close(long activityId) { close(activityId, "system"); }
    public void close(long activityId, String operator) {
        central(() -> transactions.executeWithoutResult(status -> {
            ActivityPool current = find(activityId);
            if (current == null) throw invalid("活动不存在");
            ActivityPool pool = poolLocked(current.poolId());
            if ("CLOSED".equals(pool.state())) return;
            int pending = jdbc.query("SELECT state FROM activity_pool_ticket WHERE pool_id = ? FOR UPDATE",
                    (rs, row) -> rs.getString("state"), pool.poolId()).stream()
                    .filter(state -> !List.of("DELIVERED", "DECLINED", "FAILED").contains(state)).toList().size();
            if (pending != 0) throw invalid("活动仍有未确认订单，先暂停新参与并继续核验原订单");
            if (pool.heldCredit().signum() > 0 && jdbc.update("""
                    UPDATE reward_budget SET held_credit = held_credit - ? WHERE budget_id = ? AND held_credit >= ?
                    """, pool.heldCredit(), pool.budgetId(), pool.heldCredit()) != 1) throw invalid("奖池预算预留不一致");
            jdbc.update("UPDATE activity_prize_pool SET state = 'CLOSED', held_credit = 0 WHERE pool_id = ?", pool.poolId());
            jdbc.update("UPDATE raffle_activity SET state = 'close' WHERE activity_id = ?", activityId);
            audit(pool.poolId(), operator, "CLOSE", "CLOSED");
        }));
    }

    private void audit(String poolId, String operator, String action, String state) {
        if (operator == null || operator.isBlank() || operator.length() > 64) throw invalid("运营身份缺失");
        jdbc.update("INSERT INTO activity_pool_audit (pool_id, operator_id, action, resulting_state) VALUES (?, ?, ?, ?)",
                poolId, operator, action, state);
    }
    private void checkProfile(ActivityPool pool) {
        List<ActivityPool.Prize> prizes = prizes(pool.poolId());
        BigDecimal maximum = prizes.stream().map(p -> BigDecimal.valueOf(p.stock()).multiply(BigDecimal.valueOf(p.maximumCredit())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal mass = prizes.stream().map(ActivityPool.Prize::probability).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (prizes.isEmpty() || maximum.compareTo(pool.maximumCredit()) != 0 || mass.compareTo(BigDecimal.ONE) != 0
                || prizes.stream().noneMatch(p -> p.awardId() == pool.fallbackAwardId())) throw invalid("奖品上界、概率或有限兜底与发布预算不一致");
        // The first publication supports exactly this tree. Additional rule types need their own bound proof.
        int valid = jdbc.queryForObject("""
                SELECT COUNT(*) FROM strategy_award s JOIN activity_pool_prize p ON p.pool_id = ? AND p.award_id = s.award_id
                  JOIN award a ON a.award_id = s.award_id
                WHERE s.strategy_id = ? AND s.award_count = p.stock AND s.award_count_surplus = p.stock
                  AND s.award_rate = p.probability AND s.rule_models = ? AND a.award_key = 'budget_credit'
                  AND a.award_config = CONCAT(p.min_credit, ',', p.max_credit)
                """, Integer.class, pool.poolId(), pool.strategyId(), pool.poolId());
        if (valid != prizes(pool.poolId()).size()
                || jdbc.queryForObject("SELECT COUNT(*) FROM strategy_award WHERE strategy_id = ?", Integer.class, pool.strategyId()) != valid
                || jdbc.queryForObject("SELECT COUNT(*) FROM strategy WHERE strategy_id = ? AND (rule_models IS NULL OR rule_models = '')",
                Integer.class, pool.strategyId()) != 1
                || jdbc.queryForObject("SELECT COUNT(*) FROM rule_tree_node WHERE tree_id = ?", Integer.class, pool.poolId()) != 2
                || jdbc.queryForObject("SELECT COUNT(*) FROM rule_tree_node_line WHERE tree_id = ?", Integer.class, pool.poolId()) != 1
                || jdbc.queryForObject("SELECT COUNT(*) FROM rule_tree WHERE tree_id = ? AND tree_node_rule_key = 'rule_stock'", Integer.class, pool.poolId()) != 1
                || jdbc.queryForObject("SELECT COUNT(*) FROM rule_tree_node WHERE tree_id = ? AND rule_key = 'rule_stock' AND rule_value IS NULL", Integer.class, pool.poolId()) != 1
                || jdbc.queryForObject("SELECT COUNT(*) FROM rule_tree_node WHERE tree_id = ? AND rule_key = 'rule_finite_fallback' AND rule_value = ?",
                Integer.class, pool.poolId(), String.valueOf(pool.fallbackAwardId())) != 1
                || jdbc.queryForObject("""
                SELECT COUNT(*) FROM rule_tree_node_line WHERE tree_id = ? AND rule_node_from = 'rule_stock'
                  AND rule_node_to = 'rule_finite_fallback' AND rule_limit_type = 'EQUAL' AND rule_limit_value = 'ALLOW'
                """, Integer.class, pool.poolId()) != 1) throw invalid("活动底层配置与不可变发布快照不一致");
    }

    public void checkAdmission(ActivityPool pool, String userId) {
        LocalDateTime now = LocalDateTime.now(ActivityPoolRules.SITE_ZONE);
        if (!"PUBLISHED".equals(pool.state()) || now.isBefore(pool.opensAt()) || !now.isBefore(pool.closesAt()))
            throw invalid("活动尚未开始、已经结束或暂停新参与");
        central(() -> {
            String day = LocalDate.now(ActivityPoolRules.SITE_ZONE).toString();
            List<String> days = jdbc.query("SELECT site_day FROM activity_pool_ticket WHERE pool_id = ? AND user_id = ? AND state <> 'FAILED' FOR UPDATE",
                    (rs, row) -> rs.getString("site_day"), pool.poolId(), userId);
            int total = days.size();
            long daily = days.stream().filter(day::equals).count();
            if (total >= pool.perUserLimit() || daily >= pool.perDayLimit()) throw invalid("已达到本活动的个人或每日参与上限");
            return null;
        });
    }
    public ActivityPool.Ticket begin(String userId, long activityId, String requestId) {
        return central(() -> transactions.execute(status -> {
            ActivityPool current = find(activityId);
            if (current == null) throw invalid("活动不存在");
            ActivityPool pool = poolLocked(current.poolId());
            ActivityPool.Ticket existing = first(jdbc.query("SELECT * FROM activity_pool_ticket WHERE user_id = ? AND activity_id = ? AND request_id = ? FOR UPDATE",
                    TICKET, userId, activityId, requestId));
            if (existing != null) return existing;
            checkAdmission(pool, userId);
            jdbc.update("""
                    INSERT INTO activity_pool_ticket (pool_id, user_id, request_id, order_id, claim_id, activity_id,
                      strategy_id, order_time, end_time, site_day, state)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'PREPARED')
                    """, pool.poolId(), userId, requestId, OrderIdGenerator.generate(12),
                    UUID.randomUUID().toString().replace("-", ""), activityId, pool.strategyId(), new Date(),
                    Date.from(pool.closesAt().atZone(ActivityPoolRules.SITE_ZONE).toInstant()),
                    LocalDate.now(ActivityPoolRules.SITE_ZONE).toString());
            return byRequest(userId, activityId, requestId);
        }));
    }
    public boolean startPartake(ActivityPool.Ticket ticket) {
        return central(() -> jdbc.update("UPDATE activity_pool_ticket SET state = 'CREATING' WHERE user_id = ? AND order_id = ? AND state = 'PREPARED'",
                ticket.userId(), ticket.orderId()) == 1);
    }
    public void admitted(ActivityPool.Ticket ticket) {
        central(() -> jdbc.update("UPDATE activity_pool_ticket SET state = 'ADMITTED' WHERE user_id = ? AND order_id = ? AND state = 'CREATING'",
                ticket.userId(), ticket.orderId()));
    }
    public boolean quotaRollbackRecorded(ActivityPool.Ticket ticket) {
        return central(() -> jdbc.queryForObject("SELECT COUNT(*) FROM pending_remote_write_task WHERE out_business_no = ? AND operation = 'quota_rollback'",
                Integer.class, ticket.orderId()) != 0);
    }
    public void creationRejected(ActivityPool.Ticket ticket) {
        central(() -> jdbc.update("UPDATE activity_pool_ticket SET state = 'FAILED' WHERE user_id = ? AND order_id = ? AND state = 'CREATING'",
                ticket.userId(), ticket.orderId()));
    }
    public void failing(ActivityPool.Ticket ticket) {
        central(() -> jdbc.update("UPDATE activity_pool_ticket SET state = 'FAILING' WHERE user_id = ? AND order_id = ? AND state IN ('ADMITTED','SNAPSHOT')",
                ticket.userId(), ticket.orderId()));
    }
    public RaffleAwardEntity freeze(UserRaffleOrderEntity order, RaffleAwardEntity prize) {
        return central(() -> transactions.execute(status -> {
            ActivityPool.Ticket ticket = byOrder(order.getUserId(), order.getOrderId());
            if (ticket == null) throw invalid("活动参与记录尚未被接受");
            poolLocked(ticket.poolId());
            ticket = ticketLocked(order.getUserId(), order.getOrderId());
            if (!"ADMITTED".equals(ticket.state())) return rafflePrize(ticket);
            if (prize == null || !Boolean.TRUE.equals(prize.getStockReserved()) || prize.getStockReservation() == null
                    || !order.getOrderId().equals(prize.getStockReservation().getReservationId())
                    || !order.getStrategyId().equals(prize.getStockReservation().getStrategyId())
                    || !prize.getAwardId().equals(prize.getStockReservation().getAwardId())) throw invalid("有限奖池奖品必须持有原单库存凭据");
            ActivityPool.Prize accepted = first(jdbc.query("SELECT * FROM activity_pool_prize WHERE pool_id = ? AND award_id = ? FOR UPDATE",
                    PRIZE, ticket.poolId(), prize.getAwardId()));
            if (accepted == null || accepted.allocated() >= accepted.stock()) throw invalid("活动奖品名额已用完");
            int credit = accepted.minimumCredit() + RANDOM.nextInt(accepted.maximumCredit() - accepted.minimumCredit() + 1);
            jdbc.update("UPDATE activity_pool_prize SET allocated = allocated + 1 WHERE pool_id = ? AND award_id = ?", ticket.poolId(), prize.getAwardId());
            jdbc.update("""
                    UPDATE activity_pool_ticket SET state = 'SNAPSHOT', award_id = ?, award_title = ?, award_sort = ?,
                      reward_credit = ?, upper_credit = ?, stock_surplus = ? WHERE user_id = ? AND order_id = ? AND state = 'ADMITTED'
                    """, accepted.awardId(), accepted.title(), accepted.sort(), credit, accepted.maximumCredit(),
                    prize.getStockReservation().getLockSurplus(), order.getUserId(), order.getOrderId());
            return rafflePrize(byOrder(order.getUserId(), order.getOrderId()));
        }));
    }
    public static RaffleAwardEntity rafflePrize(ActivityPool.Ticket ticket) {
        if (ticket == null || ticket.awardId() == null) return null;
        String amount = ticket.amount().toPlainString();
        return RaffleAwardEntity.builder().awardId(ticket.awardId()).awardTitle(ticket.awardTitle()).sort(ticket.awardSort())
                .awardConfig(amount + "," + amount).stockReserved(true)
                .stockReservation(StrategyAwardStockKeyVO.builder().strategyId(ticket.strategyId()).awardId(ticket.awardId())
                        .reservationId(ticket.orderId()).lockSurplus(ticket.stockSurplus()).build()).build();
    }
    public static UserRaffleOrderEntity order(ActivityPool.Ticket ticket) {
        return UserRaffleOrderEntity.builder().userId(ticket.userId()).activityId(ticket.activityId()).strategyId(ticket.strategyId())
                .orderId(ticket.orderId()).orderTime(ticket.orderTime()).endDateTime(ticket.endTime()).orderState(UserRaffleOrderStateVO.create).build();
    }

    public boolean awardPersisted(ActivityPool.Ticket ticket) {
        return user(ticket.userId(), () -> {
            List<Integer> awards = jdbc.query("SELECT award_id FROM user_award_record_" + suffix()
                    + " WHERE user_id = ? AND order_id = ? AND activity_id = ? AND strategy_id = ?",
                    (rs, row) -> rs.getInt("award_id"), ticket.userId(), ticket.orderId(), ticket.activityId(), ticket.strategyId());
            if (awards.isEmpty()) return false;
            if (ticket.awardId() == null || awards.size() != 1 || !ticket.awardId().equals(awards.get(0))) throw invalid("中奖记录与活动奖品快照冲突");
            return true;
        });
    }
    public String orderState(String userId, String orderId) {
        return user(userId, () -> first(jdbc.query("SELECT order_state FROM user_raffle_order_" + suffix()
                + " WHERE user_id = ? AND order_id = ?", (rs, row) -> rs.getString("order_state"), userId, orderId)));
    }
    public void stored(ActivityPool.Ticket ticket) {
        central(() -> jdbc.update("UPDATE activity_pool_ticket SET state = 'STORED' WHERE user_id = ? AND order_id = ? AND state IN ('SNAPSHOT','FAILING')",
                ticket.userId(), ticket.orderId()));
    }
    public void failed(ActivityPool.Ticket original) {
        central(() -> transactions.executeWithoutResult(status -> {
            poolLocked(original.poolId());
            ActivityPool.Ticket ticket = ticketLocked(original.userId(), original.orderId());
            if ("FAILED".equals(ticket.state())) return;
            if (!List.of("ADMITTED", "SNAPSHOT", "FAILING").contains(ticket.state())) throw invalid("已持久中奖的活动不能回退库存");
            if (ticket.awardId() != null && jdbc.update("UPDATE activity_pool_prize SET allocated = allocated - 1 WHERE pool_id = ? AND award_id = ? AND allocated > 0",
                    ticket.poolId(), ticket.awardId()) != 1) throw invalid("奖品名额计数不一致");
            jdbc.update("UPDATE activity_pool_ticket SET state = 'FAILED' WHERE user_id = ? AND order_id = ?", ticket.userId(), ticket.orderId());
        }));
    }

    /** Called inside the existing central reservation transaction. The whole pool was already held. */
    public void lockClaim(String claimId) {
        ActivityPool.Ticket snapshot = first(jdbc.query("SELECT * FROM activity_pool_ticket WHERE claim_id = ?", TICKET, claimId));
        if (snapshot == null) throw invalid("活动奖励预算快照缺失");
        poolLocked(snapshot.poolId());
        ticketLocked(snapshot.userId(), snapshot.orderId());
    }
    public void validateClaimHold(RewardClaim claim) {
        ActivityPool.Ticket ticket = first(jdbc.query("SELECT * FROM activity_pool_ticket WHERE claim_id = ?", TICKET, claim.getClaimId()));
        if (ticket == null || !ticket.userId().equals(claim.getUserId()) || !ticket.orderId().equals(claim.getOutBusinessNo())
                || !"STORED".equals(ticket.state()) || ticket.amount().compareTo(claim.getRewardCredit()) != 0
                || !find(ticket.activityId()).budgetId().equals(claim.getBudgetId())) throw invalid("活动奖励未被原奖池预算接受");
    }
    /** Called inside the same central transaction as the reward reservation terminal write. */
    public void settleClaim(String userId, String claimId, String source, String budgetId, BigDecimal amount, boolean granted) {
        ActivityPool.Ticket snapshot = first(jdbc.query("SELECT * FROM activity_pool_ticket WHERE claim_id = ?", TICKET, claimId));
        if (snapshot == null) throw invalid("活动奖励预算快照缺失");
        ActivityPool pool = poolLocked(snapshot.poolId());
        ActivityPool.Ticket ticket = ticketLocked(userId, snapshot.orderId());
        String target = granted ? "DELIVERED" : "DECLINED";
        if (!source.equals(ticket.orderId()) || !pool.budgetId().equals(budgetId) || amount.compareTo(ticket.amount()) != 0)
            throw invalid("活动奖励结算凭据冲突");
        if (target.equals(ticket.state())) return;
        if (!"STORED".equals(ticket.state())) throw invalid("活动奖励结算状态冲突");
        BigDecimal used = granted ? amount : BigDecimal.ZERO;
        if (jdbc.update("UPDATE reward_budget SET held_credit = held_credit - ?, used_credit = used_credit + ? WHERE budget_id = ? AND held_credit >= ?",
                ticket.upperAmount(), used, budgetId, ticket.upperAmount()) != 1) throw invalid("活动父预算预留不足");
        if (jdbc.update("UPDATE activity_prize_pool SET held_credit = held_credit - ?, used_credit = used_credit + ? WHERE pool_id = ? AND held_credit >= ?",
                ticket.upperAmount(), used, pool.poolId(), ticket.upperAmount()) != 1) throw invalid("奖池预算预留不足");
        jdbc.update("UPDATE activity_pool_ticket SET state = ? WHERE user_id = ? AND order_id = ?", target, userId, ticket.orderId());
    }

    public List<ActivityPool.Ticket> history(String userId) {
        return central(() -> jdbc.query("SELECT * FROM activity_pool_ticket WHERE user_id = ? ORDER BY order_time DESC, id DESC LIMIT 30", TICKET, userId));
    }
    public List<ActivityPool.Ticket> pending(int limit) {
        return central(() -> jdbc.query("""
                SELECT * FROM activity_pool_ticket WHERE state IN ('PREPARED','CREATING','ADMITTED','SNAPSHOT','STORED','FAILING') AND recovery_count < 8
                  AND next_recovery_time <= CURRENT_TIMESTAMP(3) ORDER BY next_recovery_time, id LIMIT ?
                """, TICKET, limit));
    }
    public void attempted(ActivityPool.Ticket ticket) {
        long delay = Math.min(1800L, 30L * (1L << Math.min(ticket.recoveryCount(), 6)));
        central(() -> jdbc.update("""
                UPDATE activity_pool_ticket SET recovery_count = recovery_count + 1,
                  next_recovery_time = TIMESTAMPADD(SECOND, ?, CURRENT_TIMESTAMP(3))
                WHERE user_id = ? AND order_id = ? AND recovery_count = ? AND state IN ('PREPARED','CREATING','ADMITTED','SNAPSHOT','STORED','FAILING')
                """, delay, ticket.userId(), ticket.orderId(), ticket.recoveryCount()));
    }
    private static LocalDateTime time(OffsetDateTime time) { return time.atZoneSameInstant(ActivityPoolRules.SITE_ZONE).toLocalDateTime(); }
    private static LocalDateTime legacyEnd(OffsetDateTime value) {
        LocalDateTime end = time(value);
        return end.getNano() == 0 ? end : end.withNano(0).plusSeconds(1);
    }
    private static String suffix() {
        String suffix = DBContextHolder.getTBKey();
        if (suffix == null || !suffix.matches("00[0-3]")) throw new IllegalStateException("Missing user table shard");
        return suffix;
    }
    private <T> T central(Supplier<T> action) { return DBRouterTemplate.executeOnDb(router, 0, action); }
    private void central(Runnable action) { DBRouterTemplate.executeOnDb(router, 0, action); }
    private <T> T user(String userId, Supplier<T> action) { return DBRouterTemplate.executeOnShard(router, userId, action); }
    private static <T> T first(List<T> rows) { return rows.isEmpty() ? null : rows.get(0); }
}
