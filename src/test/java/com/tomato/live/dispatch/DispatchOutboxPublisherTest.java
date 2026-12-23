package com.tomato.live.dispatch;

import com.tomato.live.dispatch.config.DispatchRabbitConfig;
import com.tomato.live.dispatch.dto.DispatchMessage;
import com.tomato.live.dispatch.entity.DispatchOutbox;
import com.tomato.live.dispatch.repository.DispatchOutboxRepository;
import com.tomato.live.dispatch.service.DispatchOutboxPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DispatchOutboxPublisherTest {
    private DispatchOutboxRepository outboxRepository;
    private RabbitTemplate rabbitTemplate;
    private DispatchOutboxPublisher publisher;
    private DispatchOutbox outbox;

    @BeforeEach
    void setUp() {
        outboxRepository = mock(DispatchOutboxRepository.class);
        rabbitTemplate = mock(RabbitTemplate.class);
        publisher = new DispatchOutboxPublisher(outboxRepository, rabbitTemplate);
        outbox = new DispatchOutbox(
                null,
                UUID.randomUUID() + "|" + UUID.randomUUID() + "|17.38|78.48");
        when(outboxRepository.claimDue(any(), eq(10))).thenReturn(List.of(outbox));
    }

    @Test
    void marksOutboxPublishedOnlyAfterBrokerAcknowledgement() {
        doAnswer(invocation -> {
            DispatchMessage message = invocation.getArgument(2);
            MessagePostProcessor postProcessor = invocation.getArgument(3);
            CorrelationData correlation = invocation.getArgument(4);
            assertEquals(UUID.fromString(outbox.getPayload().split("\\|")[0]),
                    message.orderId());
            Message processed = postProcessor.postProcessMessage(
                    new Message(new byte[0], new MessageProperties()));
            assertEquals(MessageDeliveryMode.PERSISTENT,
                    processed.getMessageProperties().getDeliveryMode());
            correlation.getFuture().complete(
                    new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).convertAndSend(
                eq(DispatchRabbitConfig.EXCHANGE),
                eq(DispatchRabbitConfig.ROUTING_KEY),
                any(DispatchMessage.class),
                any(),
                any(CorrelationData.class));

        publisher.publishPending();

        assertEquals("PUBLISHED", outbox.getStatus());
        verify(outboxRepository).claimDue(any(), eq(10));
    }

    @Test
    void schedulesRetryWhenBrokerRejectsPublication() {
        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(4);
            correlation.getFuture().complete(
                    new CorrelationData.Confirm(false, "broker nack"));
            return null;
        }).when(rabbitTemplate).convertAndSend(
                eq(DispatchRabbitConfig.EXCHANGE),
                eq(DispatchRabbitConfig.ROUTING_KEY),
                any(DispatchMessage.class),
                any(),
                any(CorrelationData.class));

        publisher.publishPending();

        assertEquals("FAILED", outbox.getStatus());
        assertEquals(1, outbox.getAttempts());
    }
}
