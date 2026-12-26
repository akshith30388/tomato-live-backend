package com.tomato.live.rider.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;

public record RiderLocationRequest(
        @Schema(description = "Latitude from -90 through 90")
        @NotNull @DecimalMin("-90") @DecimalMax("90") BigDecimal latitude,
        @Schema(description = "Longitude from -180 through 180")
        @NotNull @DecimalMin("-180") @DecimalMax("180") BigDecimal longitude
) {
}
