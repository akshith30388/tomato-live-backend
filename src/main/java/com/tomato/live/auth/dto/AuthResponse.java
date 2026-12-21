package com.tomato.live.auth.dto;

import com.tomato.live.common.enums.Role;

import java.util.UUID;

public record AuthResponse(
        UUID id,
        String name,
        String email,
        Role role,
        String accessToken,
        String tokenType
) {
}
