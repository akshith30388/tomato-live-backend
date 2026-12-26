package com.tomato.live.support.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record SupportChatRequest(
        @NotBlank @Size(max = 1000) String message,
        UUID orderId
) {
}
