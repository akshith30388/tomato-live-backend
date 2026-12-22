package com.tomato.live.dispatch.service;

import com.tomato.live.dispatch.config.DispatchRabbitConfig;
import com.tomato.live.rider.service.RiderOfferService;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
@ConditionalOnProperty(
        name = "app.rabbitmq.dispatch.enabled",
        havingValue = "true",
        matchIfMissing = false)
public class DispatchConsumer {
    private final RiderOfferService riderOfferService;

    public DispatchConsumer(RiderOfferService riderOfferService) {
        this.riderOfferService = riderOfferService;
    }

    @RabbitListener(queues = DispatchRabbitConfig.QUEUE)
    public void consume(String payload) {
        String orderId = payload.split("\\|", 2)[0];
        riderOfferService.assignNext(UUID.fromString(orderId));
    }
}
