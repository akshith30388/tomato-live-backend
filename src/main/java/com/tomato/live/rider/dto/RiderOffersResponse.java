package com.tomato.live.rider.dto;

import java.util.List;

public record RiderOffersResponse(
        List<RiderOfferResponse> offers
) {
}
