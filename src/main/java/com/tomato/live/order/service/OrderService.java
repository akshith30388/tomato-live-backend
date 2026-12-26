package com.tomato.live.order.service;

import com.tomato.live.auth.security.AuthenticatedUser;
import com.tomato.live.common.enums.Role;
import com.tomato.live.common.exception.BusinessException;
import com.tomato.live.order.dto.CreateOrderRequest;
import com.tomato.live.order.dto.OrderItemRequest;
import com.tomato.live.order.dto.OrderDetailResponse;
import com.tomato.live.order.dto.OrderItemResponse;
import com.tomato.live.order.dto.OrderRestaurantResponse;
import com.tomato.live.order.dto.OrderResponse;
import com.tomato.live.order.entity.Order;
import com.tomato.live.order.entity.OrderItem;
import com.tomato.live.order.repository.OrderItemRepository;
import com.tomato.live.order.repository.OrderRepository;
import com.tomato.live.restaurant.entity.Restaurant;
import com.tomato.live.restaurant.entity.MenuItem;
import com.tomato.live.restaurant.repository.MenuItemRepository;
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
import java.util.List;
import com.tomato.live.dispatch.entity.DispatchOutbox;
import com.tomato.live.dispatch.repository.DispatchOutboxRepository;
import com.tomato.live.rider.repository.RiderRepository;
import com.tomato.live.common.enums.OrderStatus;
import com.tomato.live.common.enums.PaymentStatus;

@Service
public class OrderService {
    private final OrderRepository orderRepository;
    private final RestaurantRepository restaurantRepository;
    private final UserRepository userRepository;
    private final EntityManager entityManager;
    private final MenuItemRepository menuItemRepository;
    private final OrderItemRepository orderItemRepository;
    private final DispatchOutboxRepository dispatchOutboxRepository;
    private final RiderRepository riderRepository;
    private final OrderTrackingEventService trackingEventService;

