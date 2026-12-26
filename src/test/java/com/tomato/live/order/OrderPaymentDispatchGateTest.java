package com.tomato.live.order;

import com.tomato.live.auth.security.AuthenticatedUser;
import com.tomato.live.common.enums.OrderStatus;
import com.tomato.live.common.enums.PaymentStatus;
import com.tomato.live.common.enums.Role;
import com.tomato.live.dispatch.entity.DispatchOutbox;
import com.tomato.live.dispatch.repository.DispatchOutboxRepository;
import com.tomato.live.order.entity.Order;
import com.tomato.live.order.repository.OrderItemRepository;
import com.tomato.live.order.repository.OrderRepository;
import com.tomato.live.order.service.OrderService;
import com.tomato.live.order.service.OrderTrackingEventService;
import com.tomato.live.restaurant.entity.Restaurant;
import com.tomato.live.restaurant.repository.MenuItemRepository;
import com.tomato.live.restaurant.repository.RestaurantRepository;
import com.tomato.live.rider.repository.RiderRepository;
import com.tomato.live.user.entity.User;
import com.tomato.live.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrderPaymentDispatchGateTest {
    private final UUID orderId = UUID.randomUUID();
    private final UUID restaurantId = UUID.randomUUID();
    private OrderRepository orderRepository;
    private DispatchOutboxRepository outboxRepository;
    private Order order;
    private Restaurant restaurant;
    private OrderService orderService;
    private Authentication authentication;

    @BeforeEach
    void setUp() {
        orderRepository = mock(OrderRepository.class);
        outboxRepository = mock(DispatchOutboxRepository.class);
        order = mock(Order.class);
        restaurant = mock(Restaurant.class);
        User owner = mock(User.class);
        UUID ownerId = UUID.randomUUID();

        when(orderRepository.findWithLockById(orderId))
                .thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);
        when(order.getId()).thenReturn(orderId);
        when(order.getRestaurant()).thenReturn(restaurant);
        when(order.getStatus()).thenReturn(OrderStatus.ACCEPTED);
        when(order.getTotal()).thenReturn(new BigDecimal("24.50"));
        when(restaurant.getId()).thenReturn(restaurantId);
        when(restaurant.getOwner()).thenReturn(owner);
        when(owner.getId()).thenReturn(ownerId);
        when(restaurant.getLatitude()).thenReturn(new BigDecimal("17.38"));
        when(restaurant.getLongitude()).thenReturn(new BigDecimal("78.48"));
        when(outboxRepository.findByOrder_Id(orderId))
                .thenReturn(Optional.empty());

        orderService = new OrderService(
                orderRepository,
                mock(RestaurantRepository.class),
                mock(UserRepository.class),
                mock(EntityManager.class),
                mock(MenuItemRepository.class),
                orderItemRepository(),
                outboxRepository,
                mock(RiderRepository.class),
                mock(OrderTrackingEventService.class));
        authentication = mock(Authentication.class);
        when(authentication.getPrincipal()).thenReturn(new AuthenticatedUser(
                ownerId, "owner@example.com", Role.RESTAURANT));
    }

    @Test
    void readyUnpaidOrderDoesNotCreateDispatchOutbox() {
        when(order.getPaymentStatus()).thenReturn(PaymentStatus.PENDING);

        orderService.markReady(orderId, authentication);

        verify(orderRepository).findWithLockById(orderId);
        verify(outboxRepository, never()).findByOrder_Id(orderId);
        verify(outboxRepository, never()).save(any(DispatchOutbox.class));
    }

    @Test
    void readyPaidOrderCreatesDispatchOutbox() {
        when(order.getPaymentStatus()).thenReturn(PaymentStatus.PAID);

        orderService.markReady(orderId, authentication);

        verify(orderRepository).findWithLockById(orderId);
        verify(outboxRepository).save(any(DispatchOutbox.class));
    }

    private OrderItemRepository orderItemRepository() {
        OrderItemRepository repository = mock(OrderItemRepository.class);
        when(repository.findByOrderId(orderId)).thenReturn(List.of());
        return repository;
    }
}
