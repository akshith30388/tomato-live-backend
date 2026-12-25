
package com.tomato.live.order;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest
@Testcontainers(disabledWithoutDocker = true)
class OrderIdempotencyPostgresTest {

    @Container
    static PostgreSQLContainer<?> postgres =
            new PostgreSQLContainer<>("postgres:18-alpine")
                    .withDatabaseName("tomato_live_test")
                    .withUsername("tomato")
                    .withPassword("tomato");

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.rabbitmq.listener.simple.auto-startup", () -> "false");
        registry.add("spring.flyway.enabled", () -> "true");
    }

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void concurrentInsertsCreateOnlyOneOrderForCustomerAndKey() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        String key = "concurrent-" + UUID.randomUUID();
        Instant now = Instant.now();

        Timestamp timestamp = Timestamp.from(now);

        jdbcTemplate.update("""
                INSERT INTO users (
                    id, name, email, password_hash, role, created_at, updated_at
                ) VALUES (?, ?, ?, ?, 'CUSTOMER', ?, ?)
                """,
                customerId,
                "Test",
                "test-" + customerId + "@example.com",
                "hash",
                timestamp,
                timestamp
        );

        jdbcTemplate.update("""
                INSERT INTO restaurants (
                    id, name, email, address, latitude, longitude,
                    active, created_at, updated_at
                ) VALUES (?, 'Test', ?, 'Test', 17.38, 78.48, true, ?, ?)
                """,
                restaurantId,
                "restaurant-" + restaurantId + "@example.com",
                timestamp,
                timestamp
        );

        ExecutorService executor = Executors.newFixedThreadPool(12);

        try {
            var tasks = IntStream.range(0, 20)
                    .mapToObj(index -> executor.submit(() -> jdbcTemplate.update("""
                            INSERT INTO orders (
                                id, customer_id, restaurant_id, status, total,
                                idempotency_key, request_hash, created_at, updated_at
                            ) VALUES (?, ?, ?, 'PLACED', 450.00, ?, ?, ?, ?)
                            ON CONFLICT (customer_id, idempotency_key) DO NOTHING
                            """,
                            UUID.randomUUID(),
                            customerId,
                            restaurantId,
                            key,
                            "hash-" + index,
                            timestamp,
                            timestamp
                    )))
                    .toList();

            for (var task : tasks) {
                task.get();
            }
        } finally {
            executor.shutdown();

            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        }

        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM orders
                WHERE customer_id = ? AND idempotency_key = ?
                """,
                Integer.class,
                customerId,
                key
        );

        assertEquals(1, count);
    }
}
