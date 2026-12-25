package com.tomato.live.payment.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.UUID;

public record PaymentWebhookPayload(
        @NotBlank
        @Size(max = 255)
        String eventId,
        @NotBlank
        @Size(max = 100)
        String type,
        UUID orderId,
        BigDecimal amount
) {
}
