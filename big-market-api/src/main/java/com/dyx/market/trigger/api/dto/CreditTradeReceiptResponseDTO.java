package com.dyx.market.trigger.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 按原业务号查询已提交的账户交易事实。
 * NOT_FOUND 仅表示查询时没有订单，不能作为迟到写入已取消的证明。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CreditTradeReceiptResponseDTO implements Serializable {
    private String state;
    private String userId;
    private String outBusinessNo;
    private String orderId;
    private String tradeName;
    private String tradeType;
    private BigDecimal tradeAmount;
}
