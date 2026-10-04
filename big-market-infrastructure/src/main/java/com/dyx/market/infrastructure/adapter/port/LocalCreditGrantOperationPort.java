package com.dyx.market.infrastructure.adapter.port;

import com.dyx.market.domain.credit.adapter.port.ICreditGrantOperationPort;
import com.dyx.market.domain.credit.model.entity.CreditGrantCommand;
import com.dyx.market.domain.credit.model.entity.CreditGrantOperation;
import com.dyx.market.middleware.db.router.DBRouterTemplate;
import com.dyx.market.middleware.db.router.strategy.IDBRouterStrategy;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.util.List;

/**
 * 新奖励操作的本地凭据；只在 credit/account 事务中写，不改变旧交易键。
 * 该端口不发布消息，也不拥有全局奖励预算。
 */
@Component
public class LocalCreditGrantOperationPort implements ICreditGrantOperationPort {
    private final JdbcTemplate jdbc;
    private final IDBRouterStrategy router;
    @Value("${account.assets.storage-enabled:false}")
    private boolean assetsEnabled;

    public LocalCreditGrantOperationPort(@Qualifier("mysqlDataSource") DataSource dataSource,
                                         IDBRouterStrategy router) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.router = router;
    }

    @Override
    public void begin(String userId, CreditGrantCommand command, String outBusinessNo, BigDecimal amount) {
        DBRouterTemplate.executeOnShard(router, userId, () -> jdbc.update("""
                INSERT INTO credit_grant_operation
                  (user_id, operation_id, input_hash, out_business_no, amount, state)
                VALUES (?, ?, ?, ?, ?, 'ACCEPTED')
                """, userId, command.getOperationId(), command.getInputHash(), outBusinessNo, amount));
    }

    @Override
    public CreditGrantOperation find(String userId, String operationId) {
        return DBRouterTemplate.executeOnShard(router, userId, () -> {
            List<CreditGrantOperation> rows = jdbc.query("""
                    SELECT user_id, operation_id, input_hash, out_business_no, amount,
                      state, order_id, error_code, error_message
                    FROM credit_grant_operation WHERE user_id = ? AND operation_id = ?
                    """, (rs, rowNum) -> CreditGrantOperation.builder()
                    .userId(rs.getString("user_id")).operationId(rs.getString("operation_id"))
                    .inputHash(rs.getString("input_hash")).outBusinessNo(rs.getString("out_business_no"))
                    .amount(rs.getBigDecimal("amount")).state(rs.getString("state"))
                    .orderId(rs.getString("order_id")).errorCode(rs.getString("error_code"))
                    .errorMessage(rs.getString("error_message")).build(), userId, operationId);
            return rows.isEmpty() ? null : rows.get(0);
        });
    }

    @Override
    public void succeed(String userId, CreditGrantCommand command, String orderId) {
        updateTerminal(userId, command, "SUCCESS", orderId, null, null);
    }

    @Override
    public void reject(String userId, CreditGrantCommand command, String code, String message) {
        updateTerminal(userId, command, "REJECTED", null, code, message);
    }

    private void updateTerminal(String userId, CreditGrantCommand command, String state,
                                String orderId, String code, String message) {
        int affected = DBRouterTemplate.executeOnShard(router, userId, () -> jdbc.update("""
                UPDATE credit_grant_operation SET state = ?, order_id = ?, error_code = ?,
                  error_message = ?, update_time = CURRENT_TIMESTAMP(3)
                WHERE user_id = ? AND operation_id = ? AND input_hash = ? AND state = 'ACCEPTED'
                """, state, orderId, code, message, userId, command.getOperationId(), command.getInputHash()));
        if (affected != 1) {
            throw new IllegalStateException("奖励操作终态迁移冲突");
        }
    }

    @Override
    public int grantEligible(String userId, BigDecimal amount, BigDecimal eligibleHoldingBelow) {
        String holding = assetsEnabled ? "available_amount + reserved_amount" : "available_amount";
        return DBRouterTemplate.executeOnShard(router, userId, () -> jdbc.update("""
                UPDATE user_credit_account SET total_amount = total_amount + ?,
                  available_amount = available_amount + ?, update_time = CURRENT_TIMESTAMP
                WHERE user_id = ? AND account_status = 'open' AND
                """ + holding + " < ?", amount, amount, userId, eligibleHoldingBelow));
    }
}
