package com.tomato.live.eval.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

public record EvalActorsRequest(
        @Min(0) @Max(50) int riders,
        @Min(0) @Max(20) int restaurants,
        @Min(0) @Max(50) int customers,
        @Valid @NotNull Coordinates near,
        @Min(1) @Max(10) Integer rider_capacity
) {
    public record Coordinates(
            @NotNull @DecimalMin("-90.0") @DecimalMax("90.0") BigDecimal lat,
            @NotNull @DecimalMin("-180.0") @DecimalMax("180.0") BigDecimal lng
    ) {
    }
}
