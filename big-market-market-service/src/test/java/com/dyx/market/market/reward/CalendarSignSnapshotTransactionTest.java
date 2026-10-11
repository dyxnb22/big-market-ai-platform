package com.dyx.market.market.reward;

import com.dyx.market.types.util.JsonUtils;
import com.dyx.market.domain.rebate.event.SendRebateMessageEvent;
import com.dyx.market.domain.reward.model.RewardGrantMessage;
import com.dyx.market.infrastructure.adapter.port.LocalCalendarSignSnapshotPort;
import com.dyx.market.infrastructure.adapter.port.LocalRebateTaskOutboxPort;
import com.dyx.market.infrastructure.adapter.port.LocalRewardGrantOutboxPort;
import com.dyx.market.infrastructure.dao.ITaskDao;
import com.dyx.market.infrastructure.dao.IUserBehaviorRebateOrderDao;
import com.dyx.market.market.pool.ActivityPoolRepository;
import com.dyx.market.middleware.db.router.DBContextHolder;
import com.dyx.market.middleware.db.router.plugin.DynamicTableNamePlugin;
import com.dyx.market.middleware.db.router.strategy.IDBRouterStrategy;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * Real sign/reward Outbox adapters, Mapper SQL, table-name plugin and user transaction.
 * Disposable H2 receives only synthetic pending claims; no account balances or MQ are touched.
 */
public class CalendarSignSnapshotTransactionTest {
    private static final String USER = "sign-snapshot-user";
    private static final String DAY = "20261004";
    private JdbcTemplate jdbc;
    private RewardRepository rewards;

    @BeforeEach public void database() throws Exception {
        var source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:sign_snapshot_" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(source);
        Path repository = Path.of("").toAbsolutePath();
        while (!Files.exists(repository.resolve("docs/dev-ops/mysql/sql/big_market_01.sql"))) {
            repository = repository.getParent();
            if (repository == null) throw new IllegalStateException("Repository Docker DDL not found");
        }
        String users = Files.readString(repository.resolve("docs/dev-ops/mysql/sql/big_market_01.sql"));
        ddl(users, "user_behavior_rebate_order_000");
        ddl(users, "task");
        ddl(Files.readString(repository.resolve("docs/dev-ops/mysql/sql/z-reward-claims.sql")), "user_reward_claim");

        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setMapperLocations(new ClassPathResource("mybatis/mapper/mysql/user_behavior_rebate_order_mapper.xml"),
                new ClassPathResource("mybatis/mapper/mysql/task_mapper.xml"));
        factory.setPlugins(new DynamicTableNamePlugin());
        var sessions = new SqlSessionTemplate(factory.getObject());
        var taskDao = sessions.getMapper(ITaskDao.class);
        var orders = sessions.getMapper(IUserBehaviorRebateOrderDao.class);
        var router = mock(IDBRouterStrategy.class);
        doAnswer(call -> { DBContextHolder.setDBKey("01"); DBContextHolder.setTBKey("000"); return null; })
                .when(router).doRouter(anyString());
        doAnswer(call -> { DBContextHolder.clear(); return null; }).when(router).clear();
        var rebateOutbox = new LocalRebateTaskOutboxPort();
        ReflectionTestUtils.setField(rebateOutbox, "taskDao", taskDao);
        var events = new SendRebateMessageEvent();
        ReflectionTestUtils.setField(events, "topic", "send_rebate");
        var snapshots = new LocalCalendarSignSnapshotPort(orders, rebateOutbox, events, router);
        rewards = new RewardRepository(source, router,
                new TransactionTemplate(new DataSourceTransactionManager(source)),
                new LocalRewardGrantOutboxPort(taskDao), snapshots, mock(ActivityPoolRepository.class));
    }

    private void ddl(String original, String table) {
        var matcher = Pattern.compile("(?is)CREATE TABLE(?: IF NOT EXISTS)? `" + table + "` \\(.*?\\) ENGINE=.*?;").matcher(original);
        assertTrue(matcher.find(), "Frozen Docker DDL includes " + table);
        String ddl = matcher.group().replaceFirst("(?is)\\) ENGINE=.*?;", ")")
                .replaceAll("(?i)\\s+COMMENT\\s+'[^']*'", "")
                .replaceAll("(?i)\\s+unsigned| CHARACTER SET \\w+| COLLATE \\w+", "")
                .replaceAll("(?i)\\b(int|bigint)\\(\\d+\\)", "$1")
                .replaceAll("(?is),\\s*KEY `[^`]+` \\([^)]*\\)", "");
        jdbc.execute(ddl);
    }
    private RewardClaim claim(String credit, Long sku) {
        String id = "0123456789abcdef0123456789abcdef";
        String source = USER + "_integral_" + DAY;
        jdbc.update("""
                INSERT INTO user_reward_claim(claim_id,user_id,task_id,scope_key,window_key,rule_version,
                    budget_id,reward_credit,source_reference,out_business_no,trade_name,holding_threshold,
                    sign_quota_sku,attempt,operation_id,state,last_error)
                VALUES (?,?,'daily_sign','global',?,1,'daily_sign_20261004',?,?,?,'REBATE',500,?,1,?,'prepared','original marker')
                """, id, USER, DAY, new BigDecimal(credit), DAY, source, sku, id + ":1");
        return rewards.find(USER, id);
    }
    private void original(String type, String config) {
        jdbc.update("""
                INSERT INTO user_behavior_rebate_order_000(user_id,order_id,behavior_type,rebate_desc,
                    rebate_type,rebate_config,out_business_no,biz_id)
                VALUES (?,?,'sign','Original fixture',?,?,?,?)
                """, USER, "sku".equals(type) ? "sku-original" : "p-original", type, config, DAY, USER + "_" + type + "_" + DAY);
    }
    private List<Map<String, Object>> originalRows() {
        return jdbc.queryForList("SELECT * FROM user_behavior_rebate_order_000 ORDER BY rebate_type");
    }
    private int topic(String name) { return jdbc.queryForObject("SELECT COUNT(*) FROM task WHERE topic=?", Integer.class, name); }
    private void rolledBack(RewardClaim claim, List<Map<String, Object>> before) {
        assertEquals("prepared", rewards.find(USER, claim.getClaimId()).getState());
        assertEquals("original marker", rewards.find(USER, claim.getClaimId()).getLastError());
        assertNull(jdbc.queryForObject("SELECT last_dispatch_time FROM user_reward_claim WHERE claim_id=?",
                java.sql.Timestamp.class, claim.getClaimId()));
        assertEquals(before, originalRows());
        assertEquals(Integer.valueOf(0), jdbc.queryForObject("SELECT COUNT(*) FROM task", Integer.class));
    }

