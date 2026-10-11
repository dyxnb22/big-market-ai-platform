package com.dyx.market.market.pool;

import com.dyx.market.domain.reward.port.IRewardGrantOutboxPort;
import com.dyx.market.domain.rebate.adapter.port.ICalendarSignSnapshotPort;
import com.dyx.market.domain.strategy.model.entity.RaffleAwardEntity;
import com.dyx.market.domain.strategy.model.valobj.StrategyAwardStockKeyVO;
import com.dyx.market.infrastructure.dao.IUserAwardRecordDao;
import com.dyx.market.market.reward.RewardApplicationService;
import com.dyx.market.market.reward.RewardClaim;
import com.dyx.market.market.reward.RewardRepository;
import com.dyx.market.middleware.db.router.DBContextHolder;
import com.dyx.market.middleware.db.router.strategy.IDBRouterStrategy;
import com.dyx.market.trigger.api.IAccountRewardGrantService;
import com.dyx.market.trigger.api.dto.ActivityPoolDraftRequestDTO;
import com.dyx.market.trigger.api.dto.CreditRewardGrantReceiptResponseDTO;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.trigger.api.support.RewardGrantCommands;
import com.dyx.market.types.exception.AppException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

/** Executes real repository SQL on three distinct databases; H2 does not replace MySQL runtime acceptance. */
public class ActivityPoolRepositoryTest {
    private static final long ID = 900000001L;
    private final Map<String, JdbcTemplate> shards = new HashMap<>();
    private ActivityPoolRepository pools;
    private RewardRepository rewards;
    private JdbcTemplate central;
    private JdbcTemplate routed;
    private ActivityPool pool;

