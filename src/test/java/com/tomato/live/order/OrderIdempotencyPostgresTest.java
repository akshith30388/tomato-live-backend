
package com.tomato.live.order;

import com.tomato.live.common.exception.BusinessException;
import com.tomato.live.support.service.SupportContext;
import com.tomato.live.support.service.SupportContextService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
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

    @Autowired
    private SupportContextService supportContextService;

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

    @Test
    void supportContextUsesOnlyTheAuthenticatedCustomersOrders() {
        UUID customerId = UUID.randomUUID();
        UUID anotherCustomerId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        UUID menuItemId = UUID.randomUUID();
        UUID customerOrderId = UUID.randomUUID();
        UUID anotherOrderId = UUID.randomUUID();
        Instant now = Instant.now();
        Timestamp timestamp = Timestamp.from(now);

        insertCustomer(customerId, timestamp);
        insertCustomer(anotherCustomerId, timestamp);
        jdbcTemplate.update("""
                INSERT INTO restaurants (
                    id, name, email, address, latitude, longitude,
                    active, created_at, updated_at
                ) VALUES (?, 'Test Restaurant', ?, 'Private address',
                          17.38, 78.48, true, ?, ?)
                """,
                restaurantId, "restaurant-" + restaurantId + "@example.com",
                timestamp, timestamp);
        jdbcTemplate.update("""
                INSERT INTO menu_items (
                    id, restaurant_id, name, description, price, available,
                    created_at, updated_at
                ) VALUES (?, ?, 'Pasta', 'Menu detail', 12.50, true, ?, ?)
                """, menuItemId, restaurantId, timestamp, timestamp);
        insertOrder(customerOrderId, customerId, restaurantId, timestamp);
        insertOrder(anotherOrderId, anotherCustomerId, restaurantId, timestamp);
        jdbcTemplate.update("""
                INSERT INTO order_items (
                    id, order_id, menu_item_id, item_name,
                    unit_price, quantity, line_total
                ) VALUES (?, ?, ?, 'Pasta', 12.50, 1, 12.50)
                """, UUID.randomUUID(), customerOrderId, menuItemId);

        SupportContext context = supportContextService.load(customerId, null);

        assertEquals(1, context.orders().size());
        assertEquals(customerOrderId.toString().substring(28),
                context.orders().getFirst().orderReference());
        assertEquals("Pasta",
                context.orders().getFirst().items().getFirst().name());
        assertFalse(context.orders().getFirst().riderAssigned());
        assertEquals("Pasta",
                context.menus().getFirst().availableItems().getFirst().name());
        assertThrows(BusinessException.class,
                () -> supportContextService.load(customerId, anotherOrderId));
    }

    private void insertCustomer(UUID customerId, Timestamp timestamp) {
        jdbcTemplate.update("""
                INSERT INTO users (
                    id, name, email, password_hash, role, created_at, updated_at
                ) VALUES (?, 'Test', ?, 'hash', 'CUSTOMER', ?, ?)
                """,
                customerId, "customer-" + customerId + "@example.com",
                timestamp, timestamp);
    }

    private void insertOrder(UUID orderId, UUID customerId,
                             UUID restaurantId, Timestamp timestamp) {
        jdbcTemplate.update("""
                INSERT INTO orders (
                    id, customer_id, restaurant_id, status, total,
                    idempotency_key, request_hash, created_at, updated_at
                ) VALUES (?, ?, ?, 'PLACED', 12.50, ?, ?, ?, ?)
                """,
                orderId, customerId, restaurantId, "key-" + orderId,
                "0123456789abcdef0123456789abcdef"
                        + "0123456789abcdef0123456789abcdef",
                timestamp, timestamp);
    }
}
