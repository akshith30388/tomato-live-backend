package com.tomato.live.order.service;

import com.tomato.live.auth.security.AuthenticatedUser;
import com.tomato.live.common.enums.Role;
import com.tomato.live.common.exception.BusinessException;
import com.tomato.live.order.dto.CreateOrderRequest;
import com.tomato.live.order.dto.OrderResponse;
import com.tomato.live.order.entity.Order;
import com.tomato.live.order.repository.OrderRepository;
import com.tomato.live.restaurant.entity.Restaurant;
import com.tomato.live.restaurant.repository.RestaurantRepository;
import com.tomato.live.user.entity.User;
import com.tomato.live.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

@Service
public class OrderService {
    private final OrderRepository orderRepository;
    private final RestaurantRepository restaurantRepository;
    private final UserRepository userRepository;
    private final EntityManager entityManager;

    public OrderService(OrderRepository orderRepository,
                        RestaurantRepository restaurantRepository,
                        UserRepository userRepository,
                        EntityManager entityManager) {
        this.orderRepository = orderRepository;
        this.restaurantRepository = restaurantRepository;
        this.userRepository = userRepository;
        this.entityManager = entityManager;
    }

    @Transactional
    public OrderResponse createOrder(CreateOrderRequest request,
                                     String idempotencyKey,
                                     Authentication authentication) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "BAD_REQUEST",
                    "Idempotency-Key header is required");
        }
        if (idempotencyKey.length() > 255) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "BAD_REQUEST",
                    "Idempotency-Key must not exceed 255 characters");
        }

        if (!(authentication.getPrincipal() instanceof AuthenticatedUser principal)
                || principal.getRole() != Role.CUSTOMER) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN,
                    "FORBIDDEN",
                    "Only customers can create orders");
        }

        Restaurant restaurant = restaurantRepository.findById(request.restaurantId())
                .orElseThrow(() -> new BusinessException(
                        HttpStatus.NOT_FOUND,
                        "NOT_FOUND",
                        "Restaurant not found"));
        if (!restaurant.isActive()) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "CONFLICT",
                    "Restaurant is inactive");
        }

        User customer = userRepository.findById(principal.getId())
                .orElseThrow(() -> new BusinessException(
                        HttpStatus.UNAUTHORIZED,
                        "UNAUTHORIZED",
                        "Authenticated customer not found"));

        BigDecimal normalizedTotal = request.total().setScale(2);
        String requestHash = calculateRequestHash(
                customer.getId(), restaurant.getId(), normalizedTotal);

        String normalizedKey = idempotencyKey.trim();
        var existing = orderRepository
                .findByCustomer_IdAndIdempotencyKey(customer.getId(), normalizedKey);
        if (existing.isPresent()) {
            return resolveExisting(existing.get(), requestHash);
        }

        UUID orderId = UUID.randomUUID();
        Instant now = Instant.now();
        int inserted = entityManager.createNativeQuery("""
                INSERT INTO orders (
                    id, customer_id, restaurant_id, status, total,
                    idempotency_key, request_hash, created_at, updated_at
                )
                VALUES (?, ?, ?, 'PLACED', ?, ?, ?, ?, ?)
                ON CONFLICT (customer_id, idempotency_key) DO NOTHING
                """)
                .setParameter(1, orderId)
                .setParameter(2, customer.getId())
                .setParameter(3, restaurant.getId())
                .setParameter(4, normalizedTotal)
                .setParameter(5, normalizedKey)
                .setParameter(6, requestHash)
                .setParameter(7, now)
                .setParameter(8, now)
                .executeUpdate();

        var persisted = orderRepository
                .findByCustomer_IdAndIdempotencyKey(customer.getId(), normalizedKey)
                .orElseThrow(() -> new BusinessException(
                        HttpStatus.INTERNAL_SERVER_ERROR,
                        "INTERNAL_ERROR",
                        "Unable to persist order"));

        if (inserted == 0) {
            return resolveExisting(persisted, requestHash);
        }
        return toResponse(persisted);
    }

    private OrderResponse resolveExisting(Order existing, String requestHash) {
        if (!existing.getRequestHash().equals(requestHash)) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "CONFLICT",
                    "Idempotency-Key was reused with a different payload");
        }
        return toResponse(existing);
    }

    private String calculateRequestHash(UUID customerId,
                                        UUID restaurantId,
                                        BigDecimal total) {
        String payload = "customer=" + customerId
                + "|restaurant=" + restaurantId
                + "|total=" + total.toPlainString();
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(
                    digest.digest(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private OrderResponse toResponse(Order order) {
        return new OrderResponse(
                order.getId(),
                order.getStatus(),
                order.getTotal()
        );
    }
}
