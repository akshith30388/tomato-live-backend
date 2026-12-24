package com.tomato.live.dispatch.service;

import com.tomato.live.dispatch.config.DispatchRabbitConfig;
import com.tomato.live.dispatch.dto.DispatchMessage;
import org.springframework.data.redis.RedisConnectionFailureException;
import com.tomato.live.rider.service.DispatchAssignmentResult;
import com.tomato.live.rider.service.RiderOfferService;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Component
@ConditionalOnProperty(
        name = "app.rabbitmq.dispatch.enabled",
        havingValue = "true",
        matchIfMissing = false)
public class DispatchConsumer {
    private static final Logger logger =
            LoggerFactory.getLogger(DispatchConsumer.class);

    private final RiderOfferService riderOfferService;
    private final DispatchOutboxRetryService dispatchOutboxRetryService;

    public DispatchConsumer(RiderOfferService riderOfferService,
                            DispatchOutboxRetryService dispatchOutboxRetryService) {
        this.riderOfferService = riderOfferService;
        this.dispatchOutboxRetryService = dispatchOutboxRetryService;
    }

    @RabbitListener(
            queues = DispatchRabbitConfig.QUEUE,
            containerFactory = "dispatchListenerContainerFactory")
    public void consume(DispatchMessage message) {
        try {
            DispatchAssignmentResult result =
                    riderOfferService.assignNext(message.orderId());
            logger.info("Processed dispatch event for order {} with result {}",
                    message.orderId(), result);
        } catch (RedisConnectionFailureException exception) {
            logger.warn("Redis unavailable while processing dispatch for order {}; "
                    + "scheduling durable outbox retry", message.orderId(), exception);
            dispatchOutboxRetryService.retryAfterTransientFailure(
                    message.orderId(), exception);
        }
    }
}
