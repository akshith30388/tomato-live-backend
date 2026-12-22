package com.tomato.live.order.dto;

import java.util.UUID;

public record OrderRestaurantResponse(
        UUID id,
        String name,
        String address
) {
}
