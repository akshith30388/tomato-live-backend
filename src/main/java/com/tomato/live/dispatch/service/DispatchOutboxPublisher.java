package com.tomato.live.dispatch.service;

import com.tomato.live.dispatch.config.DispatchRabbitConfig;
import com.tomato.live.dispatch.dto.DispatchMessage;
import com.tomato.live.dispatch.entity.DispatchOutbox;
import com.tomato.live.dispatch.repository.DispatchOutboxRepository;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Service
public class DispatchOutboxPublisher {
    private static final Logger logger =
            LoggerFactory.getLogger(DispatchOutboxPublisher.class);
    private static final int BATCH_SIZE = 10;
    private static final long CONFIRM_TIMEOUT_SECONDS = 5;

    private final DispatchOutboxRepository outboxRepository;
    private final RabbitTemplate rabbitTemplate;

    public DispatchOutboxPublisher(DispatchOutboxRepository outboxRepository,
                                   RabbitTemplate rabbitTemplate) {
        this.outboxRepository = outboxRepository;
        this.rabbitTemplate = rabbitTemplate;
    }

    @Scheduled(fixedDelay = 5000)
    @Transactional
    public void publishPending() {
        for (DispatchOutbox outbox :
                outboxRepository.claimDue(java.time.Instant.now(), BATCH_SIZE)) {
            publish(outbox);
            if (Thread.currentThread().isInterrupted()) {
                break;
            }
        }
    }

    private void publish(DispatchOutbox outbox) {
        try {
            String messageId = outbox.getId() == null
                    ? UUID.randomUUID().toString()
                    : outbox.getId().toString();
            CorrelationData correlationData = new CorrelationData(messageId);
            rabbitTemplate.convertAndSend(
                    DispatchRabbitConfig.EXCHANGE,
                    DispatchRabbitConfig.ROUTING_KEY,
                    DispatchMessage.fromOutboxPayload(outbox.getPayload()),
                    message -> {
                        message.getMessageProperties()
                                .setDeliveryMode(MessageDeliveryMode.PERSISTENT);
                        message.getMessageProperties().setMessageId(messageId);
                        return message;
                    },
                    correlationData);

            CorrelationData.Confirm confirm = correlationData.getFuture().get(
                    CONFIRM_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!confirm.isAck()) {
                throw new IllegalStateException(
                        "RabbitMQ negatively acknowledged dispatch event: "
                                + confirm.getReason());
            }
            if (correlationData.getReturned() != null) {
                throw new IllegalStateException(
                        "RabbitMQ returned unroutable dispatch event: "
                                + correlationData.getReturned().getReplyText());
            }
            outbox.published();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            outbox.failed();
            logger.warn("Interrupted while awaiting RabbitMQ confirm for outbox {}",
                    outbox.getId(), exception);
        } catch (ExecutionException | TimeoutException | RuntimeException exception) {
            outbox.failed();
            logger.warn("Dispatch outbox publication failed; retry scheduled for {}",
                    outbox.getId(), exception);
        }
    }
}
