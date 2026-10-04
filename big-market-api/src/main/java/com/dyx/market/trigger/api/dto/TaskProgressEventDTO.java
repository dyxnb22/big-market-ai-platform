package com.dyx.market.trigger.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/** Owner-verifiable fact, not a client-provided progress count or reward. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TaskProgressEventDTO implements Serializable {
    private String eventId;
    private String eventType;
    private String userId;
    private String orderId;
    private Long activityId;
    private long occurredAt;
    private int resultVersion;
}
