package com.tomato.live.dispatch;

import com.tomato.live.dispatch.dto.DispatchMessage;
import com.tomato.live.dispatch.service.DispatchOutboxRetryService;
import com.tomato.live.dispatch.service.DispatchConsumer;
import com.tomato.live.rider.service.DispatchAssignmentResult;
import com.tomato.live.rider.service.RiderOfferService;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;

import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DispatchConsumerTest {
    @Test
    void consumesTypedMessageAndDelegatesIdempotentAssignment() {
        RiderOfferService riderOfferService = mock(RiderOfferService.class);
        DispatchOutboxRetryService retryService =
                mock(DispatchOutboxRetryService.class);
        DispatchConsumer consumer =
                new DispatchConsumer(riderOfferService, retryService);
        UUID orderId = UUID.randomUUID();
        DispatchMessage message = new DispatchMessage(
                orderId, UUID.randomUUID(),
                new BigDecimal("17.38"), new BigDecimal("78.48"));
        when(riderOfferService.assignNext(orderId))
                .thenReturn(DispatchAssignmentResult.ACTIVE_OFFER_EXISTS);

        consumer.consume(message);

        verify(riderOfferService).assignNext(orderId);
    }

    @Test
    void schedulesDurableRetryWhenRedisIsUnavailable() {
        RiderOfferService riderOfferService = mock(RiderOfferService.class);
        DispatchOutboxRetryService retryService =
                mock(DispatchOutboxRetryService.class);
        DispatchConsumer consumer =
                new DispatchConsumer(riderOfferService, retryService);
        UUID orderId = UUID.randomUUID();
        DispatchMessage message = new DispatchMessage(
                orderId, UUID.randomUUID(),
                new BigDecimal("17.38"), new BigDecimal("78.48"));
        RedisConnectionFailureException failure =
                new RedisConnectionFailureException("Redis unavailable");
        when(riderOfferService.assignNext(orderId)).thenThrow(failure);

        consumer.consume(message);

        verify(retryService).retryAfterTransientFailure(orderId, failure);
    }

    @Test
    void propagatesFailureWhenDurableRetryCannotBeScheduled() {
        RiderOfferService riderOfferService = mock(RiderOfferService.class);
        DispatchOutboxRetryService retryService =
                mock(DispatchOutboxRetryService.class);
        DispatchConsumer consumer =
                new DispatchConsumer(riderOfferService, retryService);
        UUID orderId = UUID.randomUUID();
        DispatchMessage message = new DispatchMessage(
                orderId, UUID.randomUUID(),
                new BigDecimal("17.38"), new BigDecimal("78.48"));
        RedisConnectionFailureException redisFailure =
                new RedisConnectionFailureException("Redis unavailable");
        when(riderOfferService.assignNext(orderId)).thenThrow(redisFailure);
        doThrow(new IllegalStateException("Outbox row missing"))
                .when(retryService)
                .retryAfterTransientFailure(eq(orderId), any());

        assertThrows(IllegalStateException.class, () -> consumer.consume(message));
    }

    @Test
    void dispatchMessageUsesJsonWireFormat() {
        UUID orderId = UUID.randomUUID();
        DispatchMessage dispatchMessage = new DispatchMessage(
                orderId, UUID.randomUUID(),
                new BigDecimal("17.38"), new BigDecimal("78.48"));
        JacksonJsonMessageConverter converter = new JacksonJsonMessageConverter();

        Message wireMessage = converter.toMessage(
                dispatchMessage, new MessageProperties());
        String body = new String(
                wireMessage.getBody(), StandardCharsets.UTF_8);

        assertTrue(body.startsWith("{"));
        assertTrue(body.contains("\"orderId\":\"" + orderId + "\""));
    }
}
