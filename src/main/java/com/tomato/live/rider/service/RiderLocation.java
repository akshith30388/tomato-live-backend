package com.tomato.live.rider.service;

import java.math.BigDecimal;
import java.time.Instant;

public record RiderLocation(
        BigDecimal latitude,
        BigDecimal longitude,
        Instant lastUpdatedAt
) {
}
