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
import java.util.List;
import java.util.UUID;

@Service
public class RedisRiderLocationStore implements RiderLocationStore {
    private static final String GEO_KEY = "tomato:riders:geo";
    private static final String AVAILABILITY_KEY = "tomato:riders:availability";
    private static final String LAST_SEEN_KEY = "tomato:riders:last-seen";

    private final StringRedisTemplate redisTemplate;

    public RedisRiderLocationStore(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public void recordLocation(UUID riderId,
                               BigDecimal latitude,
                               BigDecimal longitude) {
        String id = riderId.toString();
        redisTemplate.opsForGeo().add(
                GEO_KEY,
                new Point(longitude.doubleValue(), latitude.doubleValue()),
                id);
        redisTemplate.opsForZSet().add(
                LAST_SEEN_KEY,
                id,
                Instant.now().toEpochMilli());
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
        return lastSeen != null && lastSeen >= freshAfter;
    }

    @Override
    public void markOfflineIfStale() {
        long cutoff = Instant.now().minusSeconds(60).toEpochMilli();
        redisTemplate.opsForZSet()
                .rangeByScore(LAST_SEEN_KEY, 0, cutoff)
                .stream()
                .forEach(riderId -> {
                    redisTemplate.opsForHash().put(
                            AVAILABILITY_KEY, riderId, "OFFLINE");
                    redisTemplate.opsForZSet().remove(LAST_SEEN_KEY, riderId);
                });
    }
}
