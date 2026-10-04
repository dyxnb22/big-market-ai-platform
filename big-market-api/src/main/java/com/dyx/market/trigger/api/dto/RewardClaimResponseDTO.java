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
public class RewardClaimResponseDTO implements Serializable {
    private String taskId;
    private String title;
    private boolean enabled;
    private boolean eligible;
    private boolean canClaim;
    private boolean canRetry;
    private BigDecimal rewardCredit;
    private String claimId;
    private String operationId;
    private String sourceOrderId;
    private String creditOrderId;
    private String state;
    private String message;
    /** Qualification progress is independent of the claim/credit delivery state. */
    private Integer progressCount;
    private Integer progressTarget;
    private String progressState;
}
