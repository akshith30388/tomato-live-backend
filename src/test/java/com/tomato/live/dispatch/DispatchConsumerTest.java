package com.tomato.live.dispatch;

import com.tomato.live.dispatch.dto.DispatchMessage;
import com.tomato.live.dispatch.service.DispatchConsumer;
import com.tomato.live.rider.service.DispatchAssignmentResult;
import com.tomato.live.rider.service.RiderOfferService;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;

import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DispatchConsumerTest {
    @Test
    void consumesTypedMessageAndDelegatesIdempotentAssignment() {
        RiderOfferService riderOfferService = mock(RiderOfferService.class);
        DispatchConsumer consumer = new DispatchConsumer(riderOfferService);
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
