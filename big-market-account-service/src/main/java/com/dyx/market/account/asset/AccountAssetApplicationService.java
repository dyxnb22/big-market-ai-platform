package com.dyx.market.account.asset;

import com.dyx.market.domain.credit.model.entity.TradeEntity;
import com.dyx.market.domain.credit.model.valobj.TradeNameVO;
import com.dyx.market.domain.credit.model.valobj.TradeTypeVO;
import com.dyx.market.domain.credit.service.ICreditAdjustService;
import com.dyx.market.middleware.db.router.DBRouterTemplate;
import com.dyx.market.middleware.db.router.strategy.IDBRouterStrategy;
import com.dyx.market.trigger.api.dto.*;
import com.dyx.market.trigger.api.support.AssetCommands;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.Clock;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.Supplier;

/** P/G and Key holds have one owner and one user-local transaction. */
@Service
@ConditionalOnProperty(name = "account.assets.storage-enabled", havingValue = "true")
public class AccountAssetApplicationService {
    private static final BigDecimal ZERO = new BigDecimal("0.000000");
    private static final ZoneId SITE_ZONE = ZoneId.of("Asia/Shanghai");
    private static final RowMapper<AssetReceiptDTO> RECEIPT = (rs, n) -> AssetReceiptDTO.builder()
            .userId(rs.getString("user_id")).operationId(rs.getString("operation_id"))
            .businessNo(rs.getString("business_no")).inputHash(rs.getString("input_hash"))
            .state(rs.getString("state")).reservedCredit(rs.getBigDecimal("credit"))
            .reservedGameCredit(rs.getBigDecimal("game_credit")).chargedCredit(rs.getBigDecimal("charged_credit"))
            .reservedWalletCredit(optionalAmount(rs,"wallet_credit",rs.getBigDecimal("credit"))).reservedEntitlement(optionalAmount(rs,"entitlement_credit",ZERO)).chargedEntitlement(optionalAmount(rs,"charged_entitlement",ZERO))
            .chargedGameCredit(rs.getBigDecimal("charged_game_credit")).creditOrderId(rs.getString("credit_order_id"))
            .keyId(rs.getString("key_id")).windowKey(rs.getString("window_key"))
            .readyUntil(rs.getLong("ready_until")).reason(rs.getString("reason")).build();
    private final JdbcTemplate jdbc;
    private final IDBRouterStrategy router;
    private final TransactionTemplate transactions;
    private final ICreditAdjustService credit;
    private final Clock clock;
    private final EntitlementLedger entitlements;

    @org.springframework.beans.factory.annotation.Autowired
    public AccountAssetApplicationService(@Qualifier("mysqlDataSource") DataSource dataSource,
            IDBRouterStrategy router, TransactionTemplate transactions, ICreditAdjustService credit, EntitlementLedger entitlements) {
        this(dataSource, router, transactions, credit, Clock.systemUTC(), entitlements);
    }

    AccountAssetApplicationService(DataSource dataSource, IDBRouterStrategy router,
            TransactionTemplate transactions, ICreditAdjustService credit, Clock clock) {
        this(dataSource,router,transactions,credit,clock,new EntitlementLedger(dataSource,router,transactions,credit,clock));
    }

    AccountAssetApplicationService(DataSource dataSource, IDBRouterStrategy router,
            TransactionTemplate transactions, ICreditAdjustService credit, Clock clock, EntitlementLedger entitlements) {
        this.entitlements=entitlements;
        this.jdbc = new JdbcTemplate(dataSource); this.router = router;
        this.transactions = transactions; this.credit = credit;
        this.clock = clock;
    }