    @Test public void newSnapshotPersistsOnePSourceOneSkuSourceAndOnlyTheirCorrectOutboxes() {
        var claim = claim("20", 9901L);
        rewards.stageDispatch(claim);
        assertEquals("dispatching", rewards.find(USER, claim.getClaimId()).getState());
        assertEquals(2, originalRows().size());
        assertEquals(1, topic(RewardGrantMessage.TOPIC));
        assertEquals(1, topic("send_rebate"));
        String skuMessage = jdbc.queryForObject("SELECT message FROM task WHERE topic='send_rebate'", String.class);
        var data = JsonUtils.parseTree(skuMessage).path("data");
        assertEquals("sku", JsonUtils.text(data, "rebateType"));
        assertEquals("9901", JsonUtils.text(data, "rebateConfig"));
        assertEquals(USER + "_sku_" + DAY, JsonUtils.text(data, "bizId"));
        rewards.stageDispatch(claim);
        assertEquals(1, topic("send_rebate"));
        assertEquals(1, topic(RewardGrantMessage.TOPIC));
    }

    @Test public void conflictingOriginalPRejectsDispatchAndLeavesOriginalPAndSkuRowsUntouched() {
        original("integral", "20.000000");
        original("sku", "9901");
        var before = originalRows();
        var claim = claim("21", 9901L);
        assertThrows(IllegalStateException.class, () -> rewards.stageDispatch(claim));
        rolledBack(claim, before);
    }

    @Test public void conflictingOriginalSkuRollsBackTheNewPRowAndClaimBeforeAnyOutboxIsCommitted() {
        original("sku", "9902");
        var before = originalRows();
        var claim = claim("20", 9901L);
        assertThrows(IllegalStateException.class, () -> rewards.stageDispatch(claim));
        rolledBack(claim, before);
        assertEquals(Integer.valueOf(0), jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_behavior_rebate_order_000 WHERE rebate_type='integral'", Integer.class));
    }

    @Test public void semanticallyEqualOriginalAmountKeepsOriginalTextAndNeverRepublishesSku() {
        original("integral", "20.000000");
        original("sku", "9901");
        var before = originalRows();
        var claim = claim("20.00", 9901L);
        rewards.stageDispatch(claim);
        rewards.stageDispatch(claim);
        assertEquals(before, originalRows());
        assertEquals("dispatching", rewards.find(USER, claim.getClaimId()).getState());
        assertEquals(1, topic(RewardGrantMessage.TOPIC));
        assertEquals(0, topic("send_rebate"));
    }

    @Test public void sameDailySnapshotOnNewPAttemptKeepsSkuOutboxSingleAndSeparatesOnlyPAttempt() {
        var claim = claim("20", 9901L);
        rewards.stageDispatch(claim);
        var before = originalRows();
        rewards.confirmClaim(USER, claim.getClaimId(), claim.getOperationId(), false, null, "Controlled rejected P receipt");
        var retry = rewards.retryDeclined(claim);
        assertEquals(2, retry.getAttempt());
        assertNotEquals(claim.getOperationId(), retry.getOperationId());
        rewards.stageDispatch(retry);
        rewards.stageDispatch(retry);
        assertEquals(before, originalRows());
        assertEquals(1, topic("send_rebate"));
        assertEquals(2, topic(RewardGrantMessage.TOPIC));
        var operations = jdbc.queryForList("SELECT message FROM task WHERE topic=? ORDER BY id", String.class, RewardGrantMessage.TOPIC)
                .stream().map(message -> JsonUtils.text(JsonUtils.parseTree(message).path("data"), "operationId")).toList();
        assertEquals(List.of(claim.getOperationId(), retry.getOperationId()), operations);
    }

    @AfterEach public void clearRouter() { DBContextHolder.clear(); }
}
