package com.tomato.live.order.dto;

import com.tomato.live.common.enums.OrderStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record OrderTrackingResponse(
        UUID orderId,
        OrderStatus status,
        UUID assignedRiderId,
        BigDecimal riderLatitude,
        BigDecimal riderLongitude,
        Instant lastLocationUpdate,
        @Schema(description = "Estimated arrival; straight-line estimate, not a guarantee")
        Instant estimatedArrivalTime,
        @Schema(description = "True when the latest rider location is less than 60 seconds old")
        boolean locationFresh
) {
}
