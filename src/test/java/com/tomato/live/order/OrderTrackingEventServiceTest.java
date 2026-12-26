package com.tomato.live.order;

import com.tomato.live.common.enums.OrderStatus;
import com.tomato.live.order.entity.Order;
import com.tomato.live.order.repository.OrderRepository;
import com.tomato.live.order.service.OrderTrackingEventService;
import com.tomato.live.order.service.OrderTrackingEvents;
import com.tomato.live.rider.service.RiderLocation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.springframework.test.util.ReflectionTestUtils;

class OrderTrackingEventServiceTest {
    private final UUID orderId = UUID.randomUUID();
    private final UUID riderId = UUID.randomUUID();
    private OrderRepository orderRepository;
    private OrderTrackingEventService eventService;
    private ConcurrentHashMap<UUID, Set<SseEmitter>> subscribers;
    private SseEmitter emitter;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        orderRepository = mock(OrderRepository.class);
        eventService = new OrderTrackingEventService(
                mock(org.springframework.context.ApplicationEventPublisher.class),
                orderRepository,
                Runnable::run);
        subscribers = (ConcurrentHashMap<UUID, Set<SseEmitter>>)
                ReflectionTestUtils.getField(eventService, "subscribers");
        emitter = mock(SseEmitter.class);
        subscribers.put(orderId, ConcurrentHashMap.newKeySet());
        subscribers.get(orderId).add(emitter);
    }

    @Test
    void publishesOrderStatusEventsToTheOrderSubscribers() throws IOException {
        eventService.onOrderChanged(new OrderTrackingEvents.OrderChanged(
                orderId, OrderStatus.PICKED_UP, riderId));

        verify(emitter).send(any(SseEmitter.SseEventBuilder.class));
    }

    @Test
    void publishesRiderLocationsOnlyToAssignedActiveOrders() throws IOException {
        Order order = mock(Order.class);
        when(order.getId()).thenReturn(orderId);
        when(orderRepository.findByAssignedRiderIdAndStatusIn(
                riderId, Set.of(OrderStatus.READY, OrderStatus.PICKED_UP)))
                .thenReturn(java.util.List.of(order));

        eventService.onRiderLocationChanged(
                new OrderTrackingEvents.RiderLocationChanged(
                        riderId,
                        new RiderLocation(
                                BigDecimal.ONE,
                                BigDecimal.TEN,
                                Instant.now())));

        verify(emitter).send(any(SseEmitter.SseEventBuilder.class));
    }

    @Test
    void removesDisconnectedSubscribersAfterSendFailure() throws IOException {
        org.mockito.Mockito.doThrow(new IOException("disconnected"))
                .when(emitter).send(any(SseEmitter.SseEventBuilder.class));

        eventService.onOrderChanged(new OrderTrackingEvents.OrderChanged(
                orderId, OrderStatus.READY, riderId));

        verify(emitter).completeWithError(any(IOException.class));
        org.junit.jupiter.api.Assertions.assertFalse(
                subscribers.containsKey(orderId));
    }
}
