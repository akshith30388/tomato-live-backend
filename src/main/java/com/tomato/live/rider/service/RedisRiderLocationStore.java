package com.tomato.live.rider.service;

import org.springframework.data.geo.Circle;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Metrics;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class RedisRiderLocationStore implements RiderLocationStore {
    private static final String GEO_KEY = "tomato:riders:geo";
    private static final String COORDINATES_KEY = "tomato:riders:coordinates";
    private static final String AVAILABILITY_KEY = "tomato:riders:availability";
    private static final String LAST_SEEN_KEY = "tomato:riders:last-seen";
    private static final double MAX_GEO_LATITUDE = 85.05112878;

    private final StringRedisTemplate redisTemplate;

    public RedisRiderLocationStore(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public Instant recordLocation(UUID riderId,
                                  BigDecimal latitude,
                                  BigDecimal longitude) {
        String id = riderId.toString();
        Instant updatedAt = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        redisTemplate.opsForGeo().add(
                GEO_KEY,
                new Point(longitude.doubleValue(), Math.max(
                        -MAX_GEO_LATITUDE,
                        Math.min(MAX_GEO_LATITUDE, latitude.doubleValue()))),
                id);
        redisTemplate.opsForHash().put(
                COORDINATES_KEY,
                id,
                latitude.toPlainString() + "," + longitude.toPlainString());
        redisTemplate.opsForZSet().add(
                LAST_SEEN_KEY,
                id,
                updatedAt.toEpochMilli());
        return updatedAt;
    }

    @Override
    public Optional<RiderLocation> findLocation(UUID riderId) {
        String id = riderId.toString();
        Object coordinates = redisTemplate.opsForHash()
                .get(COORDINATES_KEY, id);
        if (coordinates == null) {
            return Optional.empty();
        }
        Double score = redisTemplate.opsForZSet().score(LAST_SEEN_KEY, id);
        if (score == null) {
            return Optional.empty();
        }
        String[] values = coordinates.toString().split(",", -1);
        if (values.length != 2) {
            throw new IllegalStateException(
                    "Invalid rider coordinates stored in Redis");
        }
        return Optional.of(new RiderLocation(
                new BigDecimal(values[0]),
                new BigDecimal(values[1]),
                Instant.ofEpochMilli(Math.round(score))));
    }

    @Override
    public void setAvailability(UUID riderId, boolean available) {
        redisTemplate.opsForHash().put(
                AVAILABILITY_KEY,
                riderId.toString(),
                available ? "ONLINE" : "OFFLINE");
    }

    @Override
    public List<UUID> findNearby(BigDecimal latitude,
                                 BigDecimal longitude,
                                 double radiusKm) {
        Circle circle = new Circle(
                new Point(longitude.doubleValue(), latitude.doubleValue()),
                new Distance(radiusKm, Metrics.KILOMETERS));
        RedisGeoCommands.GeoRadiusCommandArgs args =
                RedisGeoCommands.GeoRadiusCommandArgs.newGeoRadiusArgs()
                        .sortAscending();
        GeoResults<RedisGeoCommands.GeoLocation<String>> results =
                redisTemplate.opsForGeo().radius(GEO_KEY, circle, args);
        if (results == null) {
            return List.of();
        }
        long freshAfter = Instant.now().minusSeconds(60).toEpochMilli();
        return results.getContent().stream()
                .map(result -> result.getContent().getName())
                .filter(name -> isOnlineAndFresh(name, freshAfter))
                .map(UUID::fromString)
                .toList();
    }

    private boolean isOnlineAndFresh(String riderId, long freshAfter) {
        if (!"ONLINE".equals(
                redisTemplate.opsForHash().get(AVAILABILITY_KEY, riderId))) {
            return false;
        }
        Double lastSeen = redisTemplate.opsForZSet()
                .score(LAST_SEEN_KEY, riderId);
        return lastSeen != null && lastSeen > freshAfter;
    }

    @Override
    public List<UUID> markOfflineIfStale() {
        long cutoff = Instant.now().minusSeconds(60).toEpochMilli();
        var staleRiders = redisTemplate.opsForZSet()
                .rangeByScore(LAST_SEEN_KEY, 0, cutoff);
        if (staleRiders == null || staleRiders.isEmpty()) {
            return List.of();
        }
        staleRiders.stream()
                .filter(riderId -> "ONLINE".equals(
                        redisTemplate.opsForHash()
                                .get(AVAILABILITY_KEY, riderId)))
                .forEach(riderId -> redisTemplate.opsForHash().put(
                        AVAILABILITY_KEY, riderId, "OFFLINE"));
        return staleRiders.stream()
                .map(UUID::fromString)
                .toList();
    }
}
