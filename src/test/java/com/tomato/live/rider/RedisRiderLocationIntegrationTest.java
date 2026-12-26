package com.tomato.live.rider;

import com.tomato.live.rider.service.RedisRiderLocationStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers(disabledWithoutDocker = true)
class RedisRiderLocationIntegrationTest {
    @Container
    static final GenericContainer<?> redis = new GenericContainer<>(
            DockerImageName.parse("redis:8-alpine")).withExposedPorts(6379);

    private LettuceConnectionFactory connectionFactory;
    private StringRedisTemplate redisTemplate;
    private RedisRiderLocationStore locationStore;

    @BeforeEach
    void setUp() {
        connectionFactory = new LettuceConnectionFactory(
                redis.getHost(), redis.getMappedPort(6379));
        connectionFactory.afterPropertiesSet();
        redisTemplate = new StringRedisTemplate(connectionFactory);
        redisTemplate.afterPropertiesSet();
        locationStore = new RedisRiderLocationStore(redisTemplate);
    }

    @AfterEach
    void tearDown() {
        connectionFactory.destroy();
    }

    @Test
    void readsLatestGeoPointAndTimestampForRepeatedPings() {
        UUID riderId = UUID.randomUUID();
        locationStore.recordLocation(
                riderId, new BigDecimal("17.38"), new BigDecimal("78.48"));
        Instant latestTimestamp = locationStore.recordLocation(
                riderId, new BigDecimal("17.39"), new BigDecimal("78.49"));

        var location = locationStore.findLocation(riderId).orElseThrow();

        assertEquals(new BigDecimal("17.39"), location.latitude());
        assertEquals(new BigDecimal("78.49"), location.longitude());
        assertEquals(latestTimestamp, location.lastUpdatedAt());
    }

    @Test
    void offlineStaleRiderIsRemovedFromDispatchButKeepsLastKnownLocation() {
        UUID riderId = UUID.randomUUID();
        locationStore.recordLocation(
                riderId, new BigDecimal("17.38"), new BigDecimal("78.48"));
        locationStore.setAvailability(riderId, true);
        redisTemplate.opsForZSet().add(
                "tomato:riders:last-seen",
                riderId.toString(),
                Instant.now().minusSeconds(61).toEpochMilli());

        assertEquals(java.util.List.of(riderId),
                locationStore.markOfflineIfStale());
        assertTrue(locationStore.findNearby(
                new BigDecimal("17.38"), new BigDecimal("78.48"), 1).isEmpty());
        assertTrue(locationStore.findLocation(riderId).isPresent());
    }

    @Test
    void missingRedisGeoMemberReturnsNoLocation() {
        assertFalse(locationStore.findLocation(UUID.randomUUID()).isPresent());
    }

    @Test
    void preservesValidPolarGpsCoordinatesOutsideRedisGeoProjection() {
        UUID riderId = UUID.randomUUID();
        locationStore.recordLocation(
                riderId, new BigDecimal("89"), new BigDecimal("78.48"));

        assertEquals(new BigDecimal("89"),
                locationStore.findLocation(riderId).orElseThrow().latitude());
    }
}
