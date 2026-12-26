package com.tomato.live.payment;

import com.tomato.live.common.exception.BusinessException;
import com.tomato.live.payment.dto.PaymentWebhookPayload;
import com.tomato.live.payment.service.PaymentWebhookService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(PaymentWebhookService.class)
@Testcontainers(disabledWithoutDocker = true)
class PaymentWebhookPostgresTest {
    @Container
    static final PostgreSQLContainer<?> postgres =
            new PostgreSQLContainer<>("postgres:18-alpine")
                    .withDatabaseName("tomato_payment_test")
                    .withUsername("tomato")
                    .withPassword("tomato");

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.flyway.enabled", () -> "true");
    }

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PaymentWebhookService paymentWebhookService;

    @Autowired
    private EntityManager entityManager;

    private UUID orderId;

    @BeforeEach
    void createReadyUnpaidOrder() {
        Instant now = Instant.now();
        Timestamp timestamp = Timestamp.from(now);
        UUID customerId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        orderId = UUID.randomUUID();

        jdbcTemplate.update("""
                INSERT INTO users (
                    id, name, email, password_hash, role, created_at, updated_at
                ) VALUES (?, 'Customer', ?, 'hash', 'CUSTOMER', ?, ?)
                """,
                customerId, customerId + "@example.com", timestamp, timestamp);
        jdbcTemplate.update("""
                INSERT INTO restaurants (
                    id, name, email, address, latitude, longitude,
                    active, created_at, updated_at
                ) VALUES (?, 'Restaurant', ?, 'Address', 17.38, 78.48,
                          true, ?, ?)
                """,
                restaurantId, restaurantId + "@example.com", timestamp, timestamp);
        jdbcTemplate.update("""
                INSERT INTO orders (
                    id, customer_id, restaurant_id, status, total,
                    idempotency_key, request_hash, created_at, updated_at
                ) VALUES (?, ?, ?, 'READY', 24.50, ?, ?, ?, ?)
                """,
                orderId, customerId, restaurantId,
                UUID.randomUUID().toString(),
                "0123456789abcdef0123456789abcdef"
                        + "0123456789abcdef0123456789abcdef",
                timestamp, timestamp);
    }

    @Test
    void paidReadyOrderAndDispatchOutboxPersistOnceForDuplicateWebhook() {
        PaymentWebhookPayload payload = successEvent(
                "evt-db-" + UUID.randomUUID(), new BigDecimal("24.50"));

        assertEquals("processed", paymentWebhookService.process(payload).status());
        entityManager.flush();
        assertEquals("PAID", paymentStatus());
        assertEquals(1, count("payment_webhook_events"));
        assertEquals(1, count("dispatch_outbox"));

        assertEquals("duplicate", paymentWebhookService.process(payload).status());
        entityManager.flush();
        assertEquals("PAID", paymentStatus());
        assertEquals(1, count("payment_webhook_events"));
        assertEquals(1, count("dispatch_outbox"));
    }

    @Test
    void amountMismatchPersistsNeitherPaymentEventNorDispatchOutbox() {
        assertThrows(BusinessException.class,
                () -> paymentWebhookService.process(successEvent(
                        "evt-wrong-" + UUID.randomUUID(),
                        new BigDecimal("24.49"))));

        assertEquals("PENDING", paymentStatus());
        assertEquals(0, count("payment_webhook_events"));
        assertEquals(0, count("dispatch_outbox"));
    }

    @Test
    void failedPaymentIsPersistedIdempotentlyWithoutDispatch() {
        PaymentWebhookPayload payload = new PaymentWebhookPayload(
                "evt-failed-" + UUID.randomUUID(),
                "payment.failed",
                orderId,
                new BigDecimal("24.50"));

        assertEquals("processed", paymentWebhookService.process(payload).status());
        entityManager.flush();
        assertEquals("FAILED", paymentStatus());
        assertEquals(1, count("payment_webhook_events"));
        assertEquals(0, count("dispatch_outbox"));

        assertEquals("duplicate", paymentWebhookService.process(payload).status());
        entityManager.flush();
        assertEquals("FAILED", paymentStatus());
        assertEquals(1, count("payment_webhook_events"));
        assertEquals(0, count("dispatch_outbox"));
    }

    private PaymentWebhookPayload successEvent(String eventId, BigDecimal amount) {
        return new PaymentWebhookPayload(
                eventId, "payment.succeeded", orderId, amount);
    }

    private String paymentStatus() {
        return jdbcTemplate.queryForObject(
                "SELECT payment_status FROM orders WHERE id = ?",
                String.class, orderId);
    }

    private int count(String table) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM " + table, Integer.class);
    }
}
