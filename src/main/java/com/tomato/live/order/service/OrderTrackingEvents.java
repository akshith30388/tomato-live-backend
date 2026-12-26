package com.tomato.live.order.service;

import com.tomato.live.common.enums.OrderStatus;
import com.tomato.live.rider.service.RiderLocation;

import java.util.UUID;

public final class OrderTrackingEvents {
    private OrderTrackingEvents() {
    }

    public record OrderChanged(
            UUID orderId,
            OrderStatus status,
            UUID assignedRiderId
    ) {
    }

    public record RiderLocationChanged(
            UUID riderId,
            RiderLocation location
    ) {
    }
}
