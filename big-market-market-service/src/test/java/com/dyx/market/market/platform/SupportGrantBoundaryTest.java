package com.dyx.market.market.platform;

import com.dyx.market.domain.auth.service.IAuthService;
import com.dyx.market.middleware.db.router.DBContextHolder;
import com.dyx.market.middleware.db.router.strategy.IDBRouterStrategy;
import com.dyx.market.trigger.api.dto.EntitlementReceiptDTO;
import com.dyx.market.types.exception.AppException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Support Owner SQL and transactions are real; only the account RPC's time/result is controlled.
 * Account grant idempotency/time persistence is separately covered by AccountAssetApplicationServiceTest.
 */
public class SupportGrantBoundaryTest {
    private JdbcTemplate jdbc;
    private SupportService support;
    private EntitlementGateway account;

    @BeforeEach public void database() {
        var source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:support_boundary_" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE auth_user(user_id VARCHAR(32) PRIMARY KEY)");
        jdbc.execute("CREATE TABLE supplier_capacity(resource_id VARCHAR(64) PRIMARY KEY,state VARCHAR(16),currency VARCHAR(8),cost_budget DECIMAL(20,6),used_cost DECIMAL(20,6),held_cost DECIMAL(20,6))");
        jdbc.execute("CREATE TABLE resource_product(product_id VARCHAR(64),version INT,state VARCHAR(16),physical_id VARCHAR(64),currency VARCHAR(8),estimated_cost_per_grant DECIMAL(20,6),held_grants INT,granted_count INT,maximum_grants INT,model_id VARCHAR(128),allowance_units DECIMAL(20,6),price_credit DECIMAL(20,6),duration_days INT,PRIMARY KEY(product_id,version))");
        jdbc.execute("CREATE TABLE resource_exchange(exchange_id VARCHAR(64) PRIMARY KEY,user_id VARCHAR(32),request_id VARCHAR(64),product_id VARCHAR(64),product_version INT,kind VARCHAR(16),source_id VARCHAR(64),state VARCHAR(16),grant_request VARCHAR(10000),accepted_at BIGINT,credit_order_id VARCHAR(64),granted_at BIGINT,grant_confirmed_at BIGINT,UNIQUE(user_id,request_id))");
        jdbc.execute("CREATE TABLE support_application(application_id VARCHAR(64) PRIMARY KEY,user_id VARCHAR(32),request_id VARCHAR(64),input_hash CHAR(64),title VARCHAR(128),kind VARCHAR(16),goal VARCHAR(4000),evidence VARCHAR(8000),renewal_of VARCHAR(64),completion_contribution VARCHAR(64),state VARCHAR(16),version INT,submitted_at BIGINT,reviewer VARCHAR(32),review_evidence VARCHAR(2000),exchange_id VARCHAR(64),UNIQUE(user_id,request_id))");
        jdbc.execute("CREATE TABLE user_contribution(contribution_id VARCHAR(64) PRIMARY KEY,user_id VARCHAR(32),state VARCHAR(16),submitted_at BIGINT)");
        jdbc.execute("CREATE TABLE support_completion_use(contribution_id VARCHAR(64) PRIMARY KEY,application_id VARCHAR(64),user_id VARCHAR(32))");
        jdbc.execute("CREATE TABLE platform_audit(actor VARCHAR(32),object_type VARCHAR(32),object_id VARCHAR(64),action VARCHAR(32),object_version INT,evidence VARCHAR(2000),occurred_at BIGINT)");
        jdbc.execute("CREATE TABLE workflow_recovery(recovery_owner VARCHAR(32),object_id VARCHAR(64),attempts INT DEFAULT 0,next_at BIGINT DEFAULT 0,manual_pending BOOLEAN DEFAULT false,last_error VARCHAR(128),PRIMARY KEY(recovery_owner,object_id))");
        jdbc.update("INSERT INTO auth_user VALUES ('alice')");
        jdbc.update("INSERT INTO supplier_capacity VALUES ('physical','ACTIVE','CNY',100,0,0)");
        jdbc.update("INSERT INTO resource_product VALUES ('product',1,'ACTIVE','physical','CNY',1,0,0,5,'controlled-support',1,0,1)");
        var store = new PlatformStore(source, mock(IDBRouterStrategy.class),
                new TransactionTemplate(new DataSourceTransactionManager(source)),
                mock(IAuthService.class), new ObjectMapper());
        account = mock(EntitlementGateway.class);
        support = new SupportService(store, account);
    }

    @AfterEach public void clearRoute() { DBContextHolder.clear(); }

    @SuppressWarnings("unchecked")
    private Map<String, Object> approveOriginal() {
        var application = (Map<String, Object>) support.apply("alice",
                new SupportService.Application("original", "Learning project", "LEARNING", "Bounded goal", "Synthetic contract fixture", null, null));
        return (Map<String, Object>) support.review("operator", (String) application.get("application_id"),
                new SupportService.Review(1, "APPROVED", "Approved bounded contract fixture", "product", 1));
    }
    private void acceptedContribution(String id, long submittedAt) {
        // Disposable DB fixture only. No real contribution/reward/budget is manufactured.
        jdbc.update("INSERT INTO user_contribution VALUES (?,'alice','ACCEPTED',?)", id, submittedAt);
    }
    private SupportService.Application renewal(String request, String original, String contribution) {
        return new SupportService.Application(request, "Renewal", "LEARNING", "New scoped goal",
                "New fixture proof", original, contribution);
    }
    private void rejectedWithoutIntent(String request, String original, String contribution) {
        assertThrows(AppException.class, () -> support.apply("alice", renewal(request, original, contribution)));
        assertEquals(Integer.valueOf(0), jdbc.queryForObject(
                "SELECT COUNT(*) FROM support_application WHERE request_id=?", Integer.class, request));
    }

    @Test public void contributionSubmittedBetweenApprovalAndDelayedAccountGrantCannotRenew() {
        var original = approveOriginal();
        String id = (String) original.get("application_id");
        String exchange = (String) original.get("exchange_id");
        long accepted = jdbc.queryForObject("SELECT accepted_at FROM resource_exchange WHERE exchange_id=?", Long.class, exchange);
        acceptedContribution("before_grant", accepted + 1);

        when(account.grant(any())).thenReturn(EntitlementReceiptDTO.builder().state("PENDING").build());
        assertEquals(0, support.recover(10));
        assertEquals("CLAIMING", jdbc.queryForObject("SELECT state FROM resource_exchange WHERE exchange_id=?", String.class, exchange));
        assertNull(jdbc.queryForObject("SELECT granted_at FROM resource_exchange WHERE exchange_id=?", Long.class, exchange));
        rejectedWithoutIntent("while_pending", id, "before_grant");

        long actualGrant = accepted + 1000;
        when(account.grant(any())).thenReturn(EntitlementReceiptDTO.builder()
                .state("GRANTED").batchId("batch_" + exchange).grantedAt(actualGrant).build());
        assertEquals(1, support.recover(10));
        assertEquals("GRANTED", jdbc.queryForObject("SELECT state FROM support_application WHERE application_id=?", String.class, id));
        assertEquals(Long.valueOf(actualGrant), jdbc.queryForObject("SELECT granted_at FROM resource_exchange WHERE exchange_id=?", Long.class, exchange));
        rejectedWithoutIntent("after_confirmation_old_proof", id, "before_grant");
        acceptedContribution("exact_grant", actualGrant);
        rejectedWithoutIntent("at_grant_boundary", id, "exact_grant");
        acceptedContribution("after_grant", actualGrant + 1);

        var renewed = (Map<?, ?>) support.apply("alice", renewal("valid_renewal", id, "after_grant"));
        assertEquals("PENDING", renewed.get("state"));
        assertEquals("after_grant", renewed.get("completion_contribution"));
        assertEquals(0, support.recover(10));
        assertEquals(Long.valueOf(actualGrant), jdbc.queryForObject("SELECT granted_at FROM resource_exchange WHERE exchange_id=?", Long.class, exchange));
        verify(account, times(2)).grant(any());
    }

    @Test public void legacyReceiptWithUnknownGrantTimeUsesConfirmationBoundaryWithoutInventingAccountTime() throws InterruptedException {
        var original = approveOriginal();
        String id = (String) original.get("application_id");
        String exchange = (String) original.get("exchange_id");
        long accepted = jdbc.queryForObject("SELECT accepted_at FROM resource_exchange WHERE exchange_id=?", Long.class, exchange);
        // Keep the pre-confirmation fixture strictly after acceptance, so the old
        // accepted_at-based renewal check would incorrectly accept it.
        long beforeConfirmation = accepted + 1;
        while (System.currentTimeMillis() <= beforeConfirmation) Thread.sleep(1);
        when(account.grant(any())).thenReturn(EntitlementReceiptDTO.builder()
                .state("GRANTED").batchId("batch_" + exchange).grantedAt(null).build());
        assertEquals(1, support.recover(10));
        assertNull(jdbc.queryForObject("SELECT granted_at FROM resource_exchange WHERE exchange_id=?", Long.class, exchange));
        long confirmed = jdbc.queryForObject("SELECT grant_confirmed_at FROM resource_exchange WHERE exchange_id=?", Long.class, exchange);
        assertTrue(confirmed > beforeConfirmation);
        acceptedContribution("legacy_before_confirmation", beforeConfirmation);
        acceptedContribution("legacy_at_confirmation", confirmed);
        rejectedWithoutIntent("legacy_old_proof", id, "legacy_before_confirmation");
        rejectedWithoutIntent("legacy_equal_boundary", id, "legacy_at_confirmation");
        acceptedContribution("legacy_new_proof", confirmed + 1);
        var renewed = (Map<?, ?>) support.apply("alice", renewal("legacy_valid", id, "legacy_new_proof"));
        assertEquals("PENDING", renewed.get("state"));
        assertEquals(0, support.recover(10));
        assertNull(jdbc.queryForObject("SELECT granted_at FROM resource_exchange WHERE exchange_id=?", Long.class, exchange));
        assertEquals(Long.valueOf(confirmed), jdbc.queryForObject("SELECT grant_confirmed_at FROM resource_exchange WHERE exchange_id=?", Long.class, exchange));
        verify(account).grant(any());
    }
}
