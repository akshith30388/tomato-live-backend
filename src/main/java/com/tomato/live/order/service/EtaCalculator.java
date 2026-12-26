package com.tomato.live.order.service;

import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Value;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

@Component
public class EtaCalculator {
    private static final double EARTH_RADIUS_KM = 6371.0088;

    private final double averageSpeedKmh;

    public EtaCalculator(
            @Value("${app.tracking.average-rider-speed-kmh:20}")
            double averageSpeedKmh) {
        validateSpeed(averageSpeedKmh);
        this.averageSpeedKmh = averageSpeedKmh;
    }

    public double distanceKm(BigDecimal fromLatitude,
                             BigDecimal fromLongitude,
                             BigDecimal toLatitude,
                             BigDecimal toLongitude) {
        double latitudeDelta = Math.toRadians(
                toLatitude.doubleValue() - fromLatitude.doubleValue());
        double longitudeDelta = Math.toRadians(
                toLongitude.doubleValue() - fromLongitude.doubleValue());
        double fromLatitudeRadians = Math.toRadians(fromLatitude.doubleValue());
        double toLatitudeRadians = Math.toRadians(toLatitude.doubleValue());
        double haversine = Math.pow(Math.sin(latitudeDelta / 2), 2)
                + Math.cos(fromLatitudeRadians) * Math.cos(toLatitudeRadians)
                * Math.pow(Math.sin(longitudeDelta / 2), 2);
        double boundedHaversine = Math.min(1, Math.max(0, haversine));
        return EARTH_RADIUS_KM * 2
                * Math.atan2(
                        Math.sqrt(boundedHaversine),
                        Math.sqrt(1 - boundedHaversine));
    }

    public Instant estimateArrival(BigDecimal fromLatitude,
                                   BigDecimal fromLongitude,
                                   BigDecimal toLatitude,
                                   BigDecimal toLongitude,
                                   Instant now) {
        double distanceKm = distanceKm(
                fromLatitude, fromLongitude, toLatitude, toLongitude);
        long seconds = (long) Math.ceil(distanceKm / averageSpeedKmh * 3600);
        return now.plus(Duration.ofSeconds(seconds));
    }

    private static void validateSpeed(double speed) {
        if (!Double.isFinite(speed) || speed <= 0) {
            throw new IllegalArgumentException(
                    "Average rider speed must be greater than zero");
        }
    }
}
