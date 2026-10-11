package com.dyx.market.market.platform;

import com.dyx.market.market.reward.RewardRepository;
import com.dyx.market.middleware.db.router.DBContextHolder;
import com.dyx.market.middleware.db.router.strategy.IDBRouterStrategy;
import com.dyx.market.domain.auth.service.IAuthService;
import com.dyx.market.trigger.api.dto.AssetBalanceDTO;
import com.dyx.market.trigger.api.dto.AssetReceiptDTO;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import java.math.BigDecimal;
import java.time.*;
import java.util.Map;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Transactional start-day regression; account RPC and clock are controlled contracts. */
public class GameStartDayTest {
    private JdbcTemplate jdbc;
    private GameService service;
    private MarketAssets assets;
    private final MutableClock clock=new MutableClock();
    private static final class MutableClock extends Clock {
        long millis;
        public ZoneId getZone(){return ZoneOffset.UTC;}
        public Clock withZone(ZoneId zone){return this;}
        public Instant instant(){return Instant.ofEpochMilli(millis);}
        public long millis(){return millis;}
    }
    @BeforeEach public void setup(){
        var source=new JdbcDataSource();source.setURL("jdbc:h2:mem:game_day_"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        jdbc=new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE user_game_owner(user_id VARCHAR(32) PRIMARY KEY,active_game VARCHAR(64))");
        jdbc.execute("CREATE TABLE user_game_day(user_id VARCHAR(32),day_key CHAR(8),started_count INT DEFAULT 0,PRIMARY KEY(user_id,day_key))");
        jdbc.execute("CREATE TABLE workflow_recovery(recovery_owner VARCHAR(32),object_id VARCHAR(64),attempts INT DEFAULT 0,next_at BIGINT DEFAULT 0,manual_pending BOOLEAN DEFAULT false,last_error VARCHAR(128),PRIMARY KEY(recovery_owner,object_id))");
        jdbc.execute("""
            CREATE TABLE user_game(game_id VARCHAR(64) PRIMARY KEY,user_id VARCHAR(32),request_id VARCHAR(64),input_hash CHAR(64),day_key CHAR(8),state VARCHAR(24),
            original_board VARCHAR(2000),board VARCHAR(2000),asset_request VARCHAR(10000),rule_snapshot VARCHAR(2000),reward_intent VARCHAR(64),
            move_sequence INT DEFAULT 0,pairs_cleared INT DEFAULT 0,accepted_at BIGINT,started_at BIGINT,deadline BIGINT,ended_at BIGINT,result VARCHAR(16),
            result_credit DECIMAL(20,6),claim_id VARCHAR(32),UNIQUE(user_id,request_id))
            """);
        var store=new PlatformStore(source,mock(IDBRouterStrategy.class),new TransactionTemplate(new DataSourceTransactionManager(source)),mock(IAuthService.class),new ObjectMapper());
        assets=mock(MarketAssets.class);var rewards=mock(OwnerRewardService.class);var budgets=mock(BudgetIntents.class);
        when(rewards.rule("game_prize")).thenReturn(new RewardRepository.Rule(1,"game","budget",new BigDecimal("12.000000")));
        when(budgets.hold(anyString(),anyString(),any(),any())).thenReturn(true);
        when(assets.balance("alice")).thenReturn(AssetBalanceDTO.builder().availableGameCredit(new BigDecimal("40")).availableCredit(new BigDecimal("100")).build());
        when(assets.reserve(any())).thenReturn(AssetReceiptDTO.builder().state("READY").build());
        when(assets.activate(any())).thenAnswer(call->{clock.millis=Instant.parse("2026-10-03T16:00:05Z").toEpochMilli();return AssetReceiptDTO.builder().state("ACTIVE").build();});
        when(assets.query(any())).thenReturn(AssetReceiptDTO.builder().state("ACTIVE").build());
        when(assets.finish(any(),any(),any())).thenReturn(AssetReceiptDTO.builder().state("SETTLED").build());
        clock.millis=Instant.parse("2026-10-03T15:59:50Z").toEpochMilli();
        service=new GameService(store,assets,rewards,budgets,clock);ReflectionTestUtils.setField(service,"enabled",true);
    }
    @AfterEach public void clear(){DBContextHolder.clear();}
    @Test public void acceptedBeforeMidnightOccupiesOnlyTheActualStartDay(){
        var game=(Map<?,?>)service.start("alice",new GameService.Start("cross-midnight",false));
        assertEquals("RUNNING",game.get("state"));assertEquals("20261004",game.get("day_key"));
        assertEquals(Integer.valueOf(0),jdbc.queryForObject("SELECT started_count FROM user_game_day WHERE day_key='20261003'",Integer.class));
        assertEquals(Integer.valueOf(1),jdbc.queryForObject("SELECT started_count FROM user_game_day WHERE day_key='20261004'",Integer.class));
        assertEquals(Instant.parse("2026-10-03T16:00:05Z").toEpochMilli(),((Number)game.get("started_at")).longValue());
    }
    @Test public void nextDayAlreadyFullReleasesOriginalActivatedSourcesWithoutStarting(){
        jdbc.update("INSERT INTO user_game_day VALUES ('alice','20261004',2)");
        var game=(Map<?,?>)service.start("alice",new GameService.Start("full-next-day",false));
        assertEquals("CANCELLED",game.get("state"));assertNull(game.get("started_at"));
        assertEquals(Integer.valueOf(2),jdbc.queryForObject("SELECT started_count FROM user_game_day WHERE day_key='20261004'",Integer.class));
        assertEquals(Integer.valueOf(0),jdbc.queryForObject("SELECT started_count FROM user_game_day WHERE day_key='20261003'",Integer.class));
        verify(assets).finish(any(),eq(BigDecimal.ZERO),eq(BigDecimal.ZERO));verify(assets,never()).cancel(any());
        assertNull(jdbc.queryForObject("SELECT active_game FROM user_game_owner WHERE user_id='alice'",String.class));
    }
}
