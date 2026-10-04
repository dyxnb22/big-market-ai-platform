package com.dyx.market.trigger.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Date;

/** 按次调用账单；未知金额使用 null，与确认未消费的 0 区分。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChatUsageBillResponseDTO implements Serializable {
    private String invocationId;
    private String requestId;
    private String provider;
    private String model;
    private String priceMode;
    private String priceVersion;
    private BigDecimal quotedCredit;
    private String invocationState;
    private String billingState;
    private BigDecimal chargedCredit;
    private BigDecimal refundedCredit;
    private BigDecimal netCredit;
    private String debitBusinessNo;
    private String refundBusinessNo;
    private String message;
    private Date createTime;
    private Date updateTime;
}
