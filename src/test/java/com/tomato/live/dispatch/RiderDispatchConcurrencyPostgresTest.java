package com.tomato.live.dispatch;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers(disabledWithoutDocker = true)
class RiderDispatchConcurrencyPostgresTest {
    @Container
    static final PostgreSQLContainer<?> postgres =
            new PostgreSQLContainer<>("postgres:18-alpine")
                    .withDatabaseName("tomato_dispatch_test")
                    .withUsername("tomato")
                    .withPassword("tomato");

    @BeforeAll
    static void migrate() {
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(),
                        postgres.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    @Test
    void twoOrdersCannotConsumeOneRidersLastCapacitySlot() throws Exception {
        Fixture fixture = createFixture();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> first = workers.submit(() -> claimCapacity(
                    fixture.riderId(), fixture.orderIds().get(0), ready, start));
            Future<Boolean> second = workers.submit(() -> claimCapacity(
                    fixture.riderId(), fixture.orderIds().get(1), ready, start));
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            int accepted = (first.get(10, TimeUnit.SECONDS) ? 1 : 0)
                    + (second.get(10, TimeUnit.SECONDS) ? 1 : 0);
            assertEquals(1, accepted);
            assertEquals(1, activeDeliveryCount(fixture.riderId()));
        } finally {
            workers.shutdownNow();
            workers.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void databaseRejectsTwoActiveOffersForOneOrder() throws Exception {
        Fixture fixture = createFixture();
        UUID firstRiderId = fixture.riderId();
        UUID secondRiderId = createRider();
        insertOffer(fixture.orderIds().get(0), firstRiderId);

        SQLException exception = org.junit.jupiter.api.Assertions.assertThrows(
                SQLException.class,
                () -> insertOffer(fixture.orderIds().get(0), secondRiderId));

        assertEquals("23505", exception.getSQLState());
    }

    private boolean claimCapacity(UUID riderId,
                                  UUID orderId,
                                  CountDownLatch ready,
                                  CountDownLatch start) throws Exception {
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            ready.countDown();
            start.await();
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT id FROM orders WHERE id = ? FOR UPDATE")) {
                statement.setObject(1, orderId);
                try (ResultSet result = statement.executeQuery()) {
                    result.next();
                }
            }
            int activeCount;
            int capacity;
            try (PreparedStatement statement = connection.prepareStatement("""
                    SELECT active_delivery_count, capacity
                    FROM riders
                    WHERE id = ?
                    FOR UPDATE
                    """)) {
                statement.setObject(1, riderId);
                try (ResultSet result = statement.executeQuery()) {
                    result.next();
                    activeCount = result.getInt(1);
                    capacity = result.getInt(2);
                }
            }
            if (activeCount >= capacity) {
                connection.rollback();
                return false;
            }
            try (PreparedStatement statement = connection.prepareStatement("""
                    UPDATE riders
                    SET active_delivery_count = active_delivery_count + 1
                    WHERE id = ?
                    """)) {
                statement.setObject(1, riderId);
                statement.executeUpdate();
            }
            connection.commit();
            return true;
        }
    }

    private int activeDeliveryCount(UUID riderId) throws SQLException {
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT active_delivery_count FROM riders WHERE id = ?")) {
            statement.setObject(1, riderId);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                return result.getInt(1);
            }
        }
    }

    private Fixture createFixture() throws SQLException {
        Instant now = Instant.now();
        UUID customerId = createUser("CUSTOMER");
        UUID restaurantId = UUID.randomUUID();
        UUID riderId = createRider();
        List<UUID> orderIds = List.of(UUID.randomUUID(), UUID.randomUUID());
        try (Connection connection = connection()) {
            try (PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO restaurants (
                        id, name, email, address, latitude, longitude,
                        active, created_at, updated_at
                    ) VALUES (?, 'Test Restaurant', ?, 'Test address',
                              17.38, 78.48, true, ?, ?)
                    """)) {
                statement.setObject(1, restaurantId);
                statement.setString(2, restaurantId + "@example.com");
                statement.setTimestamp(3, Timestamp.from(now));
                statement.setTimestamp(4, Timestamp.from(now));
                statement.executeUpdate();
            }
            try (PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO orders (
                        id, customer_id, restaurant_id, status, total,
                        idempotency_key, request_hash, created_at, updated_at
                    ) VALUES (?, ?, ?, 'READY', 10, ?, ?, ?, ?)
                    """)) {
                for (UUID orderId : orderIds) {
                    statement.setObject(1, orderId);
                    statement.setObject(2, customerId);
                    statement.setObject(3, restaurantId);
                    statement.setString(4, UUID.randomUUID().toString());
                    statement.setString(5, "0123456789abcdef0123456789abcdef"
                            + "0123456789abcdef0123456789abcdef");
                    statement.setTimestamp(6, Timestamp.from(now));
                    statement.setTimestamp(7, Timestamp.from(now));
                    statement.executeUpdate();
                }
            }
        }
        return new Fixture(riderId, orderIds);
    }

    private UUID createRider() throws SQLException {
        UUID userId = createUser("RIDER");
        UUID riderId = UUID.randomUUID();
        Instant now = Instant.now();
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement("""
                     INSERT INTO riders (
                         id, user_id, capacity, active_delivery_count,
                         availability, created_at, updated_at
                     ) VALUES (?, ?, 1, 0, 'ONLINE', ?, ?)
                     """)) {
            statement.setObject(1, riderId);
            statement.setObject(2, userId);
            statement.setTimestamp(3, Timestamp.from(now));
            statement.setTimestamp(4, Timestamp.from(now));
            statement.executeUpdate();
        }
        return riderId;
    }

    private UUID createUser(String role) throws SQLException {
        UUID userId = UUID.randomUUID();
        Instant now = Instant.now();
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement("""
                     INSERT INTO users (
                         id, name, email, password_hash, role,
                         created_at, updated_at
                     ) VALUES (?, 'Test', ?, 'hash', ?, ?, ?)
                     """)) {
            statement.setObject(1, userId);
            statement.setString(2, userId + "@example.com");
            statement.setString(3, role);
            statement.setTimestamp(4, Timestamp.from(now));
            statement.setTimestamp(5, Timestamp.from(now));
            statement.executeUpdate();
        }
        return userId;
    }

    private void insertOffer(UUID orderId, UUID riderId) throws SQLException {
        Instant now = Instant.now();
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement("""
                     INSERT INTO rider_offers (
                         id, order_id, rider_id, status, expires_at,
                         created_at, updated_at
                     ) VALUES (?, ?, ?, 'OFFERED', ?, ?, ?)
                     """)) {
            statement.setObject(1, UUID.randomUUID());
            statement.setObject(2, orderId);
            statement.setObject(3, riderId);
            statement.setTimestamp(4, Timestamp.from(now.plusSeconds(30)));
            statement.setTimestamp(5, Timestamp.from(now));
            statement.setTimestamp(6, Timestamp.from(now));
            statement.executeUpdate();
        }
    }

    private Connection connection() throws SQLException {
        return DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(),
                postgres.getPassword());
    }

    private record Fixture(UUID riderId, List<UUID> orderIds) {
    }
}
