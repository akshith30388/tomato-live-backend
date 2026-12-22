package com.tomato.live.rider.service;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public interface RiderLocationStore {
    void recordLocation(UUID riderId,
                        BigDecimal latitude,
                        BigDecimal longitude);

    void setAvailability(UUID riderId, boolean available);

    List<UUID> findNearby(BigDecimal latitude,
                          BigDecimal longitude,
                          double radiusKm);

    void markOfflineIfStale();
}
