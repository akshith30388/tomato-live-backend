package com.tomato.live.order;

import com.tomato.live.auth.security.AuthenticatedUser;
import com.tomato.live.common.enums.OrderStatus;
import com.tomato.live.common.enums.Role;
import com.tomato.live.common.exception.BusinessException;
import com.tomato.live.order.dto.OrderTrackingResponse;
import com.tomato.live.order.entity.Order;
import com.tomato.live.order.repository.OrderRepository;
import com.tomato.live.order.service.EtaCalculator;
import com.tomato.live.order.service.OrderTrackingEventService;
import com.tomato.live.order.service.OrderTrackingService;
import com.tomato.live.restaurant.entity.Restaurant;
import com.tomato.live.rider.repository.RiderRepository;
import com.tomato.live.rider.service.RiderLocation;
import com.tomato.live.rider.service.RiderLocationStore;
import com.tomato.live.user.entity.User;
import com.tomato.live.rider.entity.Rider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrderTrackingServiceTest {
    private final UUID orderId = UUID.randomUUID();
    private final UUID customerId = UUID.randomUUID();
    private final UUID riderId = UUID.randomUUID();
    private OrderRepository orderRepository;
    private RiderRepository riderRepository;
    private RiderLocationStore locationStore;
    private OrderTrackingEventService eventService;
    private OrderTrackingService trackingService;
    private Order order;

    @BeforeEach
    void setUp() {
        orderRepository = mock(OrderRepository.class);
        riderRepository = mock(RiderRepository.class);
        locationStore = mock(RiderLocationStore.class);
        eventService = mock(OrderTrackingEventService.class);
        order = mock(Order.class);
        User customer = mock(User.class);
        Restaurant restaurant = mock(Restaurant.class);
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));
        when(order.getId()).thenReturn(orderId);
        when(order.getCustomer()).thenReturn(customer);
        when(customer.getId()).thenReturn(customerId);
        when(order.getRestaurant()).thenReturn(restaurant);
        when(restaurant.getLatitude()).thenReturn(BigDecimal.ZERO);
        when(restaurant.getLongitude()).thenReturn(BigDecimal.ONE);
        when(order.getStatus()).thenReturn(OrderStatus.READY);
        when(order.getAssignedRiderId()).thenReturn(null);
        trackingService = new OrderTrackingService(
                orderRepository, riderRepository, locationStore,
                new EtaCalculator(20), eventService);
    }

    @Test
    void unassignedOrderReturnsNoRiderLocationOrEta() {
        OrderTrackingResponse response = trackingService.getTracking(
                orderId, authentication(customerId, Role.CUSTOMER));

        assertEquals(orderId, response.orderId());
        assertEquals(OrderStatus.READY, response.status());
        assertNull(response.assignedRiderId());
        assertNull(response.riderLatitude());
        assertNull(response.lastLocationUpdate());
        assertNull(response.estimatedArrivalTime());
        assertFalse(response.locationFresh());
        verify(locationStore, never()).findLocation(riderId);
    }

    @Test
    void assignedRiderGetsFreshLocationAndPrePickupEtaToRestaurant() {
        when(order.getAssignedRiderId()).thenReturn(riderId);
        Instant lastUpdated = Instant.now();
        when(locationStore.findLocation(riderId)).thenReturn(Optional.of(
                new RiderLocation(BigDecimal.ZERO, BigDecimal.ZERO, lastUpdated)));

        Instant before = Instant.now();
        OrderTrackingResponse response = trackingService.getTracking(
                orderId, authentication(customerId, Role.CUSTOMER));

        assertEquals(riderId, response.assignedRiderId());
        assertEquals(BigDecimal.ZERO, response.riderLatitude());
        assertTrue(response.locationFresh());
        assertTrue(response.estimatedArrivalTime().isAfter(before));
        assertTrue(response.estimatedArrivalTime().isBefore(
                before.plusSeconds(22000)));
    }

    @Test
    void pickupStageUsesDeliveryCoordinatesForEta() {
        when(order.getAssignedRiderId()).thenReturn(riderId);
        when(order.getStatus()).thenReturn(OrderStatus.PICKED_UP);
        when(order.getDeliveryLatitude()).thenReturn(BigDecimal.ZERO);
        when(order.getDeliveryLongitude()).thenReturn(BigDecimal.ZERO);
        when(locationStore.findLocation(riderId)).thenReturn(Optional.of(
                new RiderLocation(
                        BigDecimal.ZERO,
                        BigDecimal.ONE,
                        Instant.now())));

        OrderTrackingResponse response = trackingService.getTracking(
                orderId, authentication(customerId, Role.CUSTOMER));

        assertTrue(response.estimatedArrivalTime().isAfter(Instant.now()));
    }

    @Test
    void missingOrStaleRedisLocationHasNoEta() {
        when(order.getAssignedRiderId()).thenReturn(riderId);
        when(locationStore.findLocation(riderId)).thenReturn(Optional.of(
                new RiderLocation(
                        BigDecimal.ZERO,
                        BigDecimal.ZERO,
                        Instant.now().minusSeconds(61))));

        OrderTrackingResponse response = trackingService.getTracking(
                orderId, authentication(customerId, Role.CUSTOMER));

        assertFalse(response.locationFresh());
        assertNull(response.estimatedArrivalTime());
        assertEquals(BigDecimal.ZERO, response.riderLatitude());
    }

    @Test
    void missingRedisDataForAnAssignedRiderReturnsEmptyLocation() {
        when(order.getAssignedRiderId()).thenReturn(riderId);
        when(locationStore.findLocation(riderId)).thenReturn(Optional.empty());

        OrderTrackingResponse response = trackingService.getTracking(
                orderId, authentication(customerId, Role.CUSTOMER));

        assertNull(response.riderLatitude());
        assertNull(response.riderLongitude());
        assertNull(response.lastLocationUpdate());
        assertNull(response.estimatedArrivalTime());
        assertFalse(response.locationFresh());
    }

    @Test
    void customerCannotReadOrSubscribeToAnotherCustomersOrder() {
        assertThrows(BusinessException.class, () -> trackingService.getTracking(
                orderId, authentication(UUID.randomUUID(), Role.CUSTOMER)));
        assertThrows(BusinessException.class, () -> trackingService.stream(
                orderId, authentication(UUID.randomUUID(), Role.CUSTOMER)));

        verify(eventService, never()).subscribe(
                org.mockito.ArgumentMatchers.eq(orderId),
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    void terminalOrderDoesNotExposeRiderLocationOrEta() {
        when(order.getAssignedRiderId()).thenReturn(riderId);
        when(order.getStatus()).thenReturn(OrderStatus.DELIVERED);

        OrderTrackingResponse response = trackingService.getTracking(
                orderId, authentication(customerId, Role.CUSTOMER));

        assertEquals(riderId, response.assignedRiderId());
        assertNull(response.riderLatitude());
        assertNull(response.estimatedArrivalTime());
        assertFalse(response.locationFresh());
        verify(locationStore, never()).findLocation(riderId);
    }

    @Test
    void cancelledOrderDoesNotExposeRiderLocationOrEta() {
        when(order.getAssignedRiderId()).thenReturn(riderId);
        when(order.getStatus()).thenReturn(OrderStatus.CANCELLED);

        OrderTrackingResponse response = trackingService.getTracking(
                orderId, authentication(customerId, Role.CUSTOMER));

        assertNull(response.riderLatitude());
        assertNull(response.estimatedArrivalTime());
        assertFalse(response.locationFresh());
        verify(locationStore, never()).findLocation(riderId);
    }

    @Test
    void onlyAssignedRiderCanAccessRiderTrackingRole() {
        UUID riderUserId = UUID.randomUUID();
        when(order.getAssignedRiderId()).thenReturn(riderId);
        Rider rider = mock(Rider.class);
        when(rider.getId()).thenReturn(riderId);
        when(riderRepository.findByUserId(riderUserId))
                .thenReturn(Optional.of(rider));

        trackingService.getTracking(
                orderId, authentication(riderUserId, Role.RIDER));

        verify(locationStore).findLocation(riderId);
    }

    private Authentication authentication(UUID userId, Role role) {
        Authentication authentication = mock(Authentication.class);
        when(authentication.getPrincipal()).thenReturn(new AuthenticatedUser(
                userId, "tracking@example.com", role));
        return authentication;
    }
}
