package com.dyx.market.account.asset;

import com.dyx.market.domain.credit.model.entity.TradeEntity;
import com.dyx.market.domain.credit.service.ICreditAdjustService;
import com.dyx.market.middleware.db.router.DBContextHolder;
import com.dyx.market.middleware.db.router.strategy.IDBRouterStrategy;
import com.dyx.market.trigger.api.dto.AssetFinishRequestDTO;
import com.dyx.market.trigger.api.dto.EntitlementGrantDTO;
import com.dyx.market.trigger.api.dto.AssetReserveRequestDTO;
import com.dyx.market.trigger.api.support.AssetCommands;
import com.dyx.market.types.exception.AppException;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** SQL transactions exercise receipts and original payment sources; MySQL routing is verified separately. */
public class AccountAssetApplicationServiceTest {
    private JdbcTemplate jdbc;
    private AccountAssetApplicationService service;
    private ICreditAdjustService credit;
    private EntitlementLedger entitlements;
    private final MutableClock clock = new MutableClock();

    @BeforeEach public void database() {
        clock.time = Instant.parse("2026-10-03T15:59:50Z").toEpochMilli();
        JdbcDataSource source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:assets_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE user_credit_account(user_id VARCHAR(32) PRIMARY KEY,total_amount DECIMAL(20,6),available_amount DECIMAL(20,6),reserved_amount DECIMAL(20,6),account_status VARCHAR(16))");
        jdbc.execute("CREATE TABLE user_game_account(user_id VARCHAR(32) PRIMARY KEY,available_amount DECIMAL(20,6) DEFAULT 0,reserved_amount DECIMAL(20,6) DEFAULT 0)");
        jdbc.execute("CREATE TABLE game_credit_order(id BIGINT AUTO_INCREMENT PRIMARY KEY,user_id VARCHAR(32),business_no VARCHAR(64),amount DECIMAL(20,6),trade_type VARCHAR(24),UNIQUE(user_id,business_no))");
        jdbc.execute("CREATE TABLE credit_order(user_id VARCHAR(32),business_no VARCHAR(64),amount DECIMAL(20,6),UNIQUE(user_id,business_no))");
        jdbc.execute("""
            CREATE TABLE asset_reservation(user_id VARCHAR(32),operation_id VARCHAR(64),business_no VARCHAR(64),owner VARCHAR(16),input_hash CHAR(64),
            credit DECIMAL(20,6),game_credit DECIMAL(20,6),charged_credit DECIMAL(20,6) DEFAULT 0,charged_game_credit DECIMAL(20,6) DEFAULT 0,
            wallet_credit DECIMAL(20,6),entitlement_credit DECIMAL(20,6) DEFAULT 0,charged_entitlement DECIMAL(20,6) DEFAULT 0,
            credit_order_id VARCHAR(64),key_id VARCHAR(64),key_version BIGINT,window_key VARCHAR(8),accepted_at BIGINT,ready_until BIGINT,state VARCHAR(16),reason VARCHAR(128),
            PRIMARY KEY(user_id,operation_id),UNIQUE(user_id,business_no))
            """);
        jdbc.execute("CREATE TABLE user_entitlement_batch(user_id VARCHAR(32),batch_id VARCHAR(64),grant_id VARCHAR(64),model_id VARCHAR(128),total_units DECIMAL(20,6),available_units DECIMAL(20,6),held_units DECIMAL(20,6) DEFAULT 0,used_units DECIMAL(20,6) DEFAULT 0,expired_units DECIMAL(20,6) DEFAULT 0,not_before BIGINT,expires_at BIGINT,source VARCHAR(64),PRIMARY KEY(user_id,batch_id),UNIQUE(user_id,grant_id),CHECK(total_units=available_units+held_units+used_units+expired_units))");
        jdbc.execute("CREATE TABLE entitlement_asset_source(user_id VARCHAR(32),operation_id VARCHAR(64),batch_id VARCHAR(64),held_units DECIMAL(20,6),charged_units DECIMAL(20,6) DEFAULT 0,state VARCHAR(16),expires_at BIGINT,PRIMARY KEY(user_id,operation_id,batch_id))");
        jdbc.execute("CREATE TABLE entitlement_grant_operation(user_id VARCHAR(32),operation_id VARCHAR(64),input_hash CHAR(64),state VARCHAR(16),batch_id VARCHAR(64),credit_order_id VARCHAR(64),granted_at BIGINT,PRIMARY KEY(user_id,operation_id))");
        jdbc.execute("CREATE TABLE account_key_window(user_id VARCHAR(32),key_id VARCHAR(64),window_key VARCHAR(8),policy_version BIGINT,credit_limit DECIMAL(20,6),held_credit DECIMAL(20,6) DEFAULT 0,used_credit DECIMAL(20,6) DEFAULT 0,PRIMARY KEY(user_id,key_id,window_key))");
        jdbc.update("INSERT INTO user_credit_account VALUES ('alice',100,100,0,'open')");
        jdbc.update("INSERT INTO user_game_account VALUES ('alice',15,0)");
        credit = mock(ICreditAdjustService.class);
        when(credit.createOrder(any())).thenAnswer(call -> {
            TradeEntity trade = call.getArgument(0);
            BigDecimal cost = trade.getAmount().negate();
            if (jdbc.update("UPDATE user_credit_account SET available_amount=available_amount-? WHERE user_id=? AND available_amount>=?",cost,trade.getUserId(),cost)!=1)
                throw new IllegalStateException("Insufficient available P");
            jdbc.update("INSERT INTO credit_order VALUES (?,?,?)",trade.getUserId(),trade.getOutBusinessNo(),trade.getAmount());
            return "original-credit-order";
        });
        var router=mock(IDBRouterStrategy.class);var tx=new TransactionTemplate(new DataSourceTransactionManager(source));
        entitlements=new EntitlementLedger(source,router,tx,credit,clock);
        service=new AccountAssetApplicationService(source,router,tx,credit,clock,entitlements);
    }
    @AfterEach public void clearRoute() { DBContextHolder.clear(); }

