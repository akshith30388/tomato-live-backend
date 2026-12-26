package com.tomato.live.order.service;

import com.tomato.live.common.enums.OrderStatus;
import com.tomato.live.order.dto.OrderTrackingLocationUpdate;
import com.tomato.live.order.dto.OrderTrackingResponse;
import com.tomato.live.order.dto.OrderTrackingStatusUpdate;
import com.tomato.live.order.repository.OrderRepository;
import com.tomato.live.rider.service.RiderLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import org.springframework.scheduling.annotation.Scheduled;

@Service
public class OrderTrackingEventService {
    private static final Logger logger =
            LoggerFactory.getLogger(OrderTrackingEventService.class);
    private static final Set<OrderStatus> TRACKABLE_STATUSES =
            Set.of(OrderStatus.READY, OrderStatus.PICKED_UP);

    private final ConcurrentHashMap<UUID, Set<SseEmitter>> subscribers =
            new ConcurrentHashMap<>();
    private final ApplicationEventPublisher eventPublisher;
    private final OrderRepository orderRepository;
    private final Executor trackingEventExecutor;

    public OrderTrackingEventService(
            ApplicationEventPublisher eventPublisher,
            OrderRepository orderRepository,
            @Qualifier("trackingEventExecutor") Executor trackingEventExecutor) {
        this.eventPublisher = eventPublisher;
        this.orderRepository = orderRepository;
        this.trackingEventExecutor = trackingEventExecutor;
    }

    public SseEmitter subscribe(UUID orderId, OrderTrackingResponse snapshot) {
        SseEmitter emitter = new SseEmitter(0L);
        Set<SseEmitter> orderSubscribers = subscribers.computeIfAbsent(
                orderId, ignored -> ConcurrentHashMap.newKeySet());
        orderSubscribers.add(emitter);
        emitter.onCompletion(() -> remove(orderId, emitter));
        emitter.onTimeout(() -> remove(orderId, emitter));
        emitter.onError(ignored -> remove(orderId, emitter));
        try {
            emitter.send(SseEmitter.event().name("tracking").data(snapshot));
        } catch (IOException | IllegalStateException exception) {
            remove(orderId, emitter);
            emitter.completeWithError(exception);
            throw new IllegalStateException(
                    "Unable to initialize order tracking stream", exception);
        }
        return emitter;
    }

    public void orderChanged(UUID orderId,
                             OrderStatus status,
                             UUID assignedRiderId) {
        eventPublisher.publishEvent(
                new OrderTrackingEvents.OrderChanged(
                        orderId, status, assignedRiderId));
    }

    public void riderLocationChanged(UUID riderId, RiderLocation location) {
        eventPublisher.publishEvent(
                new OrderTrackingEvents.RiderLocationChanged(riderId, location));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT,
            fallbackExecution = true)
    public void onOrderChanged(OrderTrackingEvents.OrderChanged event) {
        executeAsync(() -> {
            OrderTrackingStatusUpdate update = new OrderTrackingStatusUpdate(
                    event.orderId(), event.status(), event.assignedRiderId());
            sendToSubscribers(event.orderId(), "status", update,
                    event.status() == OrderStatus.CANCELLED
                            || event.status() == OrderStatus.DELIVERED);
        });
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT,
            fallbackExecution = true)
    public void onRiderLocationChanged(
            OrderTrackingEvents.RiderLocationChanged event) {
        if (subscribers.isEmpty()) {
            return;
        }
        executeAsync(() -> orderRepository
                .findByAssignedRiderIdAndStatusIn(
                        event.riderId(), TRACKABLE_STATUSES)
                .forEach(order -> {
                    RiderLocation location = event.location();
                    sendToSubscribers(order.getId(), "location",
                            new OrderTrackingLocationUpdate(
                                    order.getId(),
                                    event.riderId(),
                                    location.latitude(),
                                    location.longitude(),
                                    location.lastUpdatedAt(),
                                    location.lastUpdatedAt()
                                            .isAfter(java.time.Instant.now()
                                                    .minusSeconds(60))),
                            false);
                }));
    }

    @Scheduled(fixedRate = 15000)
    public void sendHeartbeats() {
        subscribers.keySet().forEach(orderId -> executeAsync(() ->
                sendToSubscribers(orderId, "heartbeat",
                        Map.of("timestamp", Instant.now()), false)));
    }

    private void executeAsync(Runnable task) {
        try {
            trackingEventExecutor.execute(() -> {
                try {
                    task.run();
                } catch (RuntimeException exception) {
                    logger.error("Could not deliver order tracking event",
                            exception);
                }
            });
        } catch (RejectedExecutionException exception) {
            logger.warn("Tracking event queue is full; update was not delivered",
                    exception);
        }
    }

    private void sendToSubscribers(UUID orderId,
                                   String eventName,
                                   Object data,
                                   boolean complete) {
        Set<SseEmitter> orderSubscribers = subscribers.get(orderId);
        if (orderSubscribers == null) {
            return;
        }
        for (SseEmitter emitter : orderSubscribers) {
            try {
                emitter.send(SseEmitter.event().name(eventName).data(data));
                if (complete) {
                    emitter.complete();
                    remove(orderId, emitter);
                }
            } catch (IOException | IllegalStateException exception) {
                remove(orderId, emitter);
                emitter.completeWithError(exception);
            }
        }
    }

    private void remove(UUID orderId, SseEmitter emitter) {
        subscribers.computeIfPresent(orderId, (ignored, orderSubscribers) -> {
            orderSubscribers.remove(emitter);
            return orderSubscribers.isEmpty() ? null : orderSubscribers;
        });
    }
}
