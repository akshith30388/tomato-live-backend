package com.tomato.live.rider;

import com.tomato.live.auth.security.AuthenticatedUser;
import com.tomato.live.common.enums.Role;
import com.tomato.live.common.exception.BusinessException;
import com.tomato.live.order.service.OrderTrackingEventService;
import com.tomato.live.rider.dto.RiderLocationRequest;
import com.tomato.live.rider.entity.Rider;
import com.tomato.live.rider.repository.RiderRepository;
import com.tomato.live.rider.service.RiderLocation;
import com.tomato.live.rider.service.RiderLocationStore;
import com.tomato.live.rider.service.RiderService;
import com.tomato.live.user.repository.UserRepository;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RiderLocationIngestionTest {
    @Test
    void validatesGpsCoordinateBounds() {
        var validator = Validation.buildDefaultValidatorFactory().getValidator();
        assertTrue(validator.validate(new RiderLocationRequest(
                new BigDecimal("90"), new BigDecimal("180"))).isEmpty());
        assertFalse(validator.validate(new RiderLocationRequest(
                new BigDecimal("90.0001"), BigDecimal.ZERO)).isEmpty());
        assertFalse(validator.validate(new RiderLocationRequest(
                BigDecimal.ZERO, new BigDecimal("-180.0001"))).isEmpty());
    }

    @Test
    void storesLocationInRedisWithoutSavingRiderForEachPing() {
        UUID userId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        Rider rider = mock(Rider.class);
        RiderRepository riderRepository = mock(RiderRepository.class);
        RiderLocationStore locationStore = mock(RiderLocationStore.class);
        OrderTrackingEventService eventService =
                mock(OrderTrackingEventService.class);
        Instant updatedAt = Instant.now();
        when(rider.getId()).thenReturn(riderId);
        when(riderRepository.findByUserId(userId)).thenReturn(Optional.of(rider));
        when(locationStore.recordLocation(riderId,
                new BigDecimal("17.385"), new BigDecimal("78.486")))
                .thenReturn(updatedAt);
        RiderService riderService = new RiderService(
                riderRepository, mock(UserRepository.class),
                locationStore, eventService);

        var response = riderService.updateLocation(
                new RiderLocationRequest(
                        new BigDecimal("17.385"),
                        new BigDecimal("78.486")),
                authentication(userId));

        assertEquals(updatedAt, response.lastSeenAt());
        verify(locationStore).recordLocation(
                riderId, new BigDecimal("17.385"), new BigDecimal("78.486"));
        verify(riderRepository, never()).save(any(Rider.class));
        verify(eventService).riderLocationChanged(
                riderId, new RiderLocation(
                        new BigDecimal("17.385"),
                        new BigDecimal("78.486"),
                        updatedAt));
    }

    @Test
    void rejectsNonRiderLocationUpdatesBeforeAccessingRedis() {
        RiderLocationStore locationStore = mock(RiderLocationStore.class);
        RiderRepository riderRepository = mock(RiderRepository.class);
        RiderService riderService = new RiderService(
                        riderRepository,
                        mock(UserRepository.class),
                        locationStore,
                        mock(OrderTrackingEventService.class));

        assertThrows(BusinessException.class, () -> riderService.updateLocation(
                        new RiderLocationRequest(BigDecimal.ZERO, BigDecimal.ZERO),
                        authentication(UUID.randomUUID(), Role.CUSTOMER)));

        verify(riderRepository, never()).findByUserId(any());
        verify(locationStore, never()).recordLocation(any(), any(), any());
    }

    private Authentication authentication(UUID userId) {
        return authentication(userId, Role.RIDER);
    }

    private Authentication authentication(UUID userId, Role role) {
        Authentication authentication = mock(Authentication.class);
        when(authentication.getPrincipal()).thenReturn(new AuthenticatedUser(
                        userId, "rider@example.com", role));
        return authentication;
    }
}
