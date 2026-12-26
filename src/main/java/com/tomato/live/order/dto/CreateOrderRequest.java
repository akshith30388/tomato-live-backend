package com.tomato.live.order.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public record CreateOrderRequest(
        @NotNull UUID restaurantId,
        @NotNull
        @DecimalMin(value = "0.01")
        @Digits(integer = 10, fraction = 2)
        BigDecimal total,
        @Schema(description = "Optional customer delivery latitude; provide with longitude")
        @DecimalMin("-90") @DecimalMax("90")
        @Digits(integer = 3, fraction = 7)
        BigDecimal deliveryLatitude,
        @Schema(description = "Optional customer delivery longitude; provide with latitude")
        @DecimalMin("-180") @DecimalMax("180")
        @Digits(integer = 3, fraction = 7)
        BigDecimal deliveryLongitude,
        @NotEmpty @Valid List<OrderItemRequest> items
) {
}
