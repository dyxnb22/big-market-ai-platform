package com.dyx.market.chatbot.billing;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.Date;

/** 持久调用凭据；不保存供应商密钥或用户输入正文。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChatInvocation {

    public static final String CREATED = "created";
    public static final String DEDUCTING = "deducting";
    public static final String DEDUCTED = "deducted";
    public static final String CALLING = "calling";
    public static final String SUCCEEDED = "succeeded";
    public static final String FAILED = "failed";
    public static final String REJECTED = "rejected";
    public static final String LEGACY_PENDING = "legacy_pending";

    private Long id;
    private String invocationId;
    private String userId;
    private String requestId;
    private String requestHash;
    private String provider;
    private String model;
    private String baseUrl;
    private String priceVersion;
    private BigDecimal quotedCredit;
    private String state;
    private String responseJson;
    private String errorCode;
    private String errorMessage;
    private Date createTime;
    private Date updateTime;

    // 对现有 market 扣费会话的只读连接；其状态仍由原 Owner 推进。
    private String deductState;
    private String refundState;
    private Integer deductAmount;

    public boolean isTerminal() {
        return SUCCEEDED.equals(state) || FAILED.equals(state) || REJECTED.equals(state);
    }
}
