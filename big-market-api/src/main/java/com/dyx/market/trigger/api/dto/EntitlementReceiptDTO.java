package com.dyx.market.trigger.api.dto;
import lombok.*;
import java.io.Serializable;
@Data @Builder @NoArgsConstructor @AllArgsConstructor
public class EntitlementReceiptDTO implements Serializable {
    private static final long serialVersionUID=1L;
    private String state;private String batchId;private String creditOrderId;
    /** Recorded in the account grant transaction; null for older grants without this fact. */
    private Long grantedAt;
}
