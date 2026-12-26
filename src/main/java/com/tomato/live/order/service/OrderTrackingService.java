package com.tomato.live.order.service;

import com.tomato.live.auth.security.AuthenticatedUser;
import com.tomato.live.common.enums.OrderStatus;
import com.tomato.live.common.enums.Role;
import com.tomato.live.common.exception.BusinessException;
import com.tomato.live.order.dto.OrderTrackingResponse;
import com.tomato.live.order.entity.Order;
import com.tomato.live.order.repository.OrderRepository;
import com.tomato.live.rider.service.RiderLocation;
import com.tomato.live.rider.service.RiderLocationStore;
import com.tomato.live.rider.repository.RiderRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Service
public class OrderTrackingService {
    private static final long STALE_AFTER_SECONDS = 60;
    private final OrderRepository orderRepository;
    private final RiderRepository riderRepository;
    private final RiderLocationStore locationStore;
    private final EtaCalculator etaCalculator;
    private final OrderTrackingEventService trackingEventService;

    public OrderTrackingService(OrderRepository orderRepository,
                                RiderRepository riderRepository,
                                RiderLocationStore locationStore,
                                EtaCalculator etaCalculator,
                                OrderTrackingEventService trackingEventService) {
        this.orderRepository = orderRepository;
        this.riderRepository = riderRepository;
        this.locationStore = locationStore;
        this.etaCalculator = etaCalculator;
        this.trackingEventService = trackingEventService;
    }

    @Transactional(readOnly = true)
    public OrderTrackingResponse getTracking(UUID orderId,
                                             Authentication authentication) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new BusinessException(
                        HttpStatus.NOT_FOUND, "NOT_FOUND", "Order not found"));
        authorize(order, authentication);
        return createResponse(order);
    }

    @Transactional(readOnly = true)
    public SseEmitter stream(UUID orderId, Authentication authentication) {
        OrderTrackingResponse snapshot = getTracking(orderId, authentication);
        return trackingEventService.subscribe(orderId, snapshot);
    }

    private OrderTrackingResponse createResponse(Order order) {
        UUID riderId = order.getAssignedRiderId();
        Optional<RiderLocation> location;
        try {
            location = riderId == null || !isInProgress(order.getStatus())
                    ? Optional.empty()
                    : locationStore.findLocation(riderId);
        } catch (RuntimeException exception) {
            throw new BusinessException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "REDIS_UNAVAILABLE",
                    "Rider location could not be retrieved");
        }
        Instant now = Instant.now();
        boolean fresh = location
                .map(value -> value.lastUpdatedAt()
                        .isAfter(now.minusSeconds(STALE_AFTER_SECONDS)))
                .orElse(false);
        Instant estimatedArrival = null;
        if (fresh && isInProgress(order.getStatus())) {
            RiderLocation current = location.orElseThrow();
            var destinationLatitude = order.getStatus() == OrderStatus.PICKED_UP
                    ? order.getDeliveryLatitude()
                    : order.getRestaurant().getLatitude();
            var destinationLongitude = order.getStatus() == OrderStatus.PICKED_UP
                    ? order.getDeliveryLongitude()
                    : order.getRestaurant().getLongitude();
            if (destinationLatitude != null && destinationLongitude != null) {
                estimatedArrival = etaCalculator.estimateArrival(
                        current.latitude(),
                        current.longitude(),
                        destinationLatitude,
                        destinationLongitude,
                        now);
            }
        }
        RiderLocation current = location.orElse(null);
        return new OrderTrackingResponse(
                order.getId(),
                order.getStatus(),
                riderId,
                current == null ? null : current.latitude(),
                current == null ? null : current.longitude(),
                current == null ? null : current.lastUpdatedAt(),
                estimatedArrival,
                fresh);
    }

    private boolean isInProgress(OrderStatus status) {
        return status == OrderStatus.PLACED
                || status == OrderStatus.ACCEPTED
                || status == OrderStatus.READY
                || status == OrderStatus.PICKED_UP;
    }

    private void authorize(Order order, Authentication authentication) {
        if (authentication == null
                || !(authentication.getPrincipal()
                instanceof AuthenticatedUser principal)) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "Authenticated user required");
        }
        boolean allowed = switch (principal.getRole()) {
            case ADMIN -> true;
            case CUSTOMER -> order.getCustomer().getId().equals(principal.getId());
            case RIDER -> order.getAssignedRiderId() != null
                    && riderRepository.findByUserId(principal.getId())
                    .map(rider -> rider.getId()
                            .equals(order.getAssignedRiderId()))
                    .orElse(false);
            case RESTAURANT -> order.getRestaurant().getOwner() != null
                    && order.getRestaurant().getOwner().getId()
                    .equals(principal.getId());
        };
        if (!allowed) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "You are not authorized to track this order");
        }
    }
}
