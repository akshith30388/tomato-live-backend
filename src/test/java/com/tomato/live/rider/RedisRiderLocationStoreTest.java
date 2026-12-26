package com.tomato.live.rider;

import com.tomato.live.rider.service.RedisRiderLocationStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.core.GeoOperations;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisRiderLocationStoreTest {
    private static final String GEO_KEY = "tomato:riders:geo";
    private static final String LAST_SEEN_KEY = "tomato:riders:last-seen";
    private static final String AVAILABILITY_KEY = "tomato:riders:availability";
    private StringRedisTemplate redisTemplate;
    private GeoOperations<String, String> geoOperations;
    private ZSetOperations<String, String> zSetOperations;
    private HashOperations<String, Object, Object> hashOperations;
    private RedisRiderLocationStore locationStore;
    private UUID riderId;

    @BeforeEach
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        geoOperations = mock(GeoOperations.class);
        zSetOperations = mock(ZSetOperations.class);
        hashOperations = mock(HashOperations.class);
        when(redisTemplate.opsForGeo()).thenReturn(geoOperations);
        when(redisTemplate.opsForZSet()).thenReturn(zSetOperations);
        when(redisTemplate.opsForHash()).thenReturn(hashOperations);
        locationStore = new RedisRiderLocationStore(redisTemplate);
        riderId = UUID.randomUUID();
    }

    @Test
    void repeatedGpsPingsUpdateOneGeoMemberAndRefreshItsTimestamp() {
        when(geoOperations.add(eq(GEO_KEY), any(Point.class), eq(riderId.toString())))
                .thenReturn(1L);
        when(zSetOperations.add(
                eq(LAST_SEEN_KEY), eq(riderId.toString()), anyDouble()))
                .thenReturn(true);

        locationStore.recordLocation(
                riderId, new java.math.BigDecimal("17.38"),
                new java.math.BigDecimal("78.48"));
        locationStore.recordLocation(
                riderId, new java.math.BigDecimal("17.39"),
                new java.math.BigDecimal("78.49"));

        verify(geoOperations, org.mockito.Mockito.times(2)).add(
                eq(GEO_KEY), any(Point.class), eq(riderId.toString()));
        verify(zSetOperations, org.mockito.Mockito.times(2)).add(
                eq(LAST_SEEN_KEY), eq(riderId.toString()), anyDouble());
        verify(hashOperations, times(2)).put(
                eq("tomato:riders:coordinates"),
                eq(riderId.toString()),
                any(String.class));
    }

    @Test
    void marksLocationOfflineAfterTheSixtySecondCutoff() {
        when(zSetOperations.rangeByScore(
                eq(LAST_SEEN_KEY), eq(0d), anyDouble()))
                .thenReturn(Set.of(riderId.toString()));
        when(hashOperations.get(AVAILABILITY_KEY, riderId.toString()))
                .thenReturn("ONLINE");

        assertEquals(java.util.List.of(riderId),
                locationStore.markOfflineIfStale());

        verify(hashOperations).put(
                AVAILABILITY_KEY, riderId.toString(), "OFFLINE");
    }
}
