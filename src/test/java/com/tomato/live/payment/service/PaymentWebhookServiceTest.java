package com.tomato.live.payment.service;

import com.tomato.live.common.enums.OrderStatus;
import com.tomato.live.common.enums.PaymentStatus;
import com.tomato.live.common.exception.BusinessException;
import com.tomato.live.dispatch.entity.DispatchOutbox;
import com.tomato.live.dispatch.repository.DispatchOutboxRepository;
import com.tomato.live.order.entity.Order;
import com.tomato.live.order.repository.OrderRepository;
import com.tomato.live.payment.dto.PaymentWebhookPayload;
import com.tomato.live.payment.entity.PaymentWebhookEvent;
import com.tomato.live.payment.repository.PaymentWebhookEventRepository;
import com.tomato.live.restaurant.entity.Restaurant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PaymentWebhookServiceTest {
    private final UUID orderId = UUID.randomUUID();
    private final UUID restaurantId = UUID.randomUUID();
    private OrderRepository orderRepository;
    private PaymentWebhookEventRepository eventRepository;
    private DispatchOutboxRepository outboxRepository;
    private PaymentWebhookService service;
    private Order order;

    @BeforeEach
    void setUp() {
        orderRepository = mock(OrderRepository.class);
        eventRepository = mock(PaymentWebhookEventRepository.class);
        outboxRepository = mock(DispatchOutboxRepository.class);
        service = new PaymentWebhookService(
                orderRepository, eventRepository, outboxRepository);
        order = mock(Order.class);
        when(orderRepository.findWithLockById(orderId))
                .thenReturn(Optional.of(order));
        when(order.getId()).thenReturn(orderId);
        when(order.getTotal()).thenReturn(new BigDecimal("24.50"));
        when(order.getStatus()).thenReturn(OrderStatus.READY);
        when(order.getPaymentStatus()).thenReturn(PaymentStatus.PENDING);
        Restaurant restaurant = mock(Restaurant.class);
        when(order.getRestaurant()).thenReturn(restaurant);
        when(restaurant.getId()).thenReturn(restaurantId);
        when(restaurant.getLatitude()).thenReturn(new BigDecimal("17.38"));
        when(restaurant.getLongitude()).thenReturn(new BigDecimal("78.48"));
        when(eventRepository.insertIfAbsent(
                any(), any(), any(), any(), any())).thenReturn(1);
        when(outboxRepository.findWithLockByOrder_Id(orderId))
                .thenReturn(Optional.empty());
    }

    @Test
    void successfulPaymentPersistsEventAndCreatesDispatchOutbox() {
        var response = service.process(successEvent(
                "evt-success", orderId, new BigDecimal("24.50")));

        assertEquals("processed", response.status());
        verify(order).markPaid(any());
        verify(eventRepository).insertIfAbsent(
                eq("evt-success"), eq(orderId), eq("payment.succeeded"),
                eq(new BigDecimal("24.50")), any());
        verify(outboxRepository).save(any(DispatchOutbox.class));
    }

    @Test
    void paymentBeforeOrderReadyDoesNotCreateDispatchOutbox() {
        when(order.getStatus()).thenReturn(OrderStatus.ACCEPTED);

        var response = service.process(successEvent(
                "evt-before-ready", orderId, new BigDecimal("24.50")));

        assertEquals("processed", response.status());
        verify(order).markPaid(any());
        verify(outboxRepository, never()).save(any(DispatchOutbox.class));
    }

    @Test
    void duplicateEventIsIdempotent() {
        PaymentWebhookEvent existing = mock(PaymentWebhookEvent.class);
        when(existing.getOrderId()).thenReturn(orderId);
        when(existing.getEventType()).thenReturn("payment.succeeded");
        when(existing.getAmount()).thenReturn(new BigDecimal("24.50"));
        when(eventRepository.findById("evt-duplicate"))
                .thenReturn(Optional.of(existing));

        var response = service.process(successEvent(
                "evt-duplicate", orderId, new BigDecimal("24.50")));

        assertEquals("duplicate", response.status());
        verify(orderRepository, never()).findWithLockById(any());
        verify(order, never()).markPaid(any());
        verify(outboxRepository, never()).save(any(DispatchOutbox.class));
    }

    @Test
    void rejectsDuplicateEventIdWithDifferentPaymentData() {
        PaymentWebhookEvent existing = mock(PaymentWebhookEvent.class);
        when(existing.getOrderId()).thenReturn(orderId);
        when(existing.getEventType()).thenReturn("payment.succeeded");
        when(existing.getAmount()).thenReturn(new BigDecimal("24.50"));
        when(eventRepository.findById("evt-reused"))
                .thenReturn(Optional.of(existing));

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> service.process(successEvent(
                        "evt-reused", orderId, new BigDecimal("20.00"))));

        assertEquals("PAYMENT_EVENT_ID_CONFLICT", exception.getErrorCode());
    }

    @Test
    void rejectsAmountThatDoesNotMatchOrder() {
        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> service.process(successEvent(
                        "evt-wrong-amount", orderId, new BigDecimal("24.49"))));

        assertEquals("PAYMENT_AMOUNT_MISMATCH", exception.getErrorCode());
        verify(eventRepository, never()).insertIfAbsent(
                any(), any(), any(), any(), any());
        verify(order, never()).markPaid(any());
        verify(outboxRepository, never()).save(any(DispatchOutbox.class));
    }

    @Test
    void rejectsUnknownOrder() {
        when(orderRepository.findWithLockById(orderId))
                .thenReturn(Optional.empty());

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> service.process(successEvent(
                        "evt-unknown", orderId, new BigDecimal("24.50"))));

        assertEquals("ORDER_NOT_FOUND", exception.getErrorCode());
        verify(eventRepository, never()).insertIfAbsent(
                any(), any(), any(), any(), any());
    }

    @Test
    void failedPaymentUpdatesPendingOrderWithoutCreatingDispatch() {
        PaymentWebhookPayload failure = new PaymentWebhookPayload(
                "evt-failure", "payment.failed", orderId,
                new BigDecimal("24.50"));

        var response = service.process(failure);

        assertEquals("processed", response.status());
        verify(order).markPaymentFailed(any());
        verify(eventRepository).insertIfAbsent(
                eq("evt-failure"), eq(orderId), eq("payment.failed"),
                eq(new BigDecimal("24.50")), any());
        verify(outboxRepository, never()).save(any(DispatchOutbox.class));
        verify(order, never()).markPaid(any());
    }

    @Test
    void lateFailedPaymentCannotDowngradePaidOrder() {
        when(order.getPaymentStatus()).thenReturn(PaymentStatus.PAID);

        var response = service.process(new PaymentWebhookPayload(
                "evt-late-failure", "payment.failed", orderId,
                new BigDecimal("24.50")));

        assertEquals("ignored", response.status());
        verify(order, never()).markPaymentFailed(any());
        verify(order, never()).markPaid(any());
    }

    @Test
    void duplicateEventIdCannotBeReusedForAnotherEventType() {
        PaymentWebhookEvent existing = mock(PaymentWebhookEvent.class);
        when(existing.getOrderId()).thenReturn(orderId);
        when(existing.getEventType()).thenReturn("payment.succeeded");
        when(existing.getAmount()).thenReturn(new BigDecimal("24.50"));
        when(eventRepository.findById("evt-same-id"))
                .thenReturn(Optional.of(existing));

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> service.process(new PaymentWebhookPayload(
                        "evt-same-id", "payment.failed", orderId,
                        new BigDecimal("24.50"))));

        assertEquals("PAYMENT_EVENT_ID_CONFLICT", exception.getErrorCode());
    }

    @Test
    void ignoresUnsupportedPaymentEventType() {
        var response = service.process(new PaymentWebhookPayload(
                "evt-refunded", "payment.refunded", null, null));

        assertEquals("ignored", response.status());
        verify(orderRepository, never()).findWithLockById(any());
        verify(eventRepository, never()).insertIfAbsent(
                any(), any(), any(), any(), any());
    }

    private PaymentWebhookPayload successEvent(String eventId,
                                               UUID targetOrderId,
                                               BigDecimal amount) {
        return new PaymentWebhookPayload(
                eventId, "payment.succeeded", targetOrderId, amount);
    }
}
