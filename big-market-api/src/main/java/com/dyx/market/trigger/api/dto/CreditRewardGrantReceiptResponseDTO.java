package com.dyx.market.trigger.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CreditRewardGrantReceiptResponseDTO implements Serializable {
    private String userId;
    private String operationId;
    private String inputHash;
    private String outBusinessNo;
    private BigDecimal amount;
    /** NOT_FOUND / ACCEPTED / SUCCESS / REJECTED。 */
    private String state;
    private String orderId;
    private String errorCode;
    private String errorMessage;
}