    private AssetReserveRequestDTO intent(String id,String p,String g) {
        return AssetReserveRequestDTO.builder().userId("alice").operationId(id).businessNo(id).owner("AI")
                .credit(new BigDecimal(p)).gameCredit(new BigDecimal(g)).acceptedAt(clock.millis()).readyUntil(clock.millis()+60000).build();
    }
    private AssetReserveRequestDTO keyIntent(String id,String p) {
        var request=intent(id,p,"0");request.setKeyId("original-key");request.setKeyVersion(1);
        request.setKeySingleLimit(new BigDecimal("10"));request.setKeyDailyLimit(new BigDecimal("10"));request.setKeyTotalLimit(new BigDecimal("20"));
        return request;
    }
    private AssetFinishRequestDTO finish(AssetReserveRequestDTO original,String p,String g) {
        return AssetFinishRequestDTO.builder().userId(original.getUserId()).operationId(original.getOperationId())
                .inputHash(AssetCommands.fingerprint(original)).chargedCredit(new BigDecimal(p)).chargedGameCredit(new BigDecimal(g)).build();
    }
    private void amounts(String p,String heldP,String g,String heldG) {
        var balance=service.balance("alice");
        assertEquals(0,new BigDecimal(p).compareTo(balance.getAvailableCredit()));
        assertEquals(0,new BigDecimal(heldP).compareTo(balance.getReservedCredit()));
        assertEquals(0,new BigDecimal(g).compareTo(balance.getAvailableGameCredit()));
        assertEquals(0,new BigDecimal(heldG).compareTo(balance.getReservedGameCredit()));
        assertEquals(0,new BigDecimal("100").compareTo(jdbc.queryForObject("SELECT total_amount FROM user_credit_account WHERE user_id='alice'",BigDecimal.class)));
    }
    private int count(String table) { return jdbc.queryForObject("SELECT COUNT(*) FROM "+table,Integer.class); }

