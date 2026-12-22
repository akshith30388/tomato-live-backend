package com.tomato.live.restaurant.dto;

import java.math.BigDecimal;
import java.util.UUID;

public record RestaurantResponse(
        UUID id,
        String name,
        String email,
        String address,
        BigDecimal latitude,
        BigDecimal longitude,
        boolean active
) {
}
