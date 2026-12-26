package com.tomato.live.order.dto;

import com.tomato.live.common.enums.OrderStatus;

import java.util.UUID;

public record OrderTrackingStatusUpdate(
        UUID orderId,
        OrderStatus status,
        UUID assignedRiderId
) {
}
