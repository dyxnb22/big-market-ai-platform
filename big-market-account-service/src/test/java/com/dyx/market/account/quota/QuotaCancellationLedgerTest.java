package com.dyx.market.account.quota;

import com.dyx.market.infrastructure.adapter.repository.ActivityQuotaLedgerSupport;
import com.dyx.market.infrastructure.dao.IRaffleActivityAccountDao;
import com.dyx.market.infrastructure.dao.IRaffleActivityAccountDayDao;
import com.dyx.market.infrastructure.dao.IRaffleActivityAccountMonthDao;
import com.dyx.market.infrastructure.dao.IRaffleQuotaDecrementLedgerDao;
import com.dyx.market.infrastructure.dao.po.RaffleActivityAccountDay;
import com.dyx.market.infrastructure.dao.po.RaffleActivityAccountMonth;
import com.dyx.market.middleware.db.router.DBContextHolder;
import com.dyx.market.middleware.db.router.plugin.DynamicTableNamePlugin;
import com.dyx.market.middleware.db.router.strategy.IDBRouterStrategy;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** Actual account Mapper SQL and transactions with Docker table constraints.
 * H2 substitutes FOR UPDATE for unsupported FOR SHARE; live MySQL must verify lock modes separately.
 * The real table-name plugin runs, while the router selects one test shard rather than real MySQL nodes. */
public class QuotaCancellationLedgerTest {
    private static final String USER = "quota-cancel-user";
    private static final long ACTIVITY = 100401L;
    private JdbcTemplate jdbc;
    private ActivityQuotaLedgerSupport support;
    private String month, day;

    @BeforeEach public void database() throws Exception {
        var source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:quota_cancel_" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000;NON_KEYWORDS=MONTH,DAY");
        jdbc = new JdbcTemplate(source);
        Path repository = Path.of("").toAbsolutePath();
        while (!Files.exists(repository.resolve("docs/dev-ops/mysql/sql/big_market_01.sql"))) repository = repository.getParent();
        String accounts = Files.readString(repository.resolve("docs/dev-ops/mysql/sql/big_market_01.sql"));
        ddl(accounts, "raffle_activity_account");
        ddl(accounts, "raffle_activity_account_month");
        ddl(accounts, "raffle_activity_account_day");
        ddl(Files.readString(repository.resolve("docs/dev-ops/mysql/sql/z-reconcile-tables.sql")),
                "raffle_quota_decrement_ledger_000");

