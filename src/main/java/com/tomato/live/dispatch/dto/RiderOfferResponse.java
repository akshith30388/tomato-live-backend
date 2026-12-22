package com.tomato.live.rider.dto;

import java.util.UUID;

public record RiderOfferResponse(
        UUID offer_id,
        UUID order_id
) {
}
