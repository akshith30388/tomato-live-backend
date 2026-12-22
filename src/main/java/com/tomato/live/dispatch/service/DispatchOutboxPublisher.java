package com.tomato.live.dispatch.service;

import com.tomato.live.dispatch.config.DispatchRabbitConfig;
import com.tomato.live.dispatch.entity.DispatchOutbox;
import com.tomato.live.dispatch.repository.DispatchOutboxRepository;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
public class DispatchOutboxPublisher {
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
        outboxRepository.findByStatusAndNextAttemptAtBefore(
                        "PENDING", Instant.now())
                .forEach(this::publish);
        outboxRepository.findByStatusAndNextAttemptAtBefore(
                        "FAILED", Instant.now())
                .forEach(this::publish);
    }

    private void publish(DispatchOutbox outbox) {
        try {
            rabbitTemplate.convertAndSend(
                    DispatchRabbitConfig.EXCHANGE,
                    DispatchRabbitConfig.ROUTING_KEY,
                    outbox.getPayload());
            outbox.published();
        } catch (RuntimeException exception) {
            outbox.failed();
        }
    }
}
