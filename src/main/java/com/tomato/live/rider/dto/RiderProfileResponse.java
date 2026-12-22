package com.tomato.live.rider.dto;

import com.tomato.live.common.enums.RiderAvailability;

import java.time.Instant;
import java.util.UUID;

public record RiderProfileResponse(
        UUID id,
        RiderAvailability availability,
        int capacity,
        int activeDeliveryCount,
        Instant lastSeenAt
) {
}