    public AssetReceiptDTO reserve(AssetReserveRequestDTO request) {
        String hash = AssetCommands.fingerprint(request);
        return userTransaction(request.getUserId(), () -> {
            lockAccounts(request.getUserId());
            AssetReceiptDTO existing = find(request.getUserId(), request.getOperationId());
            if (existing != null) return checked(existing, hash);
            if (!jdbc.query("SELECT operation_id FROM asset_reservation WHERE user_id=? AND business_no=?",
                    (rs,n) -> rs.getString(1), request.getUserId(), request.getBusinessNo()).isEmpty())
                throw AssetCommands.invalid("同一业务来源不能建立另一份资产预留");
            String window = DateTimeFormatter.BASIC_ISO_DATE.format(Instant.ofEpochMilli(request.getAcceptedAt()).atZone(SITE_ZONE).toLocalDate());
            jdbc.update("""
                    INSERT INTO asset_reservation (user_id,operation_id,business_no,owner,input_hash,
                      credit,game_credit,key_id,key_version,window_key,accepted_at,ready_until,state)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,?,'ACCEPTED')
                    """, request.getUserId(), request.getOperationId(), request.getBusinessNo(), request.getOwner(), hash,
                    AssetCommands.amount(request.getCredit()), AssetCommands.amount(request.getGameCredit()),
                    request.getKeyId(), request.getKeyVersion(), window, request.getAcceptedAt(), request.getReadyUntil());
            AssetBalanceDTO balance = balances(request.getUserId());
            BigDecimal packageHold=request.isUseEntitlements()?entitlements.available(request.getUserId(),request.getEntitlementModel(),request.getAcceptedAt()).min(request.getCredit()):ZERO;
            BigDecimal walletHold=request.getCredit().subtract(packageHold);
            if (request.getReadyUntil() <= clock.millis() || request.getAcceptedAt() > clock.millis() + 30000L)
                return reject(request, "预留意图已过期或接受时间非法");
            String status = jdbc.queryForObject("SELECT account_status FROM user_credit_account WHERE user_id=?", String.class, request.getUserId());
            if (!"open".equals(status) || balance.getAvailableCredit().compareTo(walletHold) < 0
                    || request.isUseEntitlements()&&!request.isAllowCreditFallback()&&walletHold.signum()>0
                    || balance.getAvailableGameCredit().compareTo(request.getGameCredit()) < 0)
                return reject(request, "资产不足或账户已冻结");
            if (request.getKeyId() != null && !holdKey(request, window)) return reject(request, "Key 消费上限不足");
            requireOne(jdbc.update("""
                    UPDATE user_credit_account SET available_amount=available_amount-?,reserved_amount=reserved_amount+?
                    WHERE user_id=? AND account_status='open' AND available_amount>=?
                    """, walletHold, walletHold, request.getUserId(), walletHold));
            if(request.isUseEntitlements()){
                entitlements.hold(request.getUserId(),request.getOperationId(),request.getEntitlementModel(),packageHold,request.getAcceptedAt());
                jdbc.update("UPDATE asset_reservation SET wallet_credit=?,entitlement_credit=? WHERE user_id=? AND operation_id=?",walletHold,packageHold,request.getUserId(),request.getOperationId());
            }
            requireOne(jdbc.update("""
                    UPDATE user_game_account SET available_amount=available_amount-?,reserved_amount=reserved_amount+?
                    WHERE user_id=? AND available_amount>=?
                    """, request.getGameCredit(), request.getGameCredit(), request.getUserId(), request.getGameCredit()));
            requireOne(jdbc.update("UPDATE asset_reservation SET state='READY' WHERE user_id=? AND operation_id=? AND state='ACCEPTED'",
                    request.getUserId(), request.getOperationId()));
            return find(request.getUserId(), request.getOperationId());
        });
    }

    public AssetReceiptDTO activate(String userId, String operationId, String hash) {
        identifiers(userId, operationId);
        return userTransaction(userId, () -> {
            lockAccounts(userId);
            AssetReceiptDTO value = required(userId, operationId, hash);
            if (!"READY".equals(value.getState())) return value;
            if (value.getReadyUntil() <= clock.millis()) return release(value, "EXPIRED", "预留激活前已到期");
            requireOne(jdbc.update("UPDATE asset_reservation SET state='ACTIVE' WHERE user_id=? AND operation_id=? AND state='READY'",
                    userId, operationId));
            return find(userId, operationId);
        });
    }

