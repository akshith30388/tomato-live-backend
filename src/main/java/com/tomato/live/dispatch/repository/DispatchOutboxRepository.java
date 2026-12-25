package com.tomato.live.dispatch.repository;

import com.tomato.live.dispatch.entity.DispatchOutbox;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import jakarta.persistence.LockModeType;

public interface DispatchOutboxRepository extends JpaRepository<DispatchOutbox, UUID> {
    Optional<DispatchOutbox> findByOrder_Id(UUID orderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<DispatchOutbox> findWithLockByOrder_Id(UUID orderId);

    @Query(value = """
            SELECT *
            FROM dispatch_outbox
            WHERE status IN ('PENDING', 'FAILED')
              AND next_attempt_at <= :cutoff
              AND EXISTS (
                  SELECT 1
                  FROM orders
                  WHERE orders.id = dispatch_outbox.order_id
                    AND orders.payment_status = 'PAID'
                    AND orders.status = 'READY'
              )
            ORDER BY created_at
            LIMIT :batchSize
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<DispatchOutbox> claimDue(
            @Param("cutoff") Instant cutoff,
            @Param("batchSize") int batchSize);
}
