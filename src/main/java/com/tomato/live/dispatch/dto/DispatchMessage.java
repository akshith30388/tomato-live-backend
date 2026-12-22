package com.tomato.live.dispatch.dto;

import java.util.UUID;

public record DispatchMessage(
        UUID orderId,
        UUID restaurantId,
        java.math.BigDecimal restaurantLatitude,
        java.math.BigDecimal restaurantLongitude
) {
}
