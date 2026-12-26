package com.tomato.live.rider.service;

import com.tomato.live.auth.security.AuthenticatedUser;
import com.tomato.live.common.enums.RiderAvailability;
import com.tomato.live.common.enums.Role;
import com.tomato.live.common.exception.BusinessException;
import com.tomato.live.rider.dto.RiderAvailabilityRequest;
import com.tomato.live.rider.dto.RiderLocationRequest;
import com.tomato.live.rider.dto.RiderProfileResponse;
import com.tomato.live.rider.entity.Rider;
import com.tomato.live.rider.repository.RiderRepository;
import com.tomato.live.order.service.OrderTrackingEventService;
import com.tomato.live.user.repository.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Service
public class RiderService {
    private static final Logger logger = LoggerFactory.getLogger(RiderService.class);

    private final RiderRepository riderRepository;
    private final UserRepository userRepository;
    private final RiderLocationStore locationStore;
    private final OrderTrackingEventService trackingEventService;

    public RiderService(RiderRepository riderRepository,
                        UserRepository userRepository,
                        RiderLocationStore locationStore,
                        OrderTrackingEventService trackingEventService) {
        this.riderRepository = riderRepository;
        this.userRepository = userRepository;
        this.locationStore = locationStore;
        this.trackingEventService = trackingEventService;
    }

    @Transactional
    public RiderProfileResponse getOrCreateProfile(Authentication authentication) {
        AuthenticatedUser principal = requireRider(authentication);
        Rider rider = riderRepository.findByUserId(principal.getId())
                .orElseGet(() -> riderRepository.save(new Rider(
                        userRepository.findById(principal.getId())
                                .orElseThrow(() -> new BusinessException(
                                        HttpStatus.UNAUTHORIZED, "UNAUTHORIZED",
                                        "Rider user not found")),
                        5)));
        return toResponse(rider);
    }

    @Transactional
    public RiderProfileResponse changeAvailability(
            RiderAvailabilityRequest request,
            Authentication authentication) {
        Rider rider = getOrCreateRider(authentication);
        if (request.availability() == RiderAvailability.ONLINE) {
            boolean hasFreshLocation;
            try {
                hasFreshLocation = locationStore.findLocation(rider.getId())
                        .map(location -> location.lastUpdatedAt()
                                .isAfter(Instant.now().minusSeconds(60)))
                        .orElse(false);
            } catch (RuntimeException exception) {
                throw new BusinessException(
                        HttpStatus.SERVICE_UNAVAILABLE, "REDIS_UNAVAILABLE",
                        "Availability could not be stored in Redis");
            }
            if (!hasFreshLocation) {
                throw new BusinessException(
                        HttpStatus.CONFLICT, "CONFLICT",
                        "Send a fresh rider location before going online");
            }
        }
        rider.setAvailability(request.availability());
        Rider saved = riderRepository.save(rider);
        try {
            locationStore.setAvailability(
                    saved.getId(), request.availability() == RiderAvailability.ONLINE);
        } catch (RuntimeException exception) {
            throw new BusinessException(
                    HttpStatus.SERVICE_UNAVAILABLE, "REDIS_UNAVAILABLE",
                    "Availability could not be stored in Redis");
        }
        return toResponse(saved);
    }

    @Transactional
    public RiderProfileResponse updateLocation(
            RiderLocationRequest request,
            Authentication authentication) {
        Rider rider = getOrCreateRider(authentication);
        Instant updatedAt;
        try {
            updatedAt = locationStore.recordLocation(
                    rider.getId(), request.latitude(), request.longitude());
        } catch (RuntimeException exception) {
            throw new BusinessException(
                    HttpStatus.SERVICE_UNAVAILABLE, "REDIS_UNAVAILABLE",
                    "Location could not be stored in Redis");
        }
        trackingEventService.riderLocationChanged(
                rider.getId(),
                new RiderLocation(
                        request.latitude(), request.longitude(), updatedAt));
        return toResponse(rider, updatedAt);
    }

    @Scheduled(fixedDelay = 15000)
    @Transactional
    public void offlineStaleRiders() {
        try {
            List<UUID> staleRiders = locationStore.markOfflineIfStale();
            if (!staleRiders.isEmpty()) {
                riderRepository.markOfflineByIds(
                        RiderAvailability.ONLINE,
                        RiderAvailability.OFFLINE,
                        Instant.now(),
                        staleRiders);
            }
        } catch (RuntimeException exception) {
            logger.warn("Could not synchronize stale rider availability", exception);
        }
    }

    private Rider getOrCreateRider(Authentication authentication) {
        AuthenticatedUser principal = requireRider(authentication);
        return riderRepository.findByUserId(principal.getId())
                .orElseGet(() -> riderRepository.save(new Rider(
                        userRepository.findById(principal.getId())
                                .orElseThrow(() -> new BusinessException(
                                        HttpStatus.UNAUTHORIZED, "UNAUTHORIZED",
                                        "Rider user not found")),
                        5)));
    }

    private AuthenticatedUser requireRider(Authentication authentication) {
        if (!(authentication.getPrincipal() instanceof AuthenticatedUser principal)
                || principal.getRole() != Role.RIDER) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN, "FORBIDDEN", "Rider role required");
        }
        return principal;
    }

    private RiderProfileResponse toResponse(Rider rider) {
        return new RiderProfileResponse(
                rider.getId(),
                rider.getAvailability(),
                rider.getCapacity(),
                rider.getActiveDeliveryCount(),
                rider.getLastSeenAt()
        );
    }

    private RiderProfileResponse toResponse(Rider rider, Instant lastSeenAt) {
        return new RiderProfileResponse(
                rider.getId(),
                rider.getAvailability(),
                rider.getCapacity(),
                rider.getActiveDeliveryCount(),
                lastSeenAt);
    }
}
