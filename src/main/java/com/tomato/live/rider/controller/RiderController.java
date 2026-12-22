package com.tomato.live.rider.controller;

import com.tomato.live.rider.dto.RiderAvailabilityRequest;
import com.tomato.live.rider.dto.RiderLocationRequest;
import com.tomato.live.rider.dto.RiderProfileResponse;
import com.tomato.live.rider.service.RiderService;
import com.tomato.live.rider.dto.RiderOffersResponse;
import com.tomato.live.rider.service.RiderOfferService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.PathVariable;

import java.util.UUID;

@RestController
@RequestMapping("/api/riders")
@Tag(name = "Riders")
@SecurityRequirement(name = "bearerAuth")
public class RiderController {
    private final RiderService riderService;
    private final RiderOfferService riderOfferService;

    public RiderController(RiderService riderService,
                           RiderOfferService riderOfferService) {
        this.riderService = riderService;
        this.riderOfferService = riderOfferService;
    }

    @GetMapping("/me")
    @Operation(summary = "View authenticated rider profile")
    public RiderProfileResponse getProfile(Authentication authentication) {
        return riderService.getOrCreateProfile(authentication);
    }

    @PutMapping("/availability")
    @Operation(summary = "Change rider availability")
    public RiderProfileResponse changeAvailability(
            @Valid @RequestBody RiderAvailabilityRequest request,
            Authentication authentication) {
        return riderService.changeAvailability(request, authentication);
    }

    @PostMapping("/location")
    @Operation(summary = "Store authenticated rider GPS location")
    public RiderProfileResponse updateLocation(
            @Valid @RequestBody RiderLocationRequest request,
            Authentication authentication) {
        return riderService.updateLocation(request, authentication);
    }

    @GetMapping("/{riderId}/offers")
    @Operation(summary = "View active offers for an authenticated rider")
    public RiderOffersResponse getOffers(
            @PathVariable UUID riderId,
            Authentication authentication) {
        return riderOfferService.getOffers(riderId, authentication);
    }

    @PostMapping("/offers/{offerId}/accept")
    @Operation(summary = "Accept an active rider offer")
    public void acceptOffer(
            @PathVariable UUID offerId,
            Authentication authentication) {
        riderOfferService.accept(offerId, authentication);
    }

    @PostMapping("/offers/{offerId}/reject")
    @Operation(summary = "Reject an active rider offer")
    public void rejectOffer(
            @PathVariable UUID offerId,
            Authentication authentication) {
        riderOfferService.reject(offerId, authentication);
    }
}
