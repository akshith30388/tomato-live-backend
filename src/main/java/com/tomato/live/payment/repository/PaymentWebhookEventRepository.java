package com.tomato.live.payment.repository;

import com.tomato.live.payment.entity.PaymentWebhookEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public interface PaymentWebhookEventRepository
        extends JpaRepository<PaymentWebhookEvent, String> {

    @Modifying
    @Query(value = """
            INSERT INTO payment_webhook_events (
                event_id, order_id, event_type, amount, processed_at
            )
            VALUES (
                :eventId, :orderId, :eventType, :amount, :processedAt
            )
            ON CONFLICT (event_id) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(@Param("eventId") String eventId,
                       @Param("orderId") UUID orderId,
                       @Param("eventType") String eventType,
                       @Param("amount") BigDecimal amount,
                       @Param("processedAt") Instant processedAt);
}
