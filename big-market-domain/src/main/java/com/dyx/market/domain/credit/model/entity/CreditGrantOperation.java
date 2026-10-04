package com.dyx.market.domain.credit.model.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/** 账户已接受操作的持久终态凭据，包括阻止迟到授予的拒绝凭据。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CreditGrantOperation {
    private String userId;
    private String operationId;
    private String inputHash;
    private String outBusinessNo;
    private BigDecimal amount;
    private String state;
    private String orderId;
    private String errorCode;
    private String errorMessage;
}
