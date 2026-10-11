package com.dyx.market.market.platform;

import com.dyx.market.domain.auth.service.IAuthService;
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
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * Real policy locks, intent exposure SQL and central transactions in disposable H2.
 * Intent states are synthetic limit-accounting fixtures only: no supplier usage,
 * positive feedback, reward claim, account balance or real grant is created here.
 */
public class ResourceFeedbackLimitsContractTest {
    private static final long OLD_DAY = Instant.parse("2026-10-03T15:59:50Z").toEpochMilli();
    private static final long NEW_DAY = Instant.parse("2026-10-03T16:00:05Z").toEpochMilli();
    private JdbcTemplate jdbc;
    private PlatformStore store;
    private ResourceFeedbackLimits limits;

    @BeforeEach public void database() {
        var source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:feedback_limits_contract_" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE resource_feedback_limit(scope_type VARCHAR(16),scope_id VARCHAR(64),total_credit DECIMAL(20,6),daily_credit DECIMAL(20,6),version INT,actor VARCHAR(32),evidence VARCHAR(2000),updated_at BIGINT,PRIMARY KEY(scope_type,scope_id))");
        jdbc.execute("CREATE TABLE resource_feedback_intent(invocation_id VARCHAR(64) PRIMARY KEY,physical_id VARCHAR(64),contributor VARCHAR(32),state VARCHAR(16),maximum_credit DECIMAL(20,6),confirmed_credit DECIMAL(20,6),accepted_at BIGINT)");
        jdbc.execute("CREATE TABLE platform_audit(actor VARCHAR(32),object_type VARCHAR(32),object_id VARCHAR(64),action VARCHAR(32),object_version INT,evidence VARCHAR(2000),occurred_at BIGINT)");
        store = new PlatformStore(source, mock(IDBRouterStrategy.class),
                new TransactionTemplate(new DataSourceTransactionManager(source)),
                mock(IAuthService.class), new ObjectMapper());
        limits = new ResourceFeedbackLimits(store);
    }

    @AfterEach public void clearRoute() { DBContextHolder.clear(); }
    private void policy(String type, String id, String total, String daily) {
        limits.publish("operator", new ResourceFeedbackLimits.Publication(type, id,
                new BigDecimal(total), new BigDecimal(daily), 0, "Synthetic limit contract fixture"));
    }
    private void fixture(String id, String physical, String contributor, String state, String maximum, String confirmed, long accepted) {
        jdbc.update("INSERT INTO resource_feedback_intent VALUES (?,?,?,?,?,?,?)", id, physical, contributor,
                state, new BigDecimal(maximum), confirmed == null ? null : new BigDecimal(confirmed), accepted);
    }
    private ResourceFeedbackLimits.Snapshot reserve(String physical, String contributor, String maximum, long accepted) {
        return store.centralTransaction(() -> limits.reserve(limits.lock(physical, contributor), new BigDecimal(maximum), accepted));
    }
    private ResourceFeedbackLimits.Snapshot reserveAndPersist(String id, String physical, String contributor, String maximum, long accepted) {
        return store.centralTransaction(() -> {
            var snapshot = limits.reserve(limits.lock(physical, contributor), new BigDecimal(maximum), accepted);
            if (snapshot != null) fixture(id, physical, contributor, "HELD", maximum, null, accepted);
            return snapshot;
        });
    }
    private void originalState(String id, String physical, String contributor, String state, String confirmed) {
        // Model the already-tested Owner cancellation/confirmation state transition,
        // retaining its original accepted_at. This test targets policy exposure, not feedback grants.
        store.centralTransaction(() -> {
            limits.lock(physical, contributor);
            jdbc.update("UPDATE resource_feedback_intent SET state=?,confirmed_credit=? WHERE invocation_id=?",
                    state, confirmed == null ? null : new BigDecimal(confirmed), id);
            return null;
        });
    }

    @Test public void physicalCumulativeCeilingCountsOldHoldsAndLegacyClaimedUpperAcrossContributors() {
        policy("RESOURCE", "physical", "7", "5");
        for (String user : new String[]{"alice", "bob", "carol"}) policy("CONTRIBUTOR", user, "100", "100");
        fixture("old_hold", "physical", "alice", "HELD", "3", null, OLD_DAY);
        fixture("legacy_claim", "physical", "bob", "CLAIMED", "2", null, OLD_DAY);
        fixture("confirmed_today", "physical", "alice", "CLAIMED", "5", "1", NEW_DAY);
        assertNull(reserve("physical", "carol", "2", NEW_DAY)); // daily 1+2 fits; cumulative 6+2 does not.
        assertNotNull(reserveAndPersist("last_cumulative", "physical", "carol", "1", NEW_DAY));
        assertNull(reserve("physical", "carol", "0.000001", NEW_DAY));
        assertThrows(AppException.class, () -> limits.publish("operator",
                new ResourceFeedbackLimits.Publication("RESOURCE", "physical", new BigDecimal("6"),
                        new BigDecimal("5"), 1, "Reject below old held/claimed exposure")));
        assertEquals(Integer.valueOf(1), jdbc.queryForObject(
                "SELECT version FROM resource_feedback_limit WHERE scope_type='RESOURCE' AND scope_id='physical'", Integer.class));
    }

    @Test public void contributorCumulativeCeilingCombinesDifferentPhysicalResourcesIndependentlyOfDailyRoom() {
        policy("CONTRIBUTOR", "alice", "7", "5");
        for (String physical : new String[]{"one", "two", "three"}) policy("RESOURCE", physical, "100", "100");
        fixture("old_one", "one", "alice", "HELD", "3", null, OLD_DAY);
        fixture("legacy_two", "two", "alice", "CLAIMED", "2", null, OLD_DAY);
        fixture("confirmed_two", "two", "alice", "CLAIMED", "5", "1", NEW_DAY);
        assertNull(reserve("three", "alice", "2", NEW_DAY)); // New physical capacity cannot expand owner total.
        assertNotNull(reserveAndPersist("last_owner_total", "three", "alice", "1", NEW_DAY));
        assertNull(reserve("three", "alice", "0.000001", NEW_DAY));
    }

    @Test public void lateOldDayConfirmationAndCancellationCannotFreeCurrentDayOccupancy() {
        policy("RESOURCE", "physical", "100", "5");
        policy("CONTRIBUTOR", "alice", "100", "5");
        assertNotNull(reserveAndPersist("old", "physical", "alice", "4", OLD_DAY));
        assertNotNull(reserveAndPersist("old_cancel", "physical", "alice", "1", OLD_DAY));
        var current = reserveAndPersist("current", "physical", "alice", "4", NEW_DAY);
        assertNotNull(current);
        assertEquals(Instant.parse("2026-10-03T16:00:00Z").toEpochMilli(), current.dayStartsAt());
        assertEquals(Instant.parse("2026-10-04T16:00:00Z").toEpochMilli(), current.dayEndsAt());
        originalState("old", "physical", "alice", "CLAIMED", "3");
        assertEquals(Long.valueOf(OLD_DAY), jdbc.queryForObject(
                "SELECT accepted_at FROM resource_feedback_intent WHERE invocation_id='old'", Long.class));
        assertNotNull(reserveAndPersist("current_last", "physical", "alice", "1", NEW_DAY));
        assertNull(reserve("physical", "alice", "0.000001", NEW_DAY));
        originalState("old_cancel", "physical", "alice", "CANCELLED", null);
        assertNull(reserve("physical", "alice", "0.000001", NEW_DAY));
        assertNotNull(reserve("physical", "alice", "2", OLD_DAY));
        assertNull(reserve("physical", "alice", "2.000001", OLD_DAY));
        assertEquals(Long.valueOf(NEW_DAY), jdbc.queryForObject(
                "SELECT accepted_at FROM resource_feedback_intent WHERE invocation_id='current'", Long.class));
    }
}
