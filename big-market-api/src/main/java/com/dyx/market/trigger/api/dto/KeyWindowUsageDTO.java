package com.dyx.market.trigger.api.dto;
import lombok.*;
import java.io.Serializable;
import java.math.BigDecimal;
@Data @Builder @NoArgsConstructor @AllArgsConstructor
public class KeyWindowUsageDTO implements Serializable {
    private static final long serialVersionUID=1L;
    private String window;private BigDecimal limit;private BigDecimal used;private BigDecimal held;private BigDecimal remaining;
}