    private EntitlementGrantDTO grant(String id,String units,String price,long life) {
        var request=EntitlementGrantDTO.builder().userId("alice").operationId(id).batchId(id).model("controlled-success")
            .units(new BigDecimal(units)).priceCredit(new BigDecimal(price)).notBefore(clock.millis()).expiresAt(clock.millis()+life).source(id).build();
        assertEquals("GRANTED",entitlements.grant(request).getState());return request;
    }
    private AssetReserveRequestDTO packageIntent(String id,String units,boolean fallback) {
        var request=intent(id,units,"0");request.setUseEntitlements(true);request.setEntitlementModel("controlled-success");request.setAllowCreditFallback(fallback);return request;
    }
    @Test public void grantReceiptPreservesActualGrantTimeAcrossLaterClockAndRetries() {
        long at=clock.millis();var original=grant("grant-time","3","0",120000);
        assertEquals(Long.valueOf(at),entitlements.query("alice",original.getOperationId()).getGrantedAt());
        clock.time+=10000;
        assertEquals(Long.valueOf(at),entitlements.grant(original).getGrantedAt());
        assertEquals(Long.valueOf(at),entitlements.query("alice",original.getOperationId()).getGrantedAt());
        assertEquals(1,count("entitlement_grant_operation"));
    }
    private void batch(String id,String available,String held,String used,String expired) {
        var b=entitlements.batches("alice").stream().filter(v->id.equals(v.getBatchId())).findFirst().orElseThrow();
        assertEquals(0,new BigDecimal(available).compareTo(b.getAvailable()));assertEquals(0,new BigDecimal(held).compareTo(b.getHeld()));
        assertEquals(0,new BigDecimal(used).compareTo(b.getUsed()));assertEquals(0,new BigDecimal(expired).compareTo(b.getExpired()));
        assertEquals(0,b.getTotal().compareTo(b.getAvailable().add(b.getHeld()).add(b.getUsed()).add(b.getExpired())));
    }
    @Test public void earliestExpiryPackagesSettleAgainstOriginalBatchesBeforeWallet() {
        grant("later","10","2",120000);grant("earlier","8","1",90000);
        var original=packageIntent("fefo","12",false);var held=service.reserve(original);
        assertEquals("READY",held.getState());assertEquals(0,held.getReservedWalletCredit().signum());batch("earlier","0","8","0","0");batch("later","6","4","0","0");
        service.activate("alice","fefo",AssetCommands.fingerprint(original));var result=service.finish(finish(original,"9","0"));
        assertEquals(0,result.getChargedCredit().signum());assertEquals(0,new BigDecimal("9").compareTo(result.getChargedEntitlement()));
        assertEquals("SETTLED",service.finish(finish(original,"9","0")).getState());batch("earlier","0","0","8","0");batch("later","9","0","1","0");
        amounts("97","0","15","0");assertEquals(2,count("credit_order"));
    }
    @Test public void explicitWalletFallbackConsumesOnlyUncoveredActualValue() {
        grant("package","3","0",120000);var original=packageIntent("mixed","10",true);var held=service.reserve(original);
        assertEquals(0,new BigDecimal("7").compareTo(held.getReservedWalletCredit()));amounts("93","7","15","0");
        service.activate("alice","mixed",AssetCommands.fingerprint(original));var receipt=service.finish(finish(original,"6","0"));
        assertEquals(0,new BigDecimal("3").compareTo(receipt.getChargedCredit()));assertEquals(0,new BigDecimal("3").compareTo(receipt.getChargedEntitlement()));
        amounts("97","0","15","0");batch("package","0","0","3","0");assertEquals(1,count("credit_order"));
        assertThrows(AppException.class,()->service.finish(finish(original,"3","0")));
    }
    @Test public void packageShortageCannotSilentlyFallBackToP() {
        grant("limited","3","0",120000);var original=packageIntent("no-fallback","5",false);
        assertEquals("REJECTED",service.reserve(original).getState());amounts("100","0","15","0");batch("limited","3","0","0","0");verifyNoInteractions(credit);
    }
    @Test public void activeExpiredPackageReturnsUnusedValueToExpiryRatherThanP() {
        grant("short","10","0",1000);var original=packageIntent("active-expiry","8",false);service.reserve(original);
        service.activate("alice","active-expiry",AssetCommands.fingerprint(original));clock.time+=1001;
        assertEquals(0,service.expireReady(1,100));assertEquals("SETTLED",service.finish(finish(original,"3","0")).getState());
        batch("short","0","0","3","7");amounts("100","0","15","0");verifyNoInteractions(credit);
    }
    @Test public void readyCancellationAndExpiryDoNotExtendOriginalPackageDeadline() {
        grant("short","10","0",1000);var original=packageIntent("ready-expiry","8",false);service.reserve(original);clock.time+=1001;
        assertEquals("CANCELLED",service.cancel(original).getState());batch("short","0","0","0","10");
        assertEquals("CANCELLED",service.reserve(original).getState());amounts("100","0","15","0");
    }
    @Test public void walletFailureRollsBackPackageConsumptionAndBothAssetSources() {
        grant("mixed-package","3","0",120000);var original=packageIntent("mixed-rollback","10",true);service.reserve(original);
        service.activate("alice","mixed-rollback",AssetCommands.fingerprint(original));doThrow(new IllegalStateException("debit failure")).when(credit).createOrder(any());
        assertThrows(IllegalStateException.class,()->service.finish(finish(original,"6","0")));
        assertEquals("ACTIVE",service.query("alice","mixed-rollback").getState());batch("mixed-package","0","3","0","0");amounts("93","7","15","0");assertEquals(0,count("credit_order"));
    }
    @Test public void packageGrantTombstoneRejectsLateExchangeAndChangedContent() {
        var original=EntitlementGrantDTO.builder().userId("alice").operationId("late-exchange").batchId("late-batch").model("controlled-success")
            .units(new BigDecimal("0.000001")).priceCredit(new BigDecimal("0.000001")).notBefore(clock.millis()).expiresAt(clock.millis()+1000).source("original-exchange").build();
        assertEquals("CANCELLED",entitlements.cancel(original).getState());assertEquals("CANCELLED",entitlements.grant(original).getState());
        assertEquals(0,count("user_entitlement_batch"));verifyNoInteractions(credit);original.setPriceCredit(new BigDecimal("0.000002"));
        assertThrows(AppException.class,()->entitlements.grant(original));amounts("100","0","15","0");
    }