    @BeforeEach public void setup() throws Exception {
        Map<Object, Object> sources = new HashMap<>();
        String run = UUID.randomUUID().toString();
        for (String key : List.of("00", "01", "02")) {
            DataSource source = new DriverManagerDataSource("jdbc:h2:mem:" + run + key + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000", "sa", "");
            sources.put(key, source); shards.put(key, new JdbcTemplate(source));
        }
        AbstractRoutingDataSource source = new AbstractRoutingDataSource() {
            @Override protected Object determineCurrentLookupKey() { return DBContextHolder.getDBKey(); }
        };
        source.setTargetDataSources(sources); source.setDefaultTargetDataSource(sources.get("00")); source.afterPropertiesSet();
        IDBRouterStrategy router = mock(IDBRouterStrategy.class);
        doAnswer(i -> { DBContextHolder.setDBKey(String.format("%02d", i.getArgument(0, Integer.class))); return null; }).when(router).setDBKey(anyInt());
        doAnswer(i -> { DBContextHolder.setDBKey(i.getArgument(0, String.class).endsWith("2") ? "02" : "01"); DBContextHolder.setTBKey("000"); return null; }).when(router).doRouter(anyString());
        doAnswer(i -> { DBContextHolder.clear(); return null; }).when(router).clear();
        central = shards.get("00"); routed = new JdbcTemplate(source);
        ddl(central, "big_market.sql", "award", "strategy", "strategy_award", "raffle_activity", "raffle_activity_count", "raffle_activity_sku", "rule_tree", "rule_tree_node", "rule_tree_node_line");
        ddl(central, "z-reward-claims.sql", "reward_budget", "reward_budget_reservation");
        ddl(central, "z-reconcile-tables.sql", "strategy_award_stock_decrement_ledger");
        ddl(central, "z-reward-prize-pools.sql", "activity_prize_pool", "activity_pool_prize", "activity_pool_ticket", "activity_pool_audit");
        for (String key : List.of("01", "02")) {
            ddl(shards.get(key), "z-reward-claims.sql", "user_reward_claim");
            ddl(shards.get(key), "big_market_01.sql", "user_award_record_000");
            shards.get(key).execute("CREATE TABLE test_outbox (operation_id VARCHAR(64) PRIMARY KEY)");
        }
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        pools = new ActivityPoolRepository(source, router, tx);
        IRewardGrantOutboxPort outbox = message -> routed.update("INSERT INTO test_outbox VALUES (?)", message.getOperationId());
        rewards = new RewardRepository(source, router, tx, outbox, mock(ICalendarSignSnapshotPort.class), pools);
        central.update("INSERT INTO reward_budget (budget_id,total_credit) VALUES ('pool_test',100)");
        pool = pools.create(draft());
    }
    private static void ddl(JdbcTemplate jdbc, String file, String... tables) throws Exception {
        String text = Files.readString(Path.of("..", "docs", "dev-ops", "mysql", "sql", file));
        for (String table : tables) {
            var m = Pattern.compile("CREATE TABLE(?: IF NOT EXISTS)? `" + table + "` \\([\\s\\S]*?\\) ENGINE=[^;]*;", Pattern.CASE_INSENSITIVE).matcher(text);
            assertTrue(m.find(), "DDL missing for " + table);
            String sql = m.group().replaceAll("(?i)\\) ENGINE=[\\s\\S]*", ")")
                    .replaceAll("(?i) CHARACTER SET \\w+| COLLATE \\w+| UNSIGNED", "")
                    .replaceAll("(?i) COMMENT '[^']*'", "")
                    .replaceAll("(?i)(tinyint|smallint|bigint|int)\\([0-9]+\\)", "$1");
            jdbc.execute(sql);
        }
    }
    static ActivityPoolDraftRequestDTO draft() {
        var d = new ActivityPoolDraftRequestDTO();
        d.setActivityId(ID); d.setStrategyId(ID); d.setSku(ID); d.setVersion(1);
        d.setTitle("bounded pool"); d.setDescription("two finite prizes"); d.setBudgetId("pool_test");
        var now = OffsetDateTime.now(ActivityPoolRules.SITE_ZONE);
        d.setDisplayFrom(now.minusMinutes(1)); d.setOpensAt(now.plusMinutes(10)); d.setClosesAt(now.plusDays(1)); d.setDisplayUntil(now.plusDays(2));
        d.setPerUserLimit(1); d.setPerDayLimit(1); d.setEntryCredit(BigDecimal.TEN); d.setFallbackAwardId(900000002);
        List<ActivityPoolDraftRequestDTO.Prize> prizes = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            var p = new ActivityPoolDraftRequestDTO.Prize(); p.setAwardId(900000001 + i); p.setTitle("prize " + i);
            p.setStock(2); p.setMinimumCredit(i == 0 ? 15 : 5); p.setMaximumCredit(i == 0 ? 20 : 10);
            p.setProbability(new BigDecimal(i == 0 ? "0.25" : "0.75")); prizes.add(p);
        }
        d.setPrizes(prizes); return d;
    }
    @Test public void legacySecondPrecisionWindowContainsTheExactPoolWindow() {
        var draft = draft();
        draft.setActivityId(ID + 100); draft.setStrategyId(ID + 100); draft.setSku(ID + 100);
        draft.getPrizes().forEach(p -> p.setAwardId(p.getAwardId() + 100));
        draft.setFallbackAwardId(900000102);
        draft.setOpensAt(OffsetDateTime.parse("2030-10-03T16:45:42.779+08:00"));
        draft.setClosesAt(OffsetDateTime.parse("2030-10-03T17:00:30.221+08:00"));
        draft.setDisplayFrom(draft.getOpensAt().minusMinutes(1));
        draft.setDisplayUntil(draft.getClosesAt().plusMinutes(1));
        var created = pools.create(draft);
        var dates = central.queryForMap("SELECT begin_date_time, end_date_time FROM raffle_activity WHERE activity_id = ?", ID + 100);
        var begin = ((java.sql.Timestamp) dates.get("begin_date_time")).toLocalDateTime();
        var end = ((java.sql.Timestamp) dates.get("end_date_time")).toLocalDateTime();
        assertEquals(created.opensAt().withNano(0), begin);
        assertEquals(created.closesAt().withNano(0).plusSeconds(1), end);
        assertEquals(draft.getOpensAt().toLocalDateTime(), created.opensAt());
        assertEquals(draft.getClosesAt().toLocalDateTime(), created.closesAt());
    }
    private void open() {
        pools.allocate(ID); pools.publish(ID);
        central.update("UPDATE activity_prize_pool SET opens_at = ?", java.sql.Timestamp.valueOf(java.time.LocalDateTime.now(ActivityPoolRules.SITE_ZONE).minusMinutes(1)));
        pool = pools.find(ID);
    }
    private ActivityPool.Ticket prize(String user) {
        var ticket = pools.begin(user, ID, "stable-request");
        assertTrue(pools.startPartake(ticket)); pools.admitted(ticket);
        var order = ActivityPoolRepository.order(ticket);
        pools.freeze(order, RaffleAwardEntity.builder().awardId(900000001).stockReserved(true)
                .stockReservation(StrategyAwardStockKeyVO.builder().strategyId(ID).awardId(900000001)
                        .reservationId(ticket.orderId()).lockSurplus(1L).build()).build());
        ticket = pools.byOrder(user, ticket.orderId());
        shards.get(user.endsWith("2") ? "02" : "01").update("""
            INSERT INTO user_award_record_000 (user_id,activity_id,strategy_id,order_id,award_id,award_title,award_time,award_state)
            VALUES (?,?,?,?,?,? ,CURRENT_TIMESTAMP,'create')
            """, user, ID, ID, ticket.orderId(), ticket.awardId(), ticket.awardTitle());
        pools.stored(ticket);
        return pools.byOrder(user, ticket.orderId());
    }
    private void amount(String column, String expected) {
        assertEquals(0, new BigDecimal(expected).compareTo(central.queryForObject("SELECT " + column + " FROM reward_budget WHERE budget_id='pool_test'", BigDecimal.class)));
    }
    @Test public void poolHoldAndPrizeSettlementAreIdempotentWithoutDoubleReservation() {
        open(); pools.allocate(ID); amount("held_credit", "60");
        var ticket = prize("user2"); var claim = rewards.createPoolPrize(pool, ticket);
        assertTrue(rewards.reserve(claim)); assertTrue(rewards.reserve(claim)); amount("held_credit", "60");
        rewards.stageDispatch(claim); rewards.stageDispatch(claim);
        assertEquals(Integer.valueOf(1), shards.get("02").queryForObject("SELECT COUNT(*) FROM test_outbox", Integer.class));
        assertEquals(Integer.valueOf(0), shards.get("01").queryForObject("SELECT COUNT(*) FROM user_reward_claim", Integer.class));
        assertEquals(ticket.orderId(), rewards.command("user2", claim.getClaimId(), claim.getOperationId()).getOutBusinessNo());
        rewards.settleBudget("user2", claim.getClaimId(), claim.getOperationId(), true);
        rewards.settleBudget("user2", claim.getClaimId(), claim.getOperationId(), true);
        amount("held_credit", "40"); amount("used_credit", ticket.amount().toPlainString());
        pools.close(ID); pools.close(ID); amount("held_credit", "0"); amount("used_credit", ticket.amount().toPlainString());
    }
    @Test public void unknownAccountReplyRetainsHoldUntilOriginalReceiptIsConfirmed() {
        open(); var ticket = prize("user1"); var claim = rewards.createPoolPrize(pool, ticket);
        rewards.reserve(claim); rewards.stageDispatch(claim);
        var account = mock(IAccountRewardGrantService.class);
        var app = new RewardApplicationService(rewards, mock(IUserAwardRecordDao.class));
        ReflectionTestUtils.setField(app, "account", account); ReflectionTestUtils.setField(app, "storageEnabled", true);
        var command = rewards.command("user1", claim.getClaimId(), claim.getOperationId());
        var receipt = CreditRewardGrantReceiptResponseDTO.builder().userId("user1").operationId(claim.getOperationId())
                .state("SUCCESS").outBusinessNo(ticket.orderId()).amount(ticket.amount()).orderId("credit000001")
                .inputHash(RewardGrantCommands.fingerprint(command)).build();
        when(account.query("user1", claim.getOperationId())).thenThrow(new IllegalStateException("lost reply"))
                .thenReturn(Response.<CreditRewardGrantReceiptResponseDTO>builder().code("0000").data(receipt).build());
        assertThrows(IllegalStateException.class, () -> app.confirm("user1", claim.getClaimId(), claim.getOperationId()));
        amount("held_credit", "60"); assertEquals("STORED", pools.byOrder("user1", ticket.orderId()).state());
        assertTrue(app.confirm("user1", claim.getClaimId(), claim.getOperationId()));
        assertTrue(app.confirm("user1", claim.getClaimId(), claim.getOperationId()));
        amount("held_credit", "40"); assertEquals("delivered", rewards.find("user1", claim.getClaimId()).getState());
        assertEquals("completed", shards.get("01").queryForObject("SELECT award_state FROM user_award_record_000", String.class));
    }
    @Test public void inFlightAdmissionsFenceClosureAndReplayWorksAfterPause() {
        open(); var t = pools.begin("user1", ID, "original"); pools.pause(ID, true);
        assertThrows(AppException.class, () -> pools.close(ID)); amount("held_credit", "60");
        assertEquals(t.orderId(), pools.begin("user1", ID, "original").orderId());
        assertThrows(AppException.class, () -> pools.begin("user2", ID, "new"));
        assertTrue(pools.startPartake(t)); assertFalse(pools.startPartake(t));
        assertThrows(AppException.class, () -> pools.close(ID));
    }
    @Test public void concurrentAdmissionCannotExceedPersonalLimit() throws Exception {
        open(); var executor = Executors.newFixedThreadPool(2); var start = new CountDownLatch(1);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (String request : List.of("one", "two")) results.add(executor.submit(() -> {
                start.await(); try { pools.begin("user1", ID, request); return true; } catch (AppException e) { return false; }
            }));
            start.countDown(); int accepted = 0;
            for (var result : results) if (result.get(15, TimeUnit.SECONDS)) accepted++;
            assertEquals(1, accepted); assertEquals(1, pools.history("user1").size());
        } finally { executor.shutdownNow(); }
    }
    @Test public void fallbackCanOnlyReuseAnExhaustedReservationWithoutAcquiredStock() throws Exception {
        var config = new org.apache.ibatis.session.Configuration();
        config.setEnvironment(new org.apache.ibatis.mapping.Environment("test", new org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory(), central.getDataSource()));
        try (var input = Files.newInputStream(Path.of("src/main/resources/mybatis/mapper/mysql/strategy_award_stock_decrement_ledger_mapper.xml"))) {
            new org.apache.ibatis.builder.xml.XMLMapperBuilder(input, config, "stock-mapper", config.getSqlFragments()).parse();
        }
        var factory = new org.apache.ibatis.session.SqlSessionFactoryBuilder().build(config);
        central.update("INSERT INTO strategy_award_stock_decrement_ledger (reservation_id,strategy_id,award_id,status,lock_surplus) VALUES ('empty',?,1,'released',NULL),('acquired',?,1,'released',0),('used',?,1,'applied',0)", ID, ID, ID);
        try (var session = factory.openSession(true)) {
            var dao = session.getMapper(com.dyx.market.infrastructure.dao.IStrategyAwardStockDecrementLedgerDao.class);
            for (String id : List.of("empty", "acquired", "used")) {
                var ledger = com.dyx.market.infrastructure.dao.po.StrategyAwardStockDecrementLedger.builder()
                        .reservationId(id).strategyId(ID).awardId(2).build();
                assertEquals(id.equals("empty") ? 1 : 0, dao.resetUnallocatedReservation(ledger));
            }
            assertEquals(Integer.valueOf(2), dao.queryByReservationId("empty").getAwardId());
            assertEquals(Integer.valueOf(1), dao.queryByReservationId("acquired").getAwardId());
        }
    }
    @Test public void publicationRequiresExactProbabilityFiniteFallbackAndFutureWindow() {
        var bad = draft(); bad.getPrizes().get(0).setProbability(new BigDecimal("0.26"));
        assertThrows(AppException.class, () -> ActivityPoolRules.validate(bad));
        bad.getPrizes().get(0).setProbability(new BigDecimal("0.25")); bad.setFallbackAwardId(999999999);
        assertThrows(AppException.class, () -> ActivityPoolRules.validate(bad));
        central.update("UPDATE activity_prize_pool SET opens_at = ?", java.sql.Timestamp.valueOf(java.time.LocalDateTime.now(ActivityPoolRules.SITE_ZONE).minusMinutes(1)));
        assertThrows(AppException.class, () -> pools.allocate(ID)); amount("held_credit", "0");
    }

    @Test public void outboxFailureRollsBackTheUserClaimTransition() {
        open(); var ticket = prize("user1"); var claim = rewards.createPoolPrize(pool, ticket);
        rewards.reserve(claim);
        IRewardGrantOutboxPort original = (IRewardGrantOutboxPort) ReflectionTestUtils.getField(rewards, "outbox");
        ReflectionTestUtils.setField(rewards, "outbox", (IRewardGrantOutboxPort) message -> { throw new IllegalStateException("outbox unavailable"); });
        assertThrows(IllegalStateException.class, () -> rewards.stageDispatch(claim));
        assertEquals("prepared", rewards.find("user1", claim.getClaimId()).getState()); amount("held_credit", "60");
        ReflectionTestUtils.setField(rewards, "outbox", original); rewards.stageDispatch(claim);
        assertEquals(Integer.valueOf(1), shards.get("01").queryForObject("SELECT COUNT(*) FROM test_outbox", Integer.class));
    }

    @Test public void rejectionReleasesTheUpperBoundAndCannotStartAnotherPrizeAttempt() {
        open(); var ticket = prize("user1"); var claim = rewards.createPoolPrize(pool, ticket);
        rewards.reserve(claim); rewards.stageDispatch(claim);
        rewards.settleBudget("user1", claim.getClaimId(), claim.getOperationId(), false);
        rewards.settleBudget("user1", claim.getClaimId(), claim.getOperationId(), false);
        amount("held_credit", "40"); amount("used_credit", "0");
        assertThrows(AppException.class, () -> rewards.retryDeclined(claim));
        assertThrows(AppException.class, () -> rewards.settleBudget("user1", claim.getClaimId(), claim.getOperationId(), true));
    }
}
