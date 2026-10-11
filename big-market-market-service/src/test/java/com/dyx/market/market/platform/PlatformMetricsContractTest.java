package com.dyx.market.market.platform;

import com.dyx.market.domain.auth.service.IAuthService;
import com.dyx.market.middleware.db.router.DBContextHolder;
import com.dyx.market.middleware.db.router.strategy.IDBRouterStrategy;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

/**
 * SQL/aggregation contract over separate central and two user databases.
 * Every supplier row is a synthetic test fixture in disposable H2 databases;
 * this does not establish supplier execution, real cost or a mature production cohort.
 */
public class PlatformMetricsContractTest {
    private JdbcTemplate central;
    private final JdbcTemplate[] shards = new JdbcTemplate[3];
    private PlatformMetrics metrics;
    private long from;
    private long until;

    @BeforeEach public void database() {
        Map<Object, Object> sources = new HashMap<>();
        for (int db = 0; db <= 2; db++) {
            var source = new JdbcDataSource();
            source.setURL("jdbc:h2:mem:metrics_contract_" + UUID.randomUUID()
                    + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
            sources.put(Integer.toString(db), source);
            shards[db] = new JdbcTemplate(source);
        }
        central = shards[0];
        central.execute("CREATE TABLE auth_registration_fact(user_id VARCHAR(32) PRIMARY KEY,registered_at BIGINT)");
        central.execute("CREATE TABLE user_attribution(user_id VARCHAR(32) PRIMARY KEY,channel_id VARCHAR(64),campaign_id VARCHAR(64))");
        central.execute("CREATE TABLE supplier_reservation(invocation_id VARCHAR(64) PRIMARY KEY,currency VARCHAR(8),state VARCHAR(16),upper_cost DECIMAL(20,6),actual_cost DECIMAL(20,6),create_time TIMESTAMP)");
        central.execute("CREATE TABLE reward_budget_reservation(reward_credit DECIMAL(20,6),state VARCHAR(16),update_time TIMESTAMP)");
        central.execute("CREATE TABLE resource_exchange(kind VARCHAR(16),state VARCHAR(16),granted_at BIGINT,grant_confirmed_at BIGINT)");
        central.execute("CREATE TABLE user_contribution(state VARCHAR(16),reviewed_at BIGINT)");
        central.execute("CREATE TABLE contribution_reuse(user_id VARCHAR(32),state VARCHAR(16),reviewed_at BIGINT)");
        for (int db = 1; db <= 2; db++) {
            shards[db].execute("CREATE ALIAS JSON_EXTRACT FOR 'com.dyx.market.market.platform.PlatformMetricsContractTest.jsonExtract'");
            shards[db].execute("CREATE ALIAS JSON_UNQUOTE FOR 'com.dyx.market.market.platform.PlatformMetricsContractTest.jsonUnquote'");
            shards[db].execute("CREATE TABLE ai_invocation(user_id VARCHAR(32),invocation_id VARCHAR(64) PRIMARY KEY,state VARCHAR(16),settled_at BIGINT,accepted_at BIGINT,result_json VARCHAR(1000),model_snapshot VARCHAR(1000))");
            shards[db].execute("CREATE TABLE asset_reservation(user_id VARCHAR(32),operation_id VARCHAR(64) PRIMARY KEY,state VARCHAR(16))");
            shards[db].execute("CREATE TABLE ai_tool_task(user_id VARCHAR(32),task_id VARCHAR(64) PRIMARY KEY,state VARCHAR(16),settled_at BIGINT,accepted_at BIGINT,model_snapshot VARCHAR(1000))");
            shards[db].execute("CREATE TABLE ai_tool_step(user_id VARCHAR(32),task_id VARCHAR(64),invocation_id VARCHAR(64),state VARCHAR(16))");
        }
        var source = new AbstractRoutingDataSource() {
            @Override protected Object determineCurrentLookupKey() {
                return DBContextHolder.getDBKey() == null ? "0" : DBContextHolder.getDBKey();
            }
        };
        source.setTargetDataSources(sources);
        source.setDefaultTargetDataSource(sources.get("0"));
        source.afterPropertiesSet();
        var router = mock(IDBRouterStrategy.class);
        doAnswer(call -> { DBContextHolder.setDBKey(Integer.toString(call.getArgument(0))); return null; })
                .when(router).setDBKey(anyInt());
        doAnswer(call -> { DBContextHolder.clear(); return null; }).when(router).clear();
        var store = new PlatformStore(source, router,
                new TransactionTemplate(new DataSourceTransactionManager(source)),
                mock(IAuthService.class), new ObjectMapper());
        metrics = new PlatformMetrics(store);
        until = System.currentTimeMillis() - 1000;
        from = until - 3_600_000;
    }

    @AfterEach public void clearRoute() { DBContextHolder.clear(); }

    // H2's MySQL mode lacks these JSON functions. These adapters only extract
    // stored JSON metadata; all cohort selection, cost SQL and aggregation remain production code.
    public static String jsonExtract(String json, String path) throws Exception {
        if (!"$.provider".equals(path)) throw new IllegalArgumentException("Unexpected JSON path " + path);
        var value = new ObjectMapper().readTree(json).get("provider");
        return value == null ? null : value.toString();
    }
    public static String jsonUnquote(String value) throws Exception {
        return value == null ? null : new ObjectMapper().readTree(value).asText();
    }

    private void invocation(int db, String user, String id, long accepted, long settled, String state, String provider) {
        shards[db].update("INSERT INTO ai_invocation VALUES (?,?,?,?,?,?,?)", user, id, state, settled,
                accepted, "SETTLED".equals(state) ? "{\"answer\":\"synthetic fixture\"}" : null,
                "{\"provider\":\"" + provider + "\"}");
        shards[db].update("INSERT INTO asset_reservation VALUES (?,?,?)", user, id,
                "SETTLED".equals(state) ? "SETTLED" : "ACTIVE");
    }
    private void cost(String id, String currency, String actual, String upper, long accepted) {
        central.update("INSERT INTO supplier_reservation VALUES (?,?,?,?,?,?)", id, currency,
                actual == null ? "HELD" : "SETTLED", new BigDecimal(upper),
                actual == null ? null : new BigDecimal(actual), new Timestamp(accepted));
    }
    private void newUsers(int number) {
        for (int i = 0; i < number; i++) {
            String user = "new_" + i;
            long accepted = from + 1000 + i * 100;
            central.update("INSERT INTO auth_registration_fact VALUES (?,?)", user, from + 100);
            central.update("INSERT INTO user_attribution VALUES (?,'selected','campaign')", user);
            invocation(i % 2 + 1, user, "new_bill_" + i, accepted, accepted + 10, "SETTLED", "deepseek");
            cost("new_bill_" + i, "CNY", "0.100000", "0.200000", accepted);
        }
    }
    private void oldUser() {
        central.update("INSERT INTO user_attribution VALUES ('old','other','campaign')");
        invocation(2, "old", "old_before_window", from - 2000, from - 1000, "SETTLED", "deepseek");
        invocation(2, "old", "old_expensive", from + 5000, from + 5010, "SETTLED", "deepseek");
        cost("old_expensive", "CNY", "100.000000", "100.000000", from + 5000);
    }
    @SuppressWarnings("unchecked")
    private Map<String, Object> report(String channel, boolean publicView) {
        return (Map<String, Object>) metrics.report(from, until, channel, channel == null ? null : "campaign", publicView);
    }
    @SuppressWarnings("unchecked")
    private Map<String, Object> currency(Map<String, Object> report, String currency) {
        return ((Collection<Map<String, Object>>) report.get("supplierCosts")).stream()
                .filter(row -> currency.equals(row.get("currency"))).findFirst().orElseThrow();
    }
    private void amount(String expected, Object actual) {
        assertNotNull(actual);
        assertEquals(0, new BigDecimal(expected).compareTo((BigDecimal) actual));
    }

    @Test public void averageUsesOnlyNewActivationOwnersWhileTotalIncludesOldAndUnknownCostsStaySeparate() {
        newUsers(10);
        oldUser();
        invocation(1, "new_0", "new_unknown", from + 7000, 0, "UNKNOWN", "deepseek");
        invocation(2, "old", "old_unknown", from + 8000, 0, "UNKNOWN", "deepseek");
        cost("new_unknown", "CNY", null, "0.600000", from + 7000);
        cost("old_unknown", "CNY", null, "0.800000", from + 8000);
        invocation(1, "new_0", "new_usd", from + 9000, from + 9010, "SETTLED", "deepseek");
        invocation(2, "old", "old_usd", from + 10000, from + 10010, "SETTLED", "deepseek");
        cost("new_usd", "USD", "0.200000", "0.200000", from + 9000);
        cost("old_usd", "USD", "5.000000", "5.000000", from + 10000);
        invocation(1, "controlled_only", "controlled_bill", from + 11000, from + 11010, "SETTLED", "controlled");
        cost("controlled_bill", "CNY", "999.000000", "999.000000", from + 11000);

        var report = report(null, false);
        assertEquals("AVAILABLE", report.get("state"));
        assertEquals(2, report.get("contractVersion"));
        assertEquals(10, report.get("activatedUsers"));
        var cny = currency(report, "CNY");
        amount("101.000000", cny.get("confirmedCost"));
        assertEquals(11, cny.get("confirmedAttempts"));
        amount("1.000000", cny.get("activatedCohortConfirmedCost"));
        assertEquals(10, cny.get("activatedCohortConfirmedAttempts"));
        amount("0.100000", cny.get("costPerActivatedUser"));
        assertEquals(2, cny.get("unknownAttempts"));
        amount("1.400000", cny.get("unknownCeiling"));
        assertEquals(1, cny.get("activatedCohortUnknownAttempts"));
        amount("0.600000", cny.get("activatedCohortUnknownCeiling"));
        assertEquals(from + 7000, cny.get("oldestUnknownAt"));
        var usd = currency(report, "USD");
        amount("5.200000", usd.get("confirmedCost"));
        amount("0.200000", usd.get("activatedCohortConfirmedCost"));
        amount("0.020000", usd.get("costPerActivatedUser"));
        assertNull(report.get("registration7dActivationRate"));
        assertNull(report.get("d7UseRetentionRate"));
    }

    @Test public void channelFilterAppliesToBothCostOwnersAndActivationDenominator() {
        newUsers(10);
        oldUser();
        invocation(2, "excluded", "excluded_bill", from + 12000, from + 12010, "SETTLED", "deepseek");
        central.update("INSERT INTO user_attribution VALUES ('excluded','other','campaign')");
        cost("excluded_bill", "CNY", "20.000000", "20.000000", from + 12000);
        var report = report("selected", false);
        assertEquals(10, report.get("activatedUsers"));
        var cny = currency(report, "CNY");
        amount("1.000000", cny.get("confirmedCost"));
        amount("1.000000", cny.get("activatedCohortConfirmedCost"));
        amount("0.100000", cny.get("costPerActivatedUser"));
        assertEquals(10, cny.get("confirmedAttempts"));
    }

    @Test public void insufficientSampleNeverPublishesAverageOrSensitivePublicTotals() {
        newUsers(9);
        oldUser();
        var operator = report(null, false);
        assertEquals("INSUFFICIENT_SAMPLES", operator.get("state"));
        assertEquals(9, operator.get("activatedUsers"));
        amount("100.900000", currency(operator, "CNY").get("confirmedCost"));
        assertNull(currency(operator, "CNY").get("costPerActivatedUser"));
        var publicReport = report(null, true);
        assertNull(publicReport.get("activatedUsers"));
        for (String field : new String[]{"confirmedCost", "unknownCeiling", "activatedCohortConfirmedCost", "activatedCohortUnknownCeiling", "costPerActivatedUser"})
            assertNull(currency(publicReport, "CNY").get(field));
    }

    @Test public void dataLimitSuppressesAverageEvenWhenTenActivationFixturesExist() {
        newUsers(10);
        central.batchUpdate("INSERT INTO auth_registration_fact VALUES (?,?)",
                java.util.stream.IntStream.range(0, 9991).mapToObj(i ->
                        new Object[]{"overflow_" + i, from + 200}).toList());
        var report = report(null, false);
        assertEquals("DATA_LIMIT_REACHED", report.get("state"));
        assertNull(report.get("activatedUsers"));
        assertNull(currency(report, "CNY").get("costPerActivatedUser"));
        assertNull(report.get("registration7dActivationRate"));
        assertNull(report.get("d7UseRetentionRate"));
    }
}
