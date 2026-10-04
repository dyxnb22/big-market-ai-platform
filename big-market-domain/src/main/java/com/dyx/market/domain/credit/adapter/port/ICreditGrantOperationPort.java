package com.dyx.market.domain.credit.adapter.port;

import com.dyx.market.domain.credit.model.entity.CreditGrantCommand;
import com.dyx.market.domain.credit.model.entity.CreditGrantOperation;

import java.math.BigDecimal;

/** 操作凭据和条件授予与账户、订单、交易 Outbox 使用同一本地事务。 */
public interface ICreditGrantOperationPort {
    void begin(String userId, CreditGrantCommand command, String outBusinessNo, BigDecimal amount);

    CreditGrantOperation find(String userId, String operationId);

    void succeed(String userId, CreditGrantCommand command, String orderId);

    void reject(String userId, CreditGrantCommand command, String code, String message);

    /** 账户行已经存在时按当前持有量条件更新，返回 1 表示授予成功。 */
    int grantEligible(String userId, BigDecimal amount, BigDecimal eligibleHoldingBelow);
}
