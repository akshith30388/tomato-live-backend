package com.tomato.live.support.dto;

import java.time.Instant;
import java.util.UUID;

public record SupportChatResponse(
        String answer,
        UUID orderId,
        String orderReference,
        AnswerMode mode,
        FallbackReason fallbackReason,
        Instant generatedAt
) {
    public enum AnswerMode {
        AI_ASSISTED,
        LOCAL_FALLBACK
    }

    public enum FallbackReason {
        NONE,
        AI_DISABLED,
        PROVIDER_UNAVAILABLE
    }
}
