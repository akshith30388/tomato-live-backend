package com.tomato.live.support.service;

import com.tomato.live.auth.security.AuthenticatedUser;
import com.tomato.live.common.enums.OrderStatus;
import com.tomato.live.common.enums.Role;
import com.tomato.live.common.exception.BusinessException;
import com.tomato.live.order.dto.OrderTrackingResponse;
import com.tomato.live.order.entity.Order;
import com.tomato.live.order.entity.OrderItem;
import com.tomato.live.order.repository.OrderItemRepository;
import com.tomato.live.order.repository.OrderRepository;
import com.tomato.live.order.service.OrderTrackingService;
import com.tomato.live.restaurant.entity.MenuItem;
import com.tomato.live.restaurant.entity.Restaurant;
import com.tomato.live.restaurant.repository.MenuItemRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class SupportContextService {
    private static final int HISTORY_LIMIT = 5;

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final MenuItemRepository menuItemRepository;
    private final OrderTrackingService orderTrackingService;

    public SupportContextService(OrderRepository orderRepository,
                                 OrderItemRepository orderItemRepository,
                                 MenuItemRepository menuItemRepository,
                                 OrderTrackingService orderTrackingService) {
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.menuItemRepository = menuItemRepository;
        this.orderTrackingService = orderTrackingService;
    }

    @Transactional(readOnly = true)
    public SupportContext load(UUID customerId, UUID requestedOrderId) {
        List<Order> orders;
        if (requestedOrderId == null) {
            orders = orderRepository
                    .findTop5ByCustomer_IdOrderByCreatedAtDesc(customerId);
        } else {
            Order order = orderRepository
                    .findByIdAndCustomer_Id(requestedOrderId, customerId)
                    .orElseThrow(() -> new BusinessException(
                            HttpStatus.NOT_FOUND,
                            "NOT_FOUND",
                            "Order not found"));
            orders = List.of(order);
        }

        List<SupportContext.OrderSummary> summaries = new ArrayList<>();
        Map<UUID, Restaurant> restaurants = new LinkedHashMap<>();
        for (Order order : orders) {
            Restaurant restaurant = order.getRestaurant();
            restaurants.putIfAbsent(restaurant.getId(), restaurant);
            List<SupportContext.ItemSummary> items = orderItemRepository
                    .findTop20ByOrder_IdOrderByItemNameAsc(order.getId()).stream()
                    .map(this::toItemSummary)
                    .toList();
            TrackingFacts tracking = trackingFacts(order, customerId);
            summaries.add(new SupportContext.OrderSummary(
                    shortReference(order.getId()),
                    order.getCreatedAt(),
                    restaurant.getName(),
                    order.getStatus(),
                    order.getPaymentStatus(),
                    order.getAssignedRiderId() != null,
                    order.getTotal(),
                    items,
                    tracking.state(),
                    tracking.estimatedArrivalTime()));
        }

        List<SupportContext.RestaurantMenu> menus = restaurants.values().stream()
                .map(this::toRestaurantMenu)
                .toList();
        return new SupportContext(List.copyOf(summaries), menus);
    }

    private SupportContext.ItemSummary toItemSummary(OrderItem item) {
        return new SupportContext.ItemSummary(
                item.getItemName(),
                item.getQuantity(),
                item.getUnitPrice(),
                item.getLineTotal());
    }

    private SupportContext.RestaurantMenu toRestaurantMenu(Restaurant restaurant) {
        List<SupportContext.MenuItemSummary> availableItems =
                menuItemRepository
                        .findTop20ByRestaurant_IdAndAvailableTrueOrderByNameAsc(
                                restaurant.getId())
                        .stream()
                        .map(this::toMenuItemSummary)
                        .toList();
        return new SupportContext.RestaurantMenu(
                restaurant.getName(), availableItems);
    }

    private SupportContext.MenuItemSummary toMenuItemSummary(MenuItem item) {
        return new SupportContext.MenuItemSummary(
                item.getName(), item.getPrice());
    }

    private TrackingFacts trackingFacts(Order order, UUID customerId) {
        if (order.getStatus() == OrderStatus.DELIVERED
                || order.getStatus() == OrderStatus.CANCELLED) {
            return new TrackingFacts("completed", null);
        }
        if (order.getAssignedRiderId() == null) {
            return new TrackingFacts("not_assigned", null);
        }

        AuthenticatedUser principal = new AuthenticatedUser(
                customerId, "", Role.CUSTOMER);
        var authentication = new UsernamePasswordAuthenticationToken(
                principal, null, principal.getAuthorities());
        try {
            OrderTrackingResponse response =
                    orderTrackingService.getTracking(order.getId(), authentication);
            if (response.estimatedArrivalTime() != null) {
                return new TrackingFacts(
                        "fresh", response.estimatedArrivalTime());
            }
            return new TrackingFacts(
                    response.locationFresh() ? "fresh_no_eta" : "stale", null);
        } catch (BusinessException exception) {
            if ("REDIS_UNAVAILABLE".equals(exception.getErrorCode())) {
                return new TrackingFacts("unavailable", null);
            }
            throw exception;
        }
    }

    private String shortReference(UUID orderId) {
        String value = orderId.toString();
        return value.substring(value.length() - 8);
    }

    private record TrackingFacts(String state,
                                 java.time.Instant estimatedArrivalTime) {
    }
}
