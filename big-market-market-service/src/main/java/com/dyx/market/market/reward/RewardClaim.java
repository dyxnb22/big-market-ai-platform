package com.dyx.market.market.reward;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;

@Data
@Builder
public class RewardClaim {
    private long id;
    private String claimId;
    private String userId;
    private String taskId;
    private String windowKey;
    private int ruleVersion;
    private String budgetId;
    private BigDecimal rewardCredit;
    private String tradeName;
    private BigDecimal holdingThreshold;
    private Long signQuotaSku;
    private String sourceReference;
    private String outBusinessNo;
    private int attempt;
    private String operationId;
    private String state;
    private String creditOrderId;
    private String lastError;
    private int reconcileCount;
}