    public AssetReceiptDTO finish(AssetFinishRequestDTO request) {
        if (request == null) throw AssetCommands.invalid("结算命令不能为空");
        identifiers(request.getUserId(), request.getOperationId());
        BigDecimal p = AssetCommands.amount(request.getChargedCredit()), g = AssetCommands.amount(request.getChargedGameCredit());
        return userTransaction(request.getUserId(), () -> {
            lockAccounts(request.getUserId());
            AssetReceiptDTO value = required(request.getUserId(), request.getOperationId(), request.getInputHash());
            if ("SETTLED".equals(value.getState())) {
                if (p.compareTo(value.getChargedCredit().add(value.getChargedEntitlement())) != 0 || g.compareTo(value.getChargedGameCredit()) != 0)
                    throw AssetCommands.invalid("原资产结算金额不能改变");
                return value;
            }
            if (!"ACTIVE".equals(value.getState())) throw AssetCommands.invalid("只能结算已确认激活的资产预留");
            if (p.compareTo(value.getReservedCredit()) > 0 || g.compareTo(value.getReservedGameCredit()) > 0)
                throw AssetCommands.invalid("结算不能超过原预留上界");
            // Restore original P hold before the legacy debit, all inside this transaction.
            unhold(value);
            BigDecimal packageCharge=p.min(value.getReservedEntitlement()),walletCharge=p.subtract(packageCharge);
            if(value.getReservedEntitlement().signum()>0)entitlements.finish(request.getUserId(),request.getOperationId(),packageCharge);
            String orderId = null;
            if (walletCharge.signum() > 0) {
                orderId = DBRouterTemplate.executeOnShard(router, request.getUserId(), () -> credit.createOrder(TradeEntity.builder()
                        .userId(request.getUserId()).tradeName(TradeNameVO.OPENAI_PAY).tradeType(TradeTypeVO.REVERSE)
                        .amount(walletCharge.negate()).outBusinessNo(ledgerSource(value)).build()));
            }
            if (g.signum() > 0) {
                requireOne(jdbc.update("UPDATE user_game_account SET available_amount=available_amount-? WHERE user_id=? AND available_amount>=?",
                        g, request.getUserId(), g));
                jdbc.update("INSERT INTO game_credit_order (user_id,business_no,amount,trade_type) VALUES (?,?,?,'consume')",
                        request.getUserId(), value.getBusinessNo(), g.negate());
            }
            settleKey(value, walletCharge);
            requireOne(jdbc.update("""
                    UPDATE asset_reservation SET state='SETTLED',charged_credit=?,charged_game_credit=?,credit_order_id=?
                    WHERE user_id=? AND operation_id=? AND state='ACTIVE'
                    """, walletCharge, g, orderId, request.getUserId(), request.getOperationId()));
            if(value.getReservedEntitlement().signum()>0)jdbc.update("UPDATE asset_reservation SET charged_entitlement=? WHERE user_id=? AND operation_id=?",packageCharge,request.getUserId(),request.getOperationId());
            return find(request.getUserId(), request.getOperationId());
        });
    }

    public AssetReceiptDTO cancel(AssetReserveRequestDTO request) {
        String hash = AssetCommands.fingerprint(request);
        return userTransaction(request.getUserId(), () -> {
            lockAccounts(request.getUserId());
            AssetReceiptDTO value = find(request.getUserId(), request.getOperationId());
            if (value == null) {
                // A durable tombstone closes NOT_FOUND before a delayed reserve can arrive.
                jdbc.update("""
                        INSERT INTO asset_reservation (user_id,operation_id,business_no,owner,input_hash,credit,
                          game_credit,key_id,key_version,window_key,accepted_at,ready_until,state,reason)
                        VALUES (?,?,?,?,?,?,?,?,?,?,?,?,'CANCELLED','原意图已取消')
                        """, request.getUserId(), request.getOperationId(), request.getBusinessNo(), request.getOwner(), hash,
                        request.getCredit(), request.getGameCredit(), request.getKeyId(), request.getKeyVersion(),
                        DateTimeFormatter.BASIC_ISO_DATE.format(Instant.ofEpochMilli(request.getAcceptedAt()).atZone(SITE_ZONE).toLocalDate()), request.getAcceptedAt(), request.getReadyUntil());
                return find(request.getUserId(), request.getOperationId());
            }
            checked(value, hash);
            if ("ACTIVE".equals(value.getState())) throw AssetCommands.invalid("已激活操作须依据执行事实结算，不能取消预留");
            return "READY".equals(value.getState()) ? release(value, "CANCELLED", "用户取消未激活意图") : value;
        });
    }

