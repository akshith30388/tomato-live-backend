package com.tomato.live.eval.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public record EvalActorsResponse(
        List<EvalRider> riders,
        List<EvalRestaurant> restaurants,
        List<EvalCustomer> customers
) {
    public record EvalRider(
            UUID id,
            UUID userId,
            String email,
            String token,
            int capacity,
            BigDecimal lat,
            BigDecimal lng
    ) {
    }

    public record EvalRestaurant(
            UUID id,
            UUID ownerId,
            String email,
            String token,
            UUID defaultMenuItemId,
            BigDecimal defaultItemPrice
    ) {
    }

    public record EvalCustomer(
            UUID id,
            String email,
            String token
    ) {
    }
}
