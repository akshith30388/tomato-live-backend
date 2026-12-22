package com.tomato.live.order.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.List;
import jakarta.validation.Valid;

public record CreateOrderRequest(
        @NotNull UUID restaurantId,
        @NotNull
        @DecimalMin(value = "0.01")
        @Digits(integer = 10, fraction = 2)
        BigDecimal total,
        @Valid List<OrderItemRequest> items
) {
}
