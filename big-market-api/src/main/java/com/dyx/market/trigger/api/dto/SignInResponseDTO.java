package com.dyx.market.trigger.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 日历签到应答对象：今日是否已签、本次奖励积分、最新余额与提示文案。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SignInResponseDTO implements Serializable {

    /** 随机模式为积分授予已确认；旧模式保持原签到记录语义。需结合 rewardState 展示。 */
    private Boolean signedToday;

    /** 本次奖励快照；随机模式重复返回同一快照，确认到账金额见 grantedCredit。 */
    private BigDecimal rewardCredit;

    /** 签到完成后的最新积分余额。 */
    private BigDecimal creditBalance;

    /** 面向用户的提示文案，例如“签到成功，+10 积分”或“今日已签到”。 */
    private String message;

    /** 申请快照与确认到账分开；legacy 历史记录仍使用原权益合同。 */
    private String rewardState;
    private BigDecimal grantedCredit;
    private String signDate;
    private BigDecimal rewardMinCredit;
    private BigDecimal rewardMaxCredit;
    private BigDecimal holdingThreshold;
    private Boolean eligible;
    private Boolean canClaim;
    private String claimId;
    private String operationId;

}
