package com.dyx.market.trigger.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TaskProgressReceiptResponseDTO implements Serializable {
    private String userId;
    private String eventId;
    private String orderId;
    /** APPLIED or DUPLICATE, only after market's local transaction commits. */
    private String state;
}