    public AssetReceiptDTO query(String userId, String operationId) {
        identifiers(userId, operationId);
        return DBRouterTemplate.executeOnShard(router, userId, () -> {
            AssetReceiptDTO value = find(userId, operationId);
            return value == null ? AssetReceiptDTO.builder().userId(userId).operationId(operationId).state("NOT_FOUND").build() : value;
        });
    }

    public AssetBalanceDTO balance(String userId) {
        AssetCommands.identifier(userId, 32);
        return DBRouterTemplate.executeOnShard(router, userId, () -> balances(userId));
    }
    public GameSignReceiptDTO signGameCredit(String user){
        AssetCommands.identifier(user,32);
        String day=DateTimeFormatter.BASIC_ISO_DATE.format(clock.instant().atZone(SITE_ZONE).toLocalDate()),source="gs_"+user+"_"+day;
        return userTransaction(user,()->{
            lockAccounts(user);
            var old=jdbc.queryForList("SELECT amount,trade_type FROM game_credit_order WHERE user_id=? AND business_no=?",user,source);
            BigDecimal amount;String state;
            if(old.isEmpty()){
                var balance=balances(user);boolean eligible=balance.getAvailableGameCredit().add(balance.getReservedGameCredit()).compareTo(new BigDecimal("200"))<0;
                amount=eligible?new BigDecimal("40.000000"):ZERO;state=eligible?"GRANTED":"DECLINED";
                if(eligible)requireOne(jdbc.update("UPDATE user_game_account SET available_amount=available_amount+? WHERE user_id=?",amount,user));
                jdbc.update("INSERT INTO game_credit_order (user_id,business_no,amount,trade_type) VALUES (?,?,?,?)",user,source,amount,eligible?"sign":"sign_declined");
            }else{amount=(BigDecimal)old.get(0).get("amount");state="sign".equals(old.get(0).get("trade_type"))?"GRANTED":"DECLINED";}
            return GameSignReceiptDTO.builder().day(day).state(state).amount(amount).balance(balances(user)).build();
        });
    }
    public List<KeyWindowUsageDTO> keyUsage(String user,String key){
        identifiers(user,key);String day=DateTimeFormatter.BASIC_ISO_DATE.format(clock.instant().atZone(SITE_ZONE).toLocalDate());
        return DBRouterTemplate.executeOnShard(router,user,()->jdbc.query("SELECT * FROM account_key_window WHERE user_id=? AND key_id=? AND window_key IN ('lifetime',?) ORDER BY window_key",(rs,n)->{
            BigDecimal limit=rs.getBigDecimal("credit_limit"),used=rs.getBigDecimal("used_credit"),held=rs.getBigDecimal("held_credit");
            return KeyWindowUsageDTO.builder().window(rs.getString("window_key")).limit(limit).used(used).held(held).remaining(limit.subtract(used).subtract(held).max(ZERO)).build();
        },user,key,day));
    }

