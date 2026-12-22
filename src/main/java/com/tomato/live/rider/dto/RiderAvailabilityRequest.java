package com.tomato.live.rider.dto;

import com.tomato.live.common.enums.RiderAvailability;
import jakarta.validation.constraints.NotNull;

public record RiderAvailabilityRequest(
        @NotNull RiderAvailability availability
) {
}
