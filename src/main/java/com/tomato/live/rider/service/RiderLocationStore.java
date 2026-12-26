package com.tomato.live.rider.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RiderLocationStore {
    Instant recordLocation(UUID riderId,
                           BigDecimal latitude,
                           BigDecimal longitude);

    Optional<RiderLocation> findLocation(UUID riderId);

    void setAvailability(UUID riderId, boolean available);

    List<UUID> findNearby(BigDecimal latitude,
                          BigDecimal longitude,
                          double radiusKm);

    List<UUID> markOfflineIfStale();
}
