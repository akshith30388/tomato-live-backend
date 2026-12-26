package com.tomato.live.support.controller;

import com.tomato.live.support.dto.SupportChatRequest;
import com.tomato.live.support.dto.SupportChatResponse;
import com.tomato.live.support.service.SupportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/support")
@Tag(name = "Customer Support")
@SecurityRequirement(name = "bearerAuth")
public class SupportController {
    private final SupportService supportService;

    public SupportController(SupportService supportService) {
        this.supportService = supportService;
    }

    @PostMapping({"/chat", "/ask"})
    @Operation(
            summary = "Ask a read-only question about your orders",
            description = "Only customer-owned orders are included. AI requests "
                    + "are sent only when an AI-compatible provider is explicitly "
                    + "enabled; otherwise a clearly identified local fallback is used.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Support answer"),
            @ApiResponse(responseCode = "400", description = "Invalid message"),
            @ApiResponse(responseCode = "401", description = "Authentication required"),
            @ApiResponse(responseCode = "403", description = "Customer role required"),
            @ApiResponse(responseCode = "404", description = "Order not found")
    })
    public SupportChatResponse chat(
            @Valid @RequestBody SupportChatRequest request,
            Authentication authentication) {
        return supportService.chat(request, authentication);
    }
}
