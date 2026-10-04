package com.dyx.market.trigger.api.dto;
import lombok.*;
import java.io.Serializable;
import java.math.BigDecimal;
@Data @Builder @NoArgsConstructor @AllArgsConstructor
public class GameSignReceiptDTO implements Serializable {
    private static final long serialVersionUID=1L;
    private String day;private String state;private BigDecimal amount;private AssetBalanceDTO balance;
}
