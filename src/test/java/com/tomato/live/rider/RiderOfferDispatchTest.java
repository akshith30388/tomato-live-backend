package com.tomato.live.rider;

import com.tomato.live.common.enums.OrderStatus;
import com.tomato.live.common.enums.PaymentStatus;
import com.tomato.live.common.enums.Role;
import com.tomato.live.common.enums.RiderAvailability;
import com.tomato.live.dispatch.service.DispatchOutboxRetryService;
import com.tomato.live.auth.security.AuthenticatedUser;
import com.tomato.live.order.entity.Order;
import com.tomato.live.order.repository.OrderRepository;
import com.tomato.live.order.service.OrderTrackingEventService;
import com.tomato.live.restaurant.entity.Restaurant;
import com.tomato.live.rider.entity.Rider;
import com.tomato.live.rider.entity.RiderOffer;
import com.tomato.live.rider.repository.RiderOfferRepository;
import com.tomato.live.rider.repository.RiderRepository;
import com.tomato.live.rider.service.DispatchAssignmentResult;
import com.tomato.live.rider.service.OfferExpiredException;
import com.tomato.live.rider.service.RiderLocationStore;
import com.tomato.live.rider.service.RiderLocation;
import com.tomato.live.rider.service.RiderOfferService;
import com.tomato.live.user.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RiderOfferDispatchTest {
    private final UUID orderId = UUID.randomUUID();
    private final UUID riderId = UUID.randomUUID();
    private final UUID riderUserId = UUID.randomUUID();
    private RiderOfferRepository offerRepository;
    private RiderRepository riderRepository;
    private OrderRepository orderRepository;
    private RiderLocationStore locationStore;
    private DispatchOutboxRetryService retryService;
    private OrderTrackingEventService trackingEventService;
    private RiderOfferService offerService;
    private Order order;

    @BeforeEach
    void setUp() {
        offerRepository = mock(RiderOfferRepository.class);
        riderRepository = mock(RiderRepository.class);
        orderRepository = mock(OrderRepository.class);
        locationStore = mock(RiderLocationStore.class);
        retryService = mock(DispatchOutboxRetryService.class);
        trackingEventService = mock(OrderTrackingEventService.class);
        offerService = new RiderOfferService(
                offerRepository, riderRepository, orderRepository,
                locationStore, retryService, trackingEventService, 10);
        order = mock(Order.class);
        Restaurant restaurant = mock(Restaurant.class);
        when(orderRepository.findWithLockById(orderId))
                .thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);
        when(order.getId()).thenReturn(orderId);
        when(order.getStatus()).thenReturn(OrderStatus.READY);
        when(order.getPaymentStatus()).thenReturn(PaymentStatus.PAID);
        when(order.getRestaurant()).thenReturn(restaurant);
        when(restaurant.getLatitude()).thenReturn(new BigDecimal("17.38"));
        when(restaurant.getLongitude()).thenReturn(new BigDecimal("78.48"));
    }

    @Test
    void redeliveredEventDoesNotCreateAnotherActiveOffer() {
        when(offerRepository.existsByOrder_IdAndStatusAndExpiresAtAfter(
                eq(orderId), eq("OFFERED"), any())).thenReturn(true);

        assertEquals(DispatchAssignmentResult.ACTIVE_OFFER_EXISTS,
                offerService.assignNext(orderId));

        verify(locationStore, never()).findNearby(any(), any(), anyDouble());
        verify(retryService, never()).retryWhenNoRiderIsAvailable(orderId);
    }

    @Test
    void noEligibleRidersScheduleDurableOutboxRetry() {
        when(locationStore.findNearby(any(), any(), eq(10.0))).thenReturn(List.of());

        assertEquals(DispatchAssignmentResult.NO_ELIGIBLE_RIDERS,
                offerService.assignNext(orderId));

        verify(retryService).retryWhenNoRiderIsAvailable(orderId);
    }

    @Test
    void unpaidReadyOrderDoesNotSearchForRiders() {
        when(order.getPaymentStatus()).thenReturn(PaymentStatus.PENDING);

        assertEquals(DispatchAssignmentResult.PAYMENT_NOT_CONFIRMED,
                offerService.assignNext(orderId));

        verify(locationStore, never()).findNearby(any(), any(), anyDouble());
        verify(retryService, never()).retryWhenNoRiderIsAvailable(orderId);
    }

    @Test
    void selectsNearestEligibleRiderAfterSkippingStaleAndFullRiders() {
        UUID staleId = UUID.randomUUID();
        UUID fullId = UUID.randomUUID();
        UUID nearestEligibleId = UUID.randomUUID();
        UUID fartherEligibleId = UUID.randomUUID();
        Rider stale = eligibleRider(staleId, Instant.now().minusSeconds(61), true);
        Rider full = eligibleRider(fullId, Instant.now(), false);
        Rider nearestEligible = eligibleRider(
                nearestEligibleId, Instant.now(), true);
        Rider fartherEligible = eligibleRider(
                fartherEligibleId, Instant.now(), true);
        when(locationStore.findNearby(any(), any(), eq(10.0)))
                .thenReturn(List.of(staleId, fullId,
                        nearestEligibleId, fartherEligibleId));
        when(riderRepository.findWithLockById(staleId))
                .thenReturn(Optional.of(stale));
        when(riderRepository.findWithLockById(fullId))
                .thenReturn(Optional.of(full));
        when(riderRepository.findWithLockById(nearestEligibleId))
                .thenReturn(Optional.of(nearestEligible));
        when(riderRepository.findWithLockById(fartherEligibleId))
                .thenReturn(Optional.of(fartherEligible));
        when(locationStore.findLocation(staleId)).thenReturn(Optional.of(
                location(Instant.now().minusSeconds(61))));
        when(locationStore.findLocation(fullId)).thenReturn(Optional.of(
                location(Instant.now())));
        when(locationStore.findLocation(nearestEligibleId)).thenReturn(Optional.of(
                location(Instant.now())));
        when(locationStore.findLocation(fartherEligibleId)).thenReturn(Optional.of(
                location(Instant.now())));

        assertEquals(DispatchAssignmentResult.ASSIGNED,
                offerService.assignNext(orderId));

        verify(offerRepository).save(argThat(offer ->
                offer.getRider().getId().equals(nearestEligibleId)));
        verify(riderRepository, never()).findWithLockById(fartherEligibleId);
        verify(retryService, never()).retryWhenNoRiderIsAvailable(orderId);
    }

    @Test
    void acceptingOfferAssignsRiderAndConsumesCapacity() {
        UUID offerId = UUID.randomUUID();
        Rider rider = rider(riderUserId);
        RiderOffer offer = new RiderOffer(order, rider);
        when(offerRepository.findById(offerId)).thenReturn(Optional.of(offer));
        when(offerRepository.findWithLockById(offerId)).thenReturn(Optional.of(offer));
        when(riderRepository.findWithLockById(riderId)).thenReturn(Optional.of(rider));
        when(rider.hasCapacity()).thenReturn(true);

        offerService.accept(offerId, authentication(riderUserId));

        assertEquals("ACCEPTED", offer.getStatus());
        verify(rider).incrementActiveDeliveries();
        verify(order).setAssignedRiderId(riderId);
    }

    @Test
    void rejectionSchedulesNextOfferOutsideTheHttpRequest() {
        UUID offerId = UUID.randomUUID();
        RiderOffer offer = new RiderOffer(order, rider(riderUserId));
        when(offerRepository.findById(offerId)).thenReturn(Optional.of(offer));
        when(offerRepository.findWithLockById(offerId)).thenReturn(Optional.of(offer));

        offerService.reject(offerId, authentication(riderUserId));

        assertEquals("REJECTED", offer.getStatus());
        verify(locationStore, never()).findNearby(any(), any(), anyDouble());
        verify(retryService).retryAfterOfferEnded(orderId);
        verify(retryService, never()).retryWhenNoRiderIsAvailable(orderId);
    }

    @Test
    void expiredAcceptancePersistsExpiryAndSchedulesNextOffer() {
        UUID offerId = UUID.randomUUID();
        RiderOffer offer = new RiderOffer(order, rider(riderUserId));
        ReflectionTestUtils.setField(
                offer, "expiresAt", Instant.now().minusSeconds(1));
        when(offerRepository.findById(offerId)).thenReturn(Optional.of(offer));
        when(offerRepository.findWithLockById(offerId)).thenReturn(Optional.of(offer));

        OfferExpiredException exception = assertThrows(
                OfferExpiredException.class,
                () -> offerService.accept(offerId, authentication(riderUserId)));

        assertEquals("OFFER_EXPIRED", exception.getErrorCode());
        assertEquals("EXPIRED", offer.getStatus());
        verify(locationStore, never()).findNearby(any(), any(), anyDouble());
        verify(retryService).retryAfterOfferEnded(orderId);
    }

    @Test
    void expiryPollFindsPersistedOfferAndContinuesDispatch() {
        UUID offerId = UUID.randomUUID();
        UUID nextRiderId = UUID.randomUUID();
        RiderOffer offer = new RiderOffer(order, rider(riderUserId));
        Rider nextRider = eligibleRider(nextRiderId, Instant.now(), true);
        ReflectionTestUtils.setField(
                offer, "expiresAt", Instant.now().minusSeconds(1));
        when(offerRepository.findExpiredOfferIds(any()))
                .thenReturn(List.of(offerId));
        when(offerRepository.findById(offerId)).thenReturn(Optional.of(offer));
        when(offerRepository.findWithLockById(offerId)).thenReturn(Optional.of(offer));
        when(locationStore.findNearby(any(), any(), eq(10.0)))
                .thenReturn(List.of(nextRiderId));
        when(riderRepository.findWithLockById(nextRiderId))
                .thenReturn(Optional.of(nextRider));
        when(locationStore.findLocation(nextRiderId)).thenReturn(Optional.of(
                location(Instant.now())));

        offerService.expireOffers();

        assertEquals("EXPIRED", offer.getStatus());
        verify(offerRepository).save(argThat(nextOffer ->
                nextOffer.getRider().getId().equals(nextRiderId)));
        verify(retryService, never()).retryWhenNoRiderIsAvailable(orderId);
    }

    private Rider rider(UUID userId) {
        return eligibleRider(riderId, Instant.now(), true, userId);
    }

    private Rider eligibleRider(UUID id, Instant lastSeen, boolean capacity) {
        return eligibleRider(id, lastSeen, capacity, UUID.randomUUID());
    }

    private Rider eligibleRider(UUID id,
                                Instant lastSeen,
                                boolean capacity,
                                UUID userId) {
        User user = mock(User.class);
        when(user.getId()).thenReturn(userId);
        Rider rider = mock(Rider.class);
        when(rider.getId()).thenReturn(id);
        when(rider.getUser()).thenReturn(user);
        when(rider.getAvailability()).thenReturn(RiderAvailability.ONLINE);
        when(rider.getLastSeenAt()).thenReturn(lastSeen);
        when(rider.hasCapacity()).thenReturn(capacity);
        return rider;
    }

    private Authentication authentication(UUID userId) {
        Authentication authentication = mock(Authentication.class);
        when(authentication.getPrincipal()).thenReturn(
                new AuthenticatedUser(userId, "rider@example.com", Role.RIDER));
        return authentication;
    }

    private RiderLocation location(Instant lastUpdatedAt) {
        return new RiderLocation(
                new BigDecimal("17.38"),
                new BigDecimal("78.48"),
                lastUpdatedAt);
    }
}
