package com.dyx.market.market.reward;

import com.dyx.market.domain.reward.model.TaskProgressEvent;
import com.dyx.market.trigger.api.dto.TaskProgressEventDTO;
import com.dyx.market.trigger.api.dto.TaskProgressReceiptResponseDTO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class TaskProgressApplicationService {
    private final TaskProgressRepository repository;
    @Value("${rewards.tasks.storage-enabled:false}") private boolean storageEnabled;

    public TaskProgressApplicationService(TaskProgressRepository repository) { this.repository = repository; }
    public boolean isEnabled() { return storageEnabled; }
    public TaskProgressRepository.Progress firstDraw(String userId) { requireStorage(); return repository.firstDraw(userId); }

    public TaskProgressReceiptResponseDTO accept(TaskProgressEventDTO input) {
        requireStorage();
        if (input == null) throw new IllegalArgumentException("Missing task progress event");
        if("AI_CALL_SETTLED".equals(input.getEventType())) {
            String state=repository.paidModelEvent(input);
            return TaskProgressReceiptResponseDTO.builder().userId(input.getUserId()).eventId(input.getEventId()).orderId(input.getOrderId()).state(state).build();
        }
        TaskProgressEvent event = TaskProgressEvent.builder().eventId(input.getEventId()).eventType(input.getEventType())
                .userId(input.getUserId()).orderId(input.getOrderId()).activityId(input.getActivityId())
                .occurredAt(input.getOccurredAt()).resultVersion(input.getResultVersion()).build();
        String state = repository.accept(event);
        return TaskProgressReceiptResponseDTO.builder().userId(event.getUserId()).eventId(event.getEventId())
                .orderId(event.getOrderId()).state(state).build();
    }
    private void requireStorage() { if (!storageEnabled) throw new IllegalStateException("Task progress storage is not enabled"); }
}
