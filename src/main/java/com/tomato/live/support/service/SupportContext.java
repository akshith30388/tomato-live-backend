package com.tomato.live.support.service;

import com.tomato.live.common.enums.OrderStatus;
import com.tomato.live.common.enums.PaymentStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record SupportContext(
        List<OrderSummary> orders,
        List<RestaurantMenu> menus
) {
    public record OrderSummary(
            String orderReference,
            Instant createdAt,
            String restaurantName,
            OrderStatus status,
            PaymentStatus paymentStatus,
            boolean riderAssigned,
            BigDecimal total,
            List<ItemSummary> items,
            String trackingState,
            Instant estimatedArrivalTime
    ) {
    }

    public record ItemSummary(
            String name,
            int quantity,
            BigDecimal unitPrice,
            BigDecimal lineTotal
    ) {
    }

    public record RestaurantMenu(
            String restaurantName,
            List<MenuItemSummary> availableItems
    ) {
    }

    public record MenuItemSummary(String name, BigDecimal price) {
    }
}
