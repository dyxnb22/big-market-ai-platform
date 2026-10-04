package com.dyx.market.trigger.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.math.BigDecimal;

/** 当前新请求的只读报价；接受请求后仍以持久账单的原价格快照结算。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChatbotPricingResponseDTO implements Serializable {
    private boolean available;
    private String replyMode;
    private String model;
    private String priceMode;
    private BigDecimal quotedCredit;
}
