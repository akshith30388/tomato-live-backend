package com.tomato.live.order.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record OrderTrackingLocationUpdate(
        UUID orderId,
        UUID assignedRiderId,
        BigDecimal latitude,
        BigDecimal longitude,
        Instant lastLocationUpdate,
        boolean locationFresh
) {
}
