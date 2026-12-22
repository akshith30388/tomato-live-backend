package com.tomato.live.dispatch.repository;

import com.tomato.live.dispatch.entity.DispatchOutbox;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DispatchOutboxRepository extends JpaRepository<DispatchOutbox, UUID> {
    Optional<DispatchOutbox> findByOrder_Id(UUID orderId);

    List<DispatchOutbox> findByStatusAndNextAttemptAtBefore(
            String status, Instant cutoff);
}