    public int expireReady(int database, int limit) {
        if ((database != 1 && database != 2) || limit < 1 || limit > 100) throw AssetCommands.invalid("预留扫描范围非法");
        List<AssetReceiptDTO> expired = DBRouterTemplate.executeOnDb(router, database, () -> jdbc.query(
                "SELECT * FROM asset_reservation WHERE state='READY' AND ready_until<=? ORDER BY ready_until LIMIT ?",
                RECEIPT, clock.millis(), limit));
        int count = 0;
        for (AssetReceiptDTO value : expired) {
            boolean released = userTransaction(value.getUserId(), () -> {
                lockAccounts(value.getUserId());
                AssetReceiptDTO current = required(value.getUserId(), value.getOperationId(), value.getInputHash());
                if (!"READY".equals(current.getState()) || current.getReadyUntil() > clock.millis()) return false;
                release(current, "EXPIRED", "未激活预留到期"); return true;
            });
            if (released) count++;
        }
        return count;
    }

    private boolean holdKey(AssetReserveRequestDTO request, String day) {
        if (request.getCredit().compareTo(request.getKeySingleLimit()) > 0) return false;
        for (String window : List.of("lifetime", day)) {
            BigDecimal cap = "lifetime".equals(window) ? request.getKeyTotalLimit() : request.getKeyDailyLimit();
            jdbc.update("""
                    INSERT INTO account_key_window (user_id,key_id,window_key,policy_version,credit_limit)
                    VALUES (?,?,?,?,?) ON DUPLICATE KEY UPDATE
                    credit_limit=CASE WHEN policy_version<=VALUES(policy_version) THEN VALUES(credit_limit) ELSE credit_limit END,
                    policy_version=GREATEST(policy_version,VALUES(policy_version))
                    """, request.getUserId(), request.getKeyId(), window, request.getKeyVersion(), cap);
            BigDecimal room = jdbc.queryForObject("SELECT credit_limit-used_credit-held_credit FROM account_key_window WHERE user_id=? AND key_id=? AND window_key=? FOR UPDATE",
                    BigDecimal.class, request.getUserId(), request.getKeyId(), window);
            if (room == null || room.compareTo(request.getCredit()) < 0) return false;
        }
        for (String window : List.of("lifetime", day)) requireOne(jdbc.update("""
                UPDATE account_key_window SET held_credit=held_credit+?
                WHERE user_id=? AND key_id=? AND window_key=? AND credit_limit-used_credit-held_credit>=?
                """, request.getCredit(), request.getUserId(), request.getKeyId(), window, request.getCredit()));
        return true;
    }

