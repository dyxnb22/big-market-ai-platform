package com.dyx.market.market.platform;

import com.dyx.market.domain.auth.service.IAuthService;
import com.dyx.market.market.reward.RewardClaim;
import com.dyx.market.market.reward.RewardRepository;
import com.dyx.market.middleware.db.router.DBContextHolder;
import com.dyx.market.middleware.db.router.strategy.IDBRouterStrategy;
import com.dyx.market.types.exception.AppException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

public class BudgetIntentsTest {
    private JdbcTemplate jdbc;
    private BudgetIntents budgets;
    private final RewardRepository.Rule rule=new RewardRepository.Rule(1,"游戏预算","game-budget",new BigDecimal("10"));
    @BeforeEach public void database() {
        var source=new JdbcDataSource();source.setURL("jdbc:h2:mem:budget_intents_"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000");
        jdbc=new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE reward_budget(budget_id VARCHAR(64) PRIMARY KEY,total_credit DECIMAL(20,6),held_credit DECIMAL(20,6) DEFAULT 0,used_credit DECIMAL(20,6) DEFAULT 0,state VARCHAR(16))");
        jdbc.execute("CREATE TABLE platform_reward_intent(intent_id VARCHAR(64) PRIMARY KEY,user_id VARCHAR(32),budget_id VARCHAR(64),input_hash CHAR(64),maximum_credit DECIMAL(20,6),rule_snapshot VARCHAR(2000),state VARCHAR(16),claim_id VARCHAR(32),accepted_at BIGINT)");
        jdbc.execute("CREATE TABLE reward_budget_reservation(operation_id VARCHAR(64) PRIMARY KEY,user_id VARCHAR(32),claim_id VARCHAR(32),budget_id VARCHAR(64),reward_credit DECIMAL(20,6),out_business_no VARCHAR(64),trade_name VARCHAR(32),state VARCHAR(16))");
        jdbc.update("INSERT INTO reward_budget(budget_id,total_credit,state) VALUES ('game-budget',20,'OPEN')");
        var store=new PlatformStore(source,mock(IDBRouterStrategy.class),new TransactionTemplate(new DataSourceTransactionManager(source)),mock(IAuthService.class),new ObjectMapper());
        budgets=new BudgetIntents(store);
    }
    @AfterEach public void clearRoute() { DBContextHolder.clear(); }
    private void held(String amount) { assertEquals(0,new BigDecimal(amount).compareTo(jdbc.queryForObject("SELECT held_credit FROM reward_budget",BigDecimal.class))); }
    private RewardClaim claim(String amount) {
        return RewardClaim.builder().userId("alice").claimId("claim1").operationId("claim1:1").budgetId("game-budget")
                .rewardCredit(new BigDecimal(amount)).outBusinessNo("reward_claim1").build();
    }
    @Test public void repeatingHoldAndReleaseDoesNotIncreaseOrReleaseTwice() {
        assertTrue(budgets.hold("original","alice",rule,new BigDecimal("12")));
        assertTrue(budgets.hold("original","alice",rule,new BigDecimal("12")));held("12");
        budgets.release("original");budgets.release("original");held("0");
        assertFalse(budgets.hold("original","alice",rule,new BigDecimal("12")));
    }
    @Test public void cancellationBeforeHoldCreatesTombstoneForTheOriginalIntent() {
        budgets.releaseOriginal("late","alice",rule,new BigDecimal("12"));
        assertFalse(budgets.hold("late","alice",rule,new BigDecimal("12")));held("0");
        assertThrows(AppException.class,()->budgets.hold("late","bob",rule,new BigDecimal("12")));
    }
    @Test public void transferReleasesOnlyUnusedUpperBoundAndRetainsTheDispatchedAward() {
        budgets.hold("original","alice",rule,new BigDecimal("12"));
        budgets.transfer("original",claim("8"));budgets.transfer("original",claim("8"));held("8");
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM reward_budget_reservation",Integer.class).intValue());
        budgets.release("original");held("8");
        var changed=claim("8");changed.setClaimId("another-claim");assertThrows(AppException.class,()->budgets.transfer("original",changed));held("8");
    }
    @Test public void changedRecipientOrOverUpperBoundCannotConvertAnIntent() {
        budgets.hold("original","alice",rule,new BigDecimal("12"));
        assertThrows(AppException.class,()->budgets.transfer("original",claim("12.000001")));
        var changed=claim("8");changed.setUserId("bob");assertThrows(AppException.class,()->budgets.transfer("original",changed));
        held("12");assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM reward_budget_reservation",Integer.class).intValue());
    }
    @Test public void concurrentLastBudgetHasOneAdmission() throws Exception {
        var pool=Executors.newFixedThreadPool(2);var start=new CountDownLatch(1);
        try {
            var a=pool.submit(()->{start.await();return budgets.hold("a","alice",rule,new BigDecimal("12"));});
            var b=pool.submit(()->{start.await();return budgets.hold("b","bob",rule,new BigDecimal("12"));});start.countDown();
            assertTrue(a.get(10,TimeUnit.SECONDS)!=b.get(10,TimeUnit.SECONDS));held("12");
        } finally {pool.shutdownNow();}
    }
    @Test public void decimalRepresentationDoesNotChangeAnAcceptedBudgetIntent() {
        budgets.hold("canonical","alice",rule,new BigDecimal("12"));
        assertTrue(budgets.hold("canonical","alice",rule,new BigDecimal("12.000000")));held("12");
    }
}
