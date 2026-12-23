package com.tomato.live.dispatch.dto;

import java.math.BigDecimal;
import java.util.UUID;

public record DispatchMessage(
        UUID orderId,
        UUID restaurantId,
        BigDecimal restaurantLatitude,
        BigDecimal restaurantLongitude
) {
    public static DispatchMessage fromOutboxPayload(String payload) {
        String[] fields = payload.split("\\|", -1);
        if (fields.length != 4) {
            throw new IllegalArgumentException("Invalid dispatch outbox payload");
        }
        return new DispatchMessage(
                UUID.fromString(fields[0]),
                UUID.fromString(fields[1]),
                new BigDecimal(fields[2]),
                new BigDecimal(fields[3]));
    }
}
