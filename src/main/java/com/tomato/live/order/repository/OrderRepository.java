package com.tomato.live.order.repository;

import com.tomato.live.order.entity.Order;
import com.tomato.live.common.enums.OrderStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.List;
import java.util.Collection;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import java.util.UUID;

public interface OrderRepository extends JpaRepository<Order, UUID> {
    Optional<Order> findByCustomer_IdAndIdempotencyKey(UUID customerId, String idempotencyKey);

    List<Order> findByCustomer_IdOrderByCreatedAtDesc(UUID customerId);

    Optional<Order> findByIdAndCustomer_Id(UUID id, UUID customerId);

    List<Order> findTop5ByCustomer_IdOrderByCreatedAtDesc(UUID customerId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Order> findWithLockById(UUID id);

    List<Order> findByAssignedRiderIdAndStatusIn(
            UUID assignedRiderId, Collection<OrderStatus> statuses);
}