    public OrderService(OrderRepository orderRepository,
                        RestaurantRepository restaurantRepository,
                        UserRepository userRepository,
                        EntityManager entityManager,
                        MenuItemRepository menuItemRepository,
                        OrderItemRepository orderItemRepository,
                        DispatchOutboxRepository dispatchOutboxRepository,
                        RiderRepository riderRepository,
                        OrderTrackingEventService trackingEventService) {
        this.orderRepository = orderRepository;
        this.restaurantRepository = restaurantRepository;
        this.userRepository = userRepository;
        this.entityManager = entityManager;
        this.menuItemRepository = menuItemRepository;
        this.orderItemRepository = orderItemRepository;
        this.dispatchOutboxRepository = dispatchOutboxRepository;
        this.riderRepository = riderRepository;
        this.trackingEventService = trackingEventService;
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
        if (request.items() == null || request.items().isEmpty()) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "BAD_REQUEST",
                    "At least one menu item is required");
        }

        Restaurant restaurant = restaurantRepository.findById(request.restaurantId())
                .orElseThrow(() -> new BusinessException(
                        HttpStatus.NOT_FOUND,
                        "NOT_FOUND",
                        "Restaurant not found"));
        if ((request.deliveryLatitude() == null)
                != (request.deliveryLongitude() == null)) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST, "BAD_REQUEST",
                    "Delivery latitude and longitude must be provided together");
        }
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
                customer.getId(), restaurant.getId(), normalizedTotal,
                request.deliveryLatitude(), request.deliveryLongitude(),
                request.items());

        if (request.items() != null && !request.items().isEmpty()) {
            BigDecimal itemsTotal = BigDecimal.ZERO;
            for (var itemRequest : request.items()) {
                MenuItem item = menuItemRepository.findById(itemRequest.menuItemId())
                        .orElseThrow(() -> new BusinessException(
                                HttpStatus.NOT_FOUND, "NOT_FOUND",
                                "Menu item not found"));
                if (!item.isAvailable()) {
                    throw new BusinessException(
                            HttpStatus.CONFLICT, "CONFLICT",
                            "Menu item is unavailable");
                }
                if (!item.getRestaurant().getId().equals(restaurant.getId())) {
                    throw new BusinessException(
                            HttpStatus.CONFLICT, "CONFLICT",
                            "Menu item does not belong to restaurant");
                }
                if (itemRequest.quantity() < 1) {
                    throw new BusinessException(
                            HttpStatus.BAD_REQUEST, "BAD_REQUEST",
                            "Menu item quantity must be at least 1");
                }
                itemsTotal = itemsTotal.add(
                        item.getPrice().multiply(
                                BigDecimal.valueOf(itemRequest.quantity())));
            }
            if (itemsTotal.compareTo(normalizedTotal) != 0) {
                throw new BusinessException(
                        HttpStatus.CONFLICT, "CONFLICT",
                        "Order total does not match menu item quantities");
            }
        }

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
                    idempotency_key, request_hash, created_at, updated_at,
                    delivery_latitude, delivery_longitude
                )
                VALUES (?, ?, ?, 'PLACED', ?, ?, ?, ?, ?,
                        CAST(? AS NUMERIC(10,7)),
                        CAST(? AS NUMERIC(10,7)))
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
                .setParameter(9, request.deliveryLatitude())
                .setParameter(10, request.deliveryLongitude())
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
        if (request.items() != null) {
            for (var itemRequest : request.items()) {
                MenuItem item = menuItemRepository.findById(itemRequest.menuItemId())
                        .orElseThrow();
                orderItemRepository.save(new OrderItem(
                        persisted, item, itemRequest.quantity()));
            }
        }
        return toResponse(persisted);
    }

    @Transactional(readOnly = true)
    public List<OrderDetailResponse> findCustomerOrders(Authentication authentication) {
        AuthenticatedUser principal = requireRole(authentication, Role.CUSTOMER);
        return orderRepository.findByCustomer_IdOrderByCreatedAtDesc(principal.getId())
                .stream()
                .map(this::toDetailResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public OrderDetailResponse findCustomerOrder(UUID orderId,
                                                  Authentication authentication) {
        AuthenticatedUser principal = requireRole(authentication, Role.CUSTOMER);
        Order order = findOrder(orderId);
        if (!order.getCustomer().getId().equals(principal.getId())) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "You cannot access another customer's order");
        }
        return toDetailResponse(order);
    }

    @Transactional
    public OrderDetailResponse accept(UUID orderId,
                                      Authentication authentication) {
        AuthenticatedUser principal = requireRole(authentication, Role.RESTAURANT);
        Order order = findOrderWithLock(orderId);
        requireRestaurantOwner(order, principal);
        requireTransition(order, OrderStatus.PLACED, OrderStatus.ACCEPTED);
        order.transitionTo(OrderStatus.ACCEPTED, Instant.now());
        Order saved = orderRepository.save(order);
        publishTrackingUpdate(saved);
        return toDetailResponse(saved);
    }

    @Transactional
    public OrderDetailResponse markReady(UUID orderId,
                                         Authentication authentication) {
        AuthenticatedUser principal = requireRole(authentication, Role.RESTAURANT);
        Order order = orderRepository.findWithLockById(orderId)
                .orElseThrow(() -> new BusinessException(
                        HttpStatus.NOT_FOUND, "NOT_FOUND", "Order not found"));
        requireRestaurantOwner(order, principal);
        requireTransition(order, OrderStatus.ACCEPTED, OrderStatus.READY);
        order.transitionTo(OrderStatus.READY, Instant.now());
        Order saved = orderRepository.save(order);
        publishTrackingUpdate(saved);
        if (saved.getPaymentStatus() == PaymentStatus.PAID
                && dispatchOutboxRepository.findByOrder_Id(saved.getId()).isEmpty()) {
            dispatchOutboxRepository.save(new DispatchOutbox(
                    saved,
                    saved.getId().toString()
                            + "|" + saved.getRestaurant().getId()
                            + "|" + saved.getRestaurant().getLatitude()
                            + "|" + saved.getRestaurant().getLongitude()));
        }
        return toDetailResponse(saved);
    }

    @Transactional
    public OrderDetailResponse pickedUp(UUID orderId,
                                        Authentication authentication) {
        AuthenticatedUser principal = requireRole(authentication, Role.RIDER);
        Order order = findOrderWithLock(orderId);
        if (!isAssignedRider(order, principal)) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "You are not assigned to this order");
        }
        requireTransition(order, OrderStatus.READY, OrderStatus.PICKED_UP);
        order.transitionTo(OrderStatus.PICKED_UP, Instant.now());
        Order saved = orderRepository.save(order);
        publishTrackingUpdate(saved);
        return toDetailResponse(saved);
    }

    @Transactional
    public OrderDetailResponse delivered(UUID orderId,
                                         Authentication authentication) {
        AuthenticatedUser principal = requireRole(authentication, Role.RIDER);
        Order order = orderRepository.findWithLockById(orderId)
                .orElseThrow(() -> new BusinessException(
                        HttpStatus.NOT_FOUND, "NOT_FOUND", "Order not found"));
        if (!isAssignedRider(order, principal)) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "You are not assigned to this order");
        }
        requireTransition(order, OrderStatus.PICKED_UP, OrderStatus.DELIVERED);
        order.transitionTo(OrderStatus.DELIVERED, Instant.now());
        riderRepository.findWithLockById(order.getAssignedRiderId())
                .ifPresent(rider -> {
                    rider.decrementActiveDeliveries();
                    riderRepository.save(rider);
                });
        Order saved = orderRepository.save(order);
        publishTrackingUpdate(saved);
        return toDetailResponse(saved);
    }

    @Transactional
    public OrderDetailResponse cancel(UUID orderId,
                                      Authentication authentication) {
        AuthenticatedUser principal = requireRole(authentication, Role.CUSTOMER);
        Order order = findOrderWithLock(orderId);
        if (!order.getCustomer().getId().equals(principal.getId())) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "You cannot cancel another customer's order");
        }
        requireTransition(order, OrderStatus.PLACED, OrderStatus.CANCELLED);
        order.transitionTo(OrderStatus.CANCELLED, Instant.now());
        Order saved = orderRepository.save(order);
        publishTrackingUpdate(saved);
        return toDetailResponse(saved);
    }

    @Transactional
    public OrderDetailResponse cancelByRestaurant(UUID orderId,
                                                   Authentication authentication) {
        AuthenticatedUser principal = requireRole(authentication, Role.RESTAURANT);
        Order order = findOrderWithLock(orderId);
        requireRestaurantOwner(order, principal);
        if (order.getStatus() != OrderStatus.PLACED
                && order.getStatus() != OrderStatus.ACCEPTED) {
            throw new BusinessException(
                    HttpStatus.CONFLICT, "INVALID_STATE_TRANSITION",
                    "Restaurant cannot cancel order after it is ready");
        }
        order.transitionTo(OrderStatus.CANCELLED, Instant.now());
        Order saved = orderRepository.save(order);
        publishTrackingUpdate(saved);
        return toDetailResponse(saved);
    }

    private AuthenticatedUser requireRole(Authentication authentication, Role role) {
        if (!(authentication.getPrincipal() instanceof AuthenticatedUser principal)
                || principal.getRole() != role) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "Required role: " + role);
        }
        return principal;
    }

    private Order findOrder(UUID orderId) {
        return orderRepository.findById(orderId)
                .orElseThrow(() -> new BusinessException(
                        HttpStatus.NOT_FOUND, "NOT_FOUND", "Order not found"));
    }

    private Order findOrderWithLock(UUID orderId) {
        return orderRepository.findWithLockById(orderId)
                .orElseThrow(() -> new BusinessException(
                        HttpStatus.NOT_FOUND, "NOT_FOUND", "Order not found"));
    }

    private boolean isAssignedRider(Order order, AuthenticatedUser principal) {
        if (order.getAssignedRiderId() == null) {
            return false;
        }
        return riderRepository.findByUserId(principal.getId())
                .map(rider -> rider.getId().equals(order.getAssignedRiderId()))
                .orElse(false);
    }

    private void requireRestaurantOwner(Order order,
                                        AuthenticatedUser principal) {
        if (order.getRestaurant().getOwner() == null
                || !order.getRestaurant().getOwner().getId()
                .equals(principal.getId())) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "You do not own this restaurant");
        }
    }

    private void publishTrackingUpdate(Order order) {
        trackingEventService.orderChanged(
                order.getId(), order.getStatus(), order.getAssignedRiderId());
    }

    private void requireTransition(Order order,
                                   OrderStatus expected,
                                   OrderStatus target) {
        if (order.getStatus() != expected) {
            throw new BusinessException(
                    HttpStatus.CONFLICT, "INVALID_STATE_TRANSITION",
                    "Cannot change order from " + order.getStatus()
                            + " to " + target);
        }
    }

    private OrderDetailResponse toDetailResponse(Order order) {
        Restaurant restaurant = order.getRestaurant();
        List<OrderItemResponse> items = orderItemRepository
                .findByOrderId(order.getId())
                .stream()
                .map(item -> new OrderItemResponse(
                        item.getId(),
                        item.getItemName(),
                        item.getUnitPrice(),
                        item.getQuantity(),
                        item.getLineTotal()))
                .toList();
        return new OrderDetailResponse(
                order.getId(),
                new OrderRestaurantResponse(
                        restaurant.getId(),
                        restaurant.getName(),
                        restaurant.getAddress()),
                items,
                order.getTotal(),
                order.getPaymentStatus(),
                order.getStatus(),
                order.getCreatedAt(),
                order.getAcceptedAt(),
                order.getReadyAt(),
                order.getPickedUpAt(),
                order.getDeliveredAt(),
                order.getCancelledAt()
        );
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
                                        BigDecimal total,
                                        BigDecimal deliveryLatitude,
                                        BigDecimal deliveryLongitude,
                                        List<OrderItemRequest> items) {
        String payload = "customer=" + customerId
                + "|restaurant=" + restaurantId
                + "|total=" + total.toPlainString()
                + "|deliveryLatitude=" + deliveryLatitude
                + "|deliveryLongitude=" + deliveryLongitude;
        if (items != null) {
            String itemsPayload = items.stream()
                    .sorted((left, right) ->
                            left.menuItemId().compareTo(right.menuItemId()))
                    .map(item -> item.menuItemId() + ":" + item.quantity())
                    .collect(java.util.stream.Collectors.joining(","));
            payload += "|items=" + itemsPayload;
        }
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
