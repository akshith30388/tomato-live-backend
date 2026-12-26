package com.tomato.live.support.service;

import com.tomato.live.common.enums.OrderStatus;
import com.tomato.live.common.enums.PaymentStatus;
import com.tomato.live.common.exception.BusinessException;
import com.tomato.live.order.dto.OrderTrackingResponse;
import com.tomato.live.order.entity.Order;
import com.tomato.live.order.repository.OrderItemRepository;
import com.tomato.live.order.repository.OrderRepository;
import com.tomato.live.order.service.OrderTrackingService;
import com.tomato.live.restaurant.entity.MenuItem;
import com.tomato.live.restaurant.entity.Restaurant;
import com.tomato.live.restaurant.repository.MenuItemRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SupportContextServiceTest {
    @Mock
    private OrderRepository orderRepository;

    @Mock
    private OrderItemRepository orderItemRepository;

    @Mock
    private MenuItemRepository menuItemRepository;

    @Mock
    private OrderTrackingService trackingService;

    @Test
    void anotherCustomersOrderIsNotFoundAndDoesNotLoadDetails() {
        SupportContextService contextService = new SupportContextService(
                orderRepository, orderItemRepository, menuItemRepository,
                trackingService);
        UUID customerId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        when(orderRepository.findByIdAndCustomer_Id(orderId, customerId))
                .thenReturn(Optional.empty());

        BusinessException exception = assertThrows(BusinessException.class,
                () -> contextService.load(customerId, orderId));

        assertEquals(404, exception.getStatus().value());
        verify(orderItemRepository, never())
                .findTop20ByOrder_IdOrderByItemNameAsc(orderId);
        verify(menuItemRepository, never())
                .findTop20ByRestaurant_IdAndAvailableTrueOrderByNameAsc(
                        org.mockito.ArgumentMatchers.any());
    }

    @Test
    void loadsOnlyTheAuthenticatedCustomersRequestedOrder() {
        SupportContextService contextService = new SupportContextService(
                orderRepository, orderItemRepository, menuItemRepository,
                trackingService);
        UUID customerId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        Restaurant restaurant = mock(Restaurant.class);
        Order order = mock(Order.class);
        when(orderRepository.findByIdAndCustomer_Id(orderId, customerId))
                .thenReturn(Optional.of(order));
        when(order.getId()).thenReturn(orderId);
        when(order.getRestaurant()).thenReturn(restaurant);
        when(order.getStatus()).thenReturn(OrderStatus.PLACED);
        when(order.getPaymentStatus()).thenReturn(PaymentStatus.PENDING);
        when(order.getTotal()).thenReturn(new BigDecimal("12.50"));
        when(order.getCreatedAt()).thenReturn(
                Instant.parse("2026-01-01T10:00:00Z"));
        when(order.getAssignedRiderId()).thenReturn(null);
        when(restaurant.getId()).thenReturn(restaurantId);
        when(restaurant.getName()).thenReturn("Tomato Kitchen");
        when(orderItemRepository
                .findTop20ByOrder_IdOrderByItemNameAsc(orderId))
                .thenReturn(List.of());
        MenuItem menuItem = mock(MenuItem.class);
        when(menuItem.getName()).thenReturn("Pasta");
        when(menuItem.getPrice()).thenReturn(new BigDecimal("12.50"));
        when(menuItemRepository
                .findTop20ByRestaurant_IdAndAvailableTrueOrderByNameAsc(restaurantId))
                .thenReturn(List.of(menuItem));

        SupportContext context = contextService.load(customerId, orderId);

        assertEquals(1, context.orders().size());
        assertEquals(orderId.toString().substring(28),
                context.orders().getFirst().orderReference());
        assertEquals("not_assigned",
                context.orders().getFirst().trackingState());
        assertEquals(1, context.menus().size());
        assertEquals("Pasta",
                context.menus().getFirst().availableItems().getFirst().name());
        verify(orderRepository).findByIdAndCustomer_Id(orderId, customerId);
        verify(restaurant, never()).getAddress();
    }

    @Test
    void includesAssignedRiderAndFreshEtaWithoutSharingCoordinates() {
        SupportContextService contextService = new SupportContextService(
                orderRepository, orderItemRepository, menuItemRepository,
                trackingService);
        UUID customerId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        Instant eta = Instant.parse("2026-01-01T10:30:00Z");
        Restaurant restaurant = mock(Restaurant.class);
        Order order = mock(Order.class);
        when(orderRepository.findByIdAndCustomer_Id(orderId, customerId))
                .thenReturn(Optional.of(order));
        when(order.getId()).thenReturn(orderId);
        when(order.getRestaurant()).thenReturn(restaurant);
        when(order.getStatus()).thenReturn(OrderStatus.PICKED_UP);
        when(order.getPaymentStatus()).thenReturn(PaymentStatus.PAID);
        when(order.getTotal()).thenReturn(new BigDecimal("12.50"));
        when(order.getCreatedAt()).thenReturn(
                Instant.parse("2026-01-01T10:00:00Z"));
        when(order.getAssignedRiderId()).thenReturn(riderId);
        when(restaurant.getId()).thenReturn(restaurantId);
        when(restaurant.getName()).thenReturn("Tomato Kitchen");
        when(orderItemRepository
                .findTop20ByOrder_IdOrderByItemNameAsc(orderId))
                .thenReturn(List.of());
        when(menuItemRepository
                .findTop20ByRestaurant_IdAndAvailableTrueOrderByNameAsc(restaurantId))
                .thenReturn(List.of());
        when(trackingService.getTracking(eq(orderId), any()))
                .thenReturn(new OrderTrackingResponse(
                        orderId, OrderStatus.PICKED_UP, riderId,
                        new BigDecimal("17.38"), new BigDecimal("78.48"),
                        Instant.parse("2026-01-01T10:20:00Z"), eta, true));

        SupportContext context = contextService.load(customerId, orderId);

        assertTrue(context.orders().getFirst().riderAssigned());
        assertEquals(eta,
                context.orders().getFirst().estimatedArrivalTime());
        assertEquals("fresh", context.orders().getFirst().trackingState());
        verify(trackingService).getTracking(eq(orderId), any());
    }
}
