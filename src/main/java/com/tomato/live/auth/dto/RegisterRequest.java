package com.tomato.live.auth.dto;

import com.tomato.live.common.enums.Role;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
        @NotBlank @Size(max = 100) String name,
        @NotBlank @Email @Size(max = 255) String email,
        @NotBlank @Size(min = 8, max = 72) String password,
        @NotNull
        @Schema(
                description = "Public registration role; ADMIN is provisioned separately",
                allowableValues = {"CUSTOMER", "RESTAURANT", "RIDER"})
        Role role
) {
}
