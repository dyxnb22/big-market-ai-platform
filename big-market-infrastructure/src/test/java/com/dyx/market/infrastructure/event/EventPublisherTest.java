package com.dyx.market.infrastructure.event;

import com.dyx.market.domain.task.model.entity.TaskEntity;
import com.dyx.market.infrastructure.adapter.repository.TaskRepository;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

public class EventPublisherTest {
    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final List<CorrelationData> confirms = new ArrayList<>();
    private final List<String> messageIds = new ArrayList<>();

    private EventPublisher publisher(boolean ack) {
        doAnswer(call -> {
            CorrelationData correlation = call.getArgument(4);
            confirms.add(correlation);
            MessagePostProcessor processor = call.getArgument(3);
            Message message = processor.postProcessMessage(new Message(new byte[0], new MessageProperties()));
            messageIds.add(message.getMessageProperties().getMessageId());
            correlation.getFuture().complete(new CorrelationData.Confirm(ack, ack ? null : "rejected"));
            return null;
        }).when(rabbit).convertAndSend(eq(""), anyString(), any(Object.class),
                any(MessagePostProcessor.class), any(CorrelationData.class));
        EventPublisher publisher = new EventPublisher();
        ReflectionTestUtils.setField(publisher, "rabbitTemplate", rabbit);
        return publisher;
    }

    @Test
    public void rawPayloadWithoutBusinessIdStillWaitsForBrokerConfirmation() {
        publisher(true).publish("reward_grant", "{\"data\":{}}");
        assertNotNull(confirms.get(0).getId());
        assertFalse(confirms.get(0).getId().isBlank());
        assertNull(messageIds.get(0));
        assertTrue(confirms.get(0).getFuture().isDone());
    }

    @Test
    public void duplicateBusinessSourceUsesIndependentTransportConfirmations() {
        EventPublisher publisher = publisher(true);
        publisher.publish("reward_grant", "{}", "original-event-1");
        publisher.publish("reward_grant", "{}", "original-event-1");
        assertEquals(List.of("original-event-1", "original-event-1"), messageIds);
        assertNotEquals(confirms.get(0).getId(), confirms.get(1).getId());
    }

    @Test
    public void outboxRetryRetainsPersistedMessageIdInBrokerProperties() {
        TaskRepository repository = new TaskRepository();
        ReflectionTestUtils.setField(repository, "eventPublisher", publisher(true));
        TaskEntity task = new TaskEntity();
        task.setTopic("reward_grant");
        task.setMessageId("persisted-event-1");
        task.setMessage("{\"id\":\"persisted-event-1\"}");
        repository.sendMessage(task);
        repository.sendMessage(task);
        assertEquals(List.of("persisted-event-1", "persisted-event-1"), messageIds);
        assertNotEquals(confirms.get(0).getId(), confirms.get(1).getId());
    }

    @Test
    public void brokerNackCannotBeReportedAsSuccessfulPublication() {
        try {
            publisher(false).publish("reward_grant", "{}", "original-event-1");
            fail("A nack must fail dispatch");
        } catch (IllegalStateException expected) {
            assertEquals("RabbitMQ publish was not durably confirmed", expected.getMessage());
        }
    }
}
