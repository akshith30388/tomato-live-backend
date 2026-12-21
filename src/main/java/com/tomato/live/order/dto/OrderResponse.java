package com.tomato.live.order.dto;

import com.tomato.live.common.enums.OrderStatus;

import java.math.BigDecimal;
import java.util.UUID;

public record OrderResponse(
        UUID id,
        OrderStatus status,
        BigDecimal total
) {
}