    @Test public void repeatedReserveAndCancellationRestoreOriginalGAndPWithoutConsumption() {
        var original=intent("game-start","5","15");original.setOwner("GAME");
        assertEquals("READY",service.reserve(original).getState());
        assertEquals("READY",service.reserve(original).getState());amounts("95","5","0","15");
        assertEquals("CANCELLED",service.cancel(original).getState());
        assertEquals("CANCELLED",service.reserve(original).getState());
        assertEquals("CANCELLED",service.cancel(original).getState());amounts("100","0","15","0");
        assertEquals(0,count("credit_order"));assertEquals(0,count("game_credit_order"));
    }
    @Test public void cancellationTombstoneRejectsDelayedReservationAndActivation() {
        var original=intent("late-intent","10","0");
        assertEquals("CANCELLED",service.cancel(original).getState());
        assertEquals("CANCELLED",service.reserve(original).getState());
        assertEquals("CANCELLED",service.activate("alice",original.getOperationId(),AssetCommands.fingerprint(original)).getState());
        amounts("100","0","15","0");verifyNoInteractions(credit);
    }
    @Test public void changedInputAndSecondOperationForSameBusinessCannotReuseReceipt() {
        var original=intent("unique-intent","10","0");service.reserve(original);
        original.setCredit(new BigDecimal("11"));assertThrows(AppException.class,()->service.reserve(original));
        original.setCredit(new BigDecimal("10"));original.setOperationId("new-attempt");
        assertThrows(AppException.class,()->service.reserve(original));amounts("90","10","15","0");
    }
    @Test public void partialSettlementIsIdempotentAndReleasesOriginalSources() {
        var original=intent("partial","5","15");original.setOwner("GAME");service.reserve(original);
        service.activate("alice",original.getOperationId(),AssetCommands.fingerprint(original));
        var command=finish(original,"2.123456","10");
        assertEquals("SETTLED",service.finish(command).getState());
        assertEquals("original-credit-order",service.finish(command).getCreditOrderId());
        amounts("97.876544","0","5","0");assertEquals(1,count("credit_order"));assertEquals(1,count("game_credit_order"));
        command.setChargedCredit(new BigDecimal("2.123457"));assertThrows(AppException.class,()->service.finish(command));
        verify(credit,times(1)).createOrder(any());
    }
    @Test public void debitFailureRollsBackReleaseAndTerminalReceiptTogether() {
        var original=intent("rollback","20","0");service.reserve(original);
        service.activate("alice",original.getOperationId(),AssetCommands.fingerprint(original));
        doThrow(new IllegalStateException("transaction failure")).when(credit).createOrder(any());
        assertThrows(IllegalStateException.class,()->service.finish(finish(original,"10","0")));
        assertEquals("ACTIVE",service.query("alice","rollback").getState());amounts("80","20","15","0");
    }
    @Test public void activatedHoldSurvivesLeaseWhileUnstartedHoldExpiresOnce() {
        var active=intent("active","10","0");var ready=intent("ready","20","0");
        service.reserve(active);service.reserve(ready);service.activate("alice","active",AssetCommands.fingerprint(active));
        clock.time+=60001;
        assertEquals(1,service.expireReady(1,100));assertEquals(0,service.expireReady(1,100));
        assertEquals("ACTIVE",service.query("alice","active").getState());assertEquals("EXPIRED",service.query("alice","ready").getState());
        assertThrows(AppException.class,()->service.cancel(active));amounts("90","10","15","0");
    }
    @Test public void arrivalAtLeaseBoundaryCannotActivateOrSpend() {
        var original=intent("lease","10","0");service.reserve(original);clock.time=original.getReadyUntil();
        assertEquals("EXPIRED",service.activate("alice","lease",AssetCommands.fingerprint(original)).getState());
        assertThrows(AppException.class,()->service.finish(finish(original,"10","0")));amounts("100","0","15","0");
    }
    @Test public void keyLimitIncludesInFlightAndRejectionDoesNotLeakAnotherHold() {
        var first=keyIntent("key-first","6");
        var second=keyIntent("key-second","5");
        assertEquals("READY",service.reserve(first).getState());assertEquals("REJECTED",service.reserve(second).getState());
        amounts("94","6","15","0");assertEquals(0,new BigDecimal("6").compareTo(jdbc.queryForObject("SELECT held_credit FROM account_key_window WHERE window_key='lifetime'",BigDecimal.class)));
        service.cancel(first);amounts("100","0","15","0");
    }
    @Test public void lateSettlementConsumesOriginalSiteDayWithoutUsingNewWindow() {
        var original=keyIntent("midnight","6");service.reserve(original);
        assertEquals("20261003",service.query("alice","midnight").getWindowKey());
        service.activate("alice","midnight",AssetCommands.fingerprint(original));clock.time+=86400000L;
        service.finish(finish(original,"3","0"));
        assertEquals(0,new BigDecimal("3").compareTo(jdbc.queryForObject("SELECT used_credit FROM account_key_window WHERE window_key='20261003'",BigDecimal.class)));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM account_key_window WHERE window_key='20261004'",Integer.class).intValue());
        amounts("97","0","15","0");
    }
    @Test public void concurrentLastBalanceOnlyAdmitsOneReservation() throws Exception {
        var pool=Executors.newFixedThreadPool(2);var start=new CountDownLatch(1);
        try {
            var a=pool.submit(()->{start.await();return service.reserve(intent("race-a","60","0")).getState();});
            var b=pool.submit(()->{start.await();return service.reserve(intent("race-b","60","0")).getState();});start.countDown();
            var states=java.util.List.of(a.get(10,TimeUnit.SECONDS),b.get(10,TimeUnit.SECONDS));
            assertEquals(1,states.stream().filter("READY"::equals).count());assertEquals(1,states.stream().filter("REJECTED"::equals).count());
            amounts("40","60","15","0");
        } finally { pool.shutdownNow(); }
    }
    @Test public void settlementCannotExceedAcceptedUpperBoundOrSpendBeforeActivation() {
        var original=intent("bounds","1","0");service.reserve(original);
        assertThrows(AppException.class,()->service.finish(finish(original,"1","0")));
        service.activate("alice","bounds",AssetCommands.fingerprint(original));
        assertThrows(AppException.class,()->service.finish(finish(original,"1.000001","0")));amounts("99","1","15","0");
    }
    @Test public void gameSignIsDailyIdempotentAndNeverCopiesThePBalance() {
        assertEquals("GRANTED",service.signGameCredit("alice").getState());
        assertEquals("GRANTED",service.signGameCredit("alice").getState());amounts("100","0","55","0");
        assertEquals(1,count("game_credit_order"));clock.time+=86400000L;
        service.signGameCredit("alice");amounts("100","0","95","0");assertEquals(2,count("game_credit_order"));
    }
    @Test public void gameHoldingThresholdIncludesReservedGAndDeclinedDayCannotBeRetriedAfterSpending() {
        jdbc.update("UPDATE user_game_account SET available_amount=200 WHERE user_id='alice'");
        var original=intent("held-game","0","20");original.setOwner("GAME");service.reserve(original);
        assertEquals("DECLINED",service.signGameCredit("alice").getState());
        service.activate("alice","held-game",AssetCommands.fingerprint(original));service.finish(finish(original,"0","20"));
        assertEquals("DECLINED",service.signGameCredit("alice").getState());amounts("100","0","180","0");
        assertEquals(2,count("game_credit_order"));
    }
    private static final class MutableClock extends Clock {
        volatile long time;
        public ZoneId getZone() { return ZoneId.of("UTC"); }
        public Clock withZone(ZoneId zone) { return this; }
        public Instant instant() { return Instant.ofEpochMilli(time); }
        public long millis() { return time; }
    }
}
