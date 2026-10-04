package com.dyx.market.domain.reward.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Immutable business facts carried by the task-progress Outbox; no reward amount. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TaskProgressEvent {
    public static final String TOPIC = "task_progress";
    public static final String RAFFLE_DRAW_COMPLETED = "RAFFLE_DRAW_COMPLETED";
    public static final int RESULT_VERSION = 1;

    private String eventId;
    private String eventType;
    private String userId;
    private String orderId;
    private Long activityId;
    /** Persisted award time in epoch milliseconds, read within the original award transaction. */
    private long occurredAt;
    private int resultVersion;
}