    private void settleKey(AssetReceiptDTO value, BigDecimal charged) {
        if (value.getKeyId() == null) return;
        for (String window : List.of("lifetime", value.getWindowKey())) requireOne(jdbc.update("""
                UPDATE account_key_window SET held_credit=held_credit-?,used_credit=used_credit+?
                WHERE user_id=? AND key_id=? AND window_key=? AND held_credit>=?
                """, value.getReservedCredit(), charged, value.getUserId(), value.getKeyId(), window, value.getReservedCredit()));
    }
    private AssetReceiptDTO reject(AssetReserveRequestDTO request, String reason) {
        requireOne(jdbc.update("UPDATE asset_reservation SET state='REJECTED',reason=? WHERE user_id=? AND operation_id=? AND state='ACCEPTED'",
                reason, request.getUserId(), request.getOperationId()));
        return find(request.getUserId(), request.getOperationId());
    }
    private AssetReceiptDTO release(AssetReceiptDTO value, String state, String reason) {
        unhold(value); settleKey(value, ZERO);
        if(value.getReservedEntitlement().signum()>0)entitlements.finish(value.getUserId(),value.getOperationId(),ZERO);
        requireOne(jdbc.update("UPDATE asset_reservation SET state=?,reason=? WHERE user_id=? AND operation_id=? AND state='READY'",
                state, reason, value.getUserId(), value.getOperationId()));
        return find(value.getUserId(), value.getOperationId());
    }
    private void unhold(AssetReceiptDTO value) {
        requireOne(jdbc.update("UPDATE user_credit_account SET available_amount=available_amount+?,reserved_amount=reserved_amount-? WHERE user_id=? AND reserved_amount>=?",
                value.getReservedWalletCredit(), value.getReservedWalletCredit(), value.getUserId(), value.getReservedWalletCredit()));
        requireOne(jdbc.update("UPDATE user_game_account SET available_amount=available_amount+?,reserved_amount=reserved_amount-? WHERE user_id=? AND reserved_amount>=?",
                value.getReservedGameCredit(), value.getReservedGameCredit(), value.getUserId(), value.getReservedGameCredit()));
    }
    private void lockAccounts(String userId) {
        // Duplicate INSERT IGNORE takes an S lock; two callers then deadlock
        // upgrading it to X. The no-op upsert serializes on X immediately.
        jdbc.update("INSERT INTO user_credit_account (user_id,total_amount,available_amount,reserved_amount,account_status) VALUES (?,0,0,0,'open') ON DUPLICATE KEY UPDATE user_id=user_credit_account.user_id", userId);
        jdbc.query("SELECT user_id FROM user_credit_account WHERE user_id=? FOR UPDATE", (rs,n) -> rs.getString(1), userId);
        jdbc.update("INSERT INTO user_game_account (user_id) VALUES (?) ON DUPLICATE KEY UPDATE user_id=user_game_account.user_id", userId);
        jdbc.query("SELECT user_id FROM user_game_account WHERE user_id=? FOR UPDATE", (rs,n) -> rs.getString(1), userId);
    }
    private AssetBalanceDTO balances(String userId) {
        var rows = jdbc.query("""
                SELECT p.available_amount,p.reserved_amount,COALESCE(g.available_amount,0),COALESCE(g.reserved_amount,0)
                FROM user_credit_account p LEFT JOIN user_game_account g ON g.user_id=p.user_id WHERE p.user_id=?
                """, (rs,n) -> AssetBalanceDTO.builder().availableCredit(rs.getBigDecimal(1)).reservedCredit(rs.getBigDecimal(2))
                .availableGameCredit(rs.getBigDecimal(3)).reservedGameCredit(rs.getBigDecimal(4)).build(), userId);
        return rows.isEmpty() ? AssetBalanceDTO.builder().availableCredit(ZERO).reservedCredit(ZERO).availableGameCredit(ZERO).reservedGameCredit(ZERO).build() : rows.get(0);
    }
    private AssetReceiptDTO find(String userId, String operationId) {
        List<AssetReceiptDTO> rows = jdbc.query("SELECT * FROM asset_reservation WHERE user_id=? AND operation_id=?", RECEIPT, userId, operationId);
        return rows.isEmpty() ? null : rows.get(0);
    }
    private AssetReceiptDTO required(String userId, String operationId, String hash) {
        AssetReceiptDTO value = find(userId, operationId);
        if (value == null) throw AssetCommands.invalid("原资产操作不存在");
        return checked(value, hash);
    }
    private static AssetReceiptDTO checked(AssetReceiptDTO value, String hash) {
        if (hash == null || !hash.equals(value.getInputHash())) throw AssetCommands.invalid("同一资产操作编号不能用于不同内容");
        return value;
    }
    private static void identifiers(String user, String operation) { AssetCommands.identifier(user,32); AssetCommands.identifier(operation,64); }
    private static void requireOne(int rows) { if (rows != 1) throw new IllegalStateException("Asset state transition conflict"); }
    private <T> T userTransaction(String user, Supplier<T> action) {
        return DBRouterTemplate.executeOnShard(router, user, () -> transactions.execute(tx -> action.get()));
    }
    private static String ledgerSource(AssetReceiptDTO value) { return "as_" + value.getInputHash().substring(0,40); }
    private static BigDecimal optionalAmount(java.sql.ResultSet rs,String column,BigDecimal fallback)throws java.sql.SQLException{
        var columns=rs.getMetaData();for(int i=1;i<=columns.getColumnCount();i++)if(column.equalsIgnoreCase(columns.getColumnLabel(i))){BigDecimal value=rs.getBigDecimal(column);return value==null?fallback:value;}return fallback;
    }
}
