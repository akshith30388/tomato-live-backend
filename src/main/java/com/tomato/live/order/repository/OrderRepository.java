package com.tomato.live.order.repository;

import com.tomato.live.order.entity.Order;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface OrderRepository extends JpaRepository<Order, UUID> {
    Optional<Order> findByCustomer_IdAndIdempotencyKey(UUID customerId, String idempotencyKey);
}