        String[] mappers = {"raffle_activity_account_mapper.xml", "raffle_activity_account_month_mapper.xml",
                "raffle_activity_account_day_mapper.xml", "raffle_quota_decrement_ledger_mapper.xml"};
        Resource[] resources = new Resource[mappers.length];
        for (int index = 0; index < mappers.length; index++) {
            var original = new ClassPathResource("mybatis/mapper/mysql/" + mappers[index]);
            String xml = new String(original.getInputStream().readAllBytes(), StandardCharsets.UTF_8)
                    .replace("for share", "for update");
            resources[index] = new ByteArrayResource(xml.getBytes(StandardCharsets.UTF_8), mappers[index]);
        }
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setMapperLocations(resources);
        factory.setPlugins(new DynamicTableNamePlugin());
        var sessions = new SqlSessionTemplate(factory.getObject());
        var router = mock(IDBRouterStrategy.class);
        doAnswer(call -> { DBContextHolder.setDBKey("01"); DBContextHolder.setTBKey("000"); return null; })
                .when(router).doRouter(anyString());
        doAnswer(call -> { DBContextHolder.clear(); return null; }).when(router).clear();
        support = new ActivityQuotaLedgerSupport();
        ReflectionTestUtils.setField(support, "raffleActivityAccountDao", sessions.getMapper(IRaffleActivityAccountDao.class));
        ReflectionTestUtils.setField(support, "raffleActivityAccountMonthDao", sessions.getMapper(IRaffleActivityAccountMonthDao.class));
        ReflectionTestUtils.setField(support, "raffleActivityAccountDayDao", sessions.getMapper(IRaffleActivityAccountDayDao.class));
        ReflectionTestUtils.setField(support, "raffleQuotaDecrementLedgerDao", sessions.getMapper(IRaffleQuotaDecrementLedgerDao.class));
        ReflectionTestUtils.setField(support, "transactionTemplate", new TransactionTemplate(new DataSourceTransactionManager(source)));
        ReflectionTestUtils.setField(support, "dbRouter", router);
        month = RaffleActivityAccountMonth.currentMonth(); day = RaffleActivityAccountDay.currentDay();
        account(USER, ACTIVITY, 4);
    }

    private void ddl(String original, String table) {
        var matcher = Pattern.compile("(?is)CREATE TABLE(?: IF NOT EXISTS)? `" + table + "` \\(.*?\\) ENGINE=.*?;").matcher(original);
        assertTrue(matcher.find(), "Frozen Docker DDL includes " + table);
        String ddl = matcher.group().replaceFirst("(?is)\\) ENGINE=.*?;", ")")
                .replaceAll("(?i)\\s+COMMENT\\s+'[^']*'", "")
                .replaceAll("(?i)\\s+unsigned", "")
                .replaceAll("(?i)\\b(int|bigint)\\(\\d+\\)", "$1")
                .replaceAll("(?is),\\s*KEY `[^`]+` \\([^)]*\\)", "");
        jdbc.execute(ddl);
    }
    private void account(String user, long activity, int quota) {
        jdbc.update("INSERT INTO raffle_activity_account(user_id,activity_id,total_count,total_count_surplus,month_count,month_count_surplus,day_count,day_count_surplus) VALUES (?,?,?,?,?,?,?,?)",
                user, activity, quota, quota, quota, quota, quota, quota);
        jdbc.update("INSERT INTO raffle_activity_account_month(user_id,activity_id,month,month_count,month_count_surplus) VALUES (?,?,?,?,?)", user, activity, month, quota, quota);
        jdbc.update("INSERT INTO raffle_activity_account_day(user_id,activity_id,day,day_count,day_count_surplus) VALUES (?,?,?,?,?)", user, activity, day, quota, quota);
    }
    private int number(String sql) { return jdbc.queryForObject(sql, Integer.class, USER, ACTIVITY); }
    private void quota(int expected) {
        assertEquals(expected, number("SELECT total_count_surplus FROM raffle_activity_account WHERE user_id=? AND activity_id=?"));
        assertEquals(expected, jdbc.queryForObject("SELECT month_count_surplus FROM raffle_activity_account_month WHERE user_id=? AND activity_id=? AND month=?", Integer.class, USER, ACTIVITY, month).intValue());
        assertEquals(expected, jdbc.queryForObject("SELECT day_count_surplus FROM raffle_activity_account_day WHERE user_id=? AND activity_id=? AND day=?", Integer.class, USER, ACTIVITY, day).intValue());
    }
    private String state(String source) {
        return jdbc.queryForObject("SELECT status FROM raffle_quota_decrement_ledger_000 WHERE user_id=? AND activity_id=? AND out_business_no=?", String.class, USER, ACTIVITY, source);
    }

    @Test public void cancellationBeforeDebitBlocksEveryDelayedSameSourceWithoutGrantingQuota() {
        assertTrue(support.rollbackQuotaWithLedger(USER, ACTIVITY, "cancel-first"));
        assertEquals("rolled_back", state("cancel-first"));
        assertTrue(support.rollbackQuotaWithLedger(USER, ACTIVITY, "cancel-first"));
        assertFalse(support.decrementQuotaWithLedger(USER, ACTIVITY, "cancel-first"));
        assertFalse(support.decrementQuotaWithLedger(USER, ACTIVITY, "cancel-first"));
        quota(4);
        assertEquals(1, number("SELECT COUNT(*) FROM raffle_quota_decrement_ledger_000 WHERE user_id=? AND activity_id=?"));
    }
    @Test public void appliedDebitRetriesOnceAndCancelledReceiptNeverBecomesAnAdmissionAgain() {
        assertTrue(support.decrementQuotaWithLedger(USER, ACTIVITY, "applied"));
        assertTrue(support.decrementQuotaWithLedger(USER, ACTIVITY, "applied")); quota(3);
        assertTrue(support.rollbackQuotaWithLedger(USER, ACTIVITY, "applied"));
        assertTrue(support.rollbackQuotaWithLedger(USER, ACTIVITY, "applied")); quota(4);
        assertFalse(support.decrementQuotaWithLedger(USER, ACTIVITY, "applied")); quota(4);
    }
    @Test public void fenceUsesOriginalUserActivityAndBusinessNumberRatherThanAWholeAccount() {
        assertTrue(support.rollbackQuotaWithLedger(USER, ACTIVITY, "scoped"));
        assertTrue(support.decrementQuotaWithLedger(USER, ACTIVITY, "fresh"));
        account("other-quota-user", ACTIVITY, 2); account(USER, ACTIVITY + 1, 2);
        assertTrue(support.decrementQuotaWithLedger("other-quota-user", ACTIVITY, "scoped"));
        assertTrue(support.decrementQuotaWithLedger(USER, ACTIVITY + 1, "scoped")); quota(3);
        assertFalse(support.decrementQuotaWithLedger(USER, ACTIVITY, "scoped"));
    }
    @Test public void anExhaustedFreshDebitRollsBackItsLedgerAndAllQuotaEffects() {
        jdbc.update("UPDATE raffle_activity_account SET total_count_surplus=0 WHERE user_id=? AND activity_id=?", USER, ACTIVITY);
        assertFalse(support.decrementQuotaWithLedger(USER, ACTIVITY, "empty"));
        assertEquals(0, number("SELECT COUNT(*) FROM raffle_quota_decrement_ledger_000 WHERE user_id=? AND activity_id=?"));
        assertEquals(4, jdbc.queryForObject("SELECT day_count_surplus FROM raffle_activity_account_day WHERE user_id=? AND activity_id=? AND day=?", Integer.class, USER, ACTIVITY, day).intValue());
        assertTrue(support.rollbackQuotaWithLedger(USER, ACTIVITY, "empty"));
        jdbc.update("UPDATE raffle_activity_account SET total_count_surplus=1 WHERE user_id=? AND activity_id=?", USER, ACTIVITY);
        assertFalse(support.decrementQuotaWithLedger(USER, ACTIVITY, "empty"));
        assertEquals(1, number("SELECT total_count_surplus FROM raffle_activity_account WHERE user_id=? AND activity_id=?"));
    }
    @Test public void failedDailyDebitCannotLeavePartialTotalOrMonthEffects() {
        jdbc.update("UPDATE raffle_activity_account_day SET day_count_surplus=0 WHERE user_id=? AND activity_id=? AND day=?", USER, ACTIVITY, day);
        assertFalse(support.decrementQuotaWithLedger(USER, ACTIVITY, "day-empty"));
        assertEquals(4, number("SELECT total_count_surplus FROM raffle_activity_account WHERE user_id=? AND activity_id=?"));
        assertEquals(4, jdbc.queryForObject("SELECT month_count_surplus FROM raffle_activity_account_month WHERE user_id=? AND activity_id=? AND month=?", Integer.class, USER, ACTIVITY, month).intValue());
        assertEquals(0, number("SELECT COUNT(*) FROM raffle_quota_decrement_ledger_000 WHERE user_id=? AND activity_id=?"));
    }
    @Test public void simultaneousCancellationAndDebitEndsClosedWithOriginalQuotaExactlyRestored() throws Exception {
        var workers = Executors.newFixedThreadPool(2);
        try {
            for (int index = 0; index < 12; index++) {
                String source = "race-" + index; var start = new CountDownLatch(1);
                var debit = workers.submit(() -> { start.await(); return support.decrementQuotaWithLedger(USER, ACTIVITY, source); });
                var cancel = workers.submit(() -> { start.await(); return support.rollbackQuotaWithLedger(USER, ACTIVITY, source); });
                start.countDown(); debit.get(15, TimeUnit.SECONDS); assertTrue(cancel.get(15, TimeUnit.SECONDS));
                assertEquals("rolled_back", state(source));
                assertFalse(support.decrementQuotaWithLedger(USER, ACTIVITY, source)); quota(4);
            }
        } finally { workers.shutdownNow(); workers.awaitTermination(5, TimeUnit.SECONDS); }
    }
    @Test public void concurrentMissingCancellationsPersistOneTombstoneWithoutAnyQuotaIncrease() throws Exception {
        var workers = Executors.newFixedThreadPool(4);
        try {
            var start = new CountDownLatch(1);
            var tasks = new java.util.ArrayList<java.util.concurrent.Future<Boolean>>();
            for (int index = 0; index < 4; index++) tasks.add(workers.submit(() -> { start.await(); return support.rollbackQuotaWithLedger(USER, ACTIVITY, "concurrent-cancel"); }));
            start.countDown(); for (var task : tasks) assertTrue(task.get(15, TimeUnit.SECONDS));
            quota(4); assertEquals("rolled_back", state("concurrent-cancel"));
            assertEquals(1, number("SELECT COUNT(*) FROM raffle_quota_decrement_ledger_000 WHERE user_id=? AND activity_id=?"));
        } finally { workers.shutdownNow(); workers.awaitTermination(5, TimeUnit.SECONDS); }
    }
    @AfterEach public void clearRouter() { DBContextHolder.clear(); }
}
