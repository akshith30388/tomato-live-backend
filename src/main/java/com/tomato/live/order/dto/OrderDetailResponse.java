package com.tomato.live.order.dto;

import com.tomato.live.common.enums.OrderStatus;
import com.tomato.live.common.enums.PaymentStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record OrderDetailResponse(
        UUID id,
        OrderRestaurantResponse restaurant,
        List<OrderItemResponse> items,
        BigDecimal total,
        PaymentStatus paymentStatus,
        OrderStatus status,
        Instant createdAt,
        Instant acceptedAt,
        Instant readyAt,
        Instant pickedUpAt,
        Instant deliveredAt,
        Instant cancelledAt
) {
}
