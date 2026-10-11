package com.dyx.market.message.job.reward;

import com.dyx.market.types.util.JsonUtils;
import com.dyx.market.domain.reward.model.TaskProgressEvent;
import com.dyx.market.trigger.api.IMarketTaskProgressService;
import com.dyx.market.trigger.api.dto.TaskProgressEventDTO;
import com.dyx.market.trigger.api.dto.TaskProgressReceiptResponseDTO;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.types.event.BaseEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Date;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

public class TaskProgressConsumerTest {
    private TaskProgressConsumer consumer;
    private IMarketTaskProgressService market;
    private TaskProgressEventDTO event;
    private String payload;
    @BeforeEach public void setUp() {
        consumer=new TaskProgressConsumer(); market=mock(IMarketTaskProgressService.class);
        ReflectionTestUtils.setField(consumer,"market",market);
        event=TaskProgressEventDTO.builder().userId("user1").eventId("11111111111").orderId("000000000001")
                .eventType(TaskProgressEvent.RAFFLE_DRAW_COMPLETED).activityId(100401L).occurredAt(1780000000000L).resultVersion(1).build();
        payload=JsonUtils.toJSONString(BaseEvent.EventMessage.<TaskProgressEventDTO>builder()
                .id(event.getEventId()).timestamp(new Date()).data(event).build());
    }
    private Response<TaskProgressReceiptResponseDTO> receipt(String state) {
        return Response.<TaskProgressReceiptResponseDTO>builder().code("0000")
                .data(TaskProgressReceiptResponseDTO.builder().userId(event.getUserId()).eventId(event.getEventId())
                        .orderId(event.getOrderId()).state(state).build()).build();
    }
    @Test public void committedReceiptOrDuplicateMayBeAcknowledged() {
        when(market.accept(any())).thenReturn(receipt("APPLIED"),receipt("DUPLICATE"));
        consumer.consume(payload); consumer.consume(payload); verify(market,times(2)).accept(any());
    }
    @Test public void lostReplyAfterCommitRedeliversTheSameEventWithoutAnotherProgressEffect() {
        Set<String> committed=new HashSet<>();
        when(market.accept(any())).thenAnswer(i->{ TaskProgressEventDTO input=i.getArgument(0);
            assertEquals(event.getEventId(),input.getEventId());
            if (committed.add(input.getEventId())) throw new IllegalStateException("fixture reply lost after owner commit");
            return receipt("DUPLICATE");
        });
        assertThrows(IllegalStateException.class,()->consumer.consume(payload));
        consumer.consume(payload); assertEquals(1,committed.size());
    }
    @Test public void inconclusiveOrForeignReceiptsAreNotAcknowledged() {
        when(market.accept(any())).thenReturn(null,Response.<TaskProgressReceiptResponseDTO>builder().code("0001").build(),receipt("PENDING"));
        for (int i=0;i<3;i++) assertThrows(IllegalStateException.class,()->consumer.consume(payload));
        var wrong=receipt("APPLIED"); wrong.getData().setUserId("other-user");
        when(market.accept(any())).thenReturn(wrong);
        assertThrows(IllegalStateException.class,()->consumer.consume(payload));
    }
    @Test public void malformedOrMismatchedEnvelopeNeverReachesTheOwner() {
        assertThrows(IllegalArgumentException.class,()->consumer.consume("{}"));
        assertThrows(IllegalArgumentException.class,()->consumer.consume(payload.replace("\"id\":\"11111111111\"","\"id\":\"22222222222\"")));
        assertThrows(IllegalArgumentException.class,()->consumer.consume(payload.replace(TaskProgressEvent.RAFFLE_DRAW_COMPLETED,"UNSUPPORTED")));
        verifyNoInteractions(market);
    }
}
