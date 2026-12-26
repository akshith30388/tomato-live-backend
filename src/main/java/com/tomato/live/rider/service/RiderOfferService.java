package com.tomato.live.rider.service;

import com.tomato.live.auth.security.AuthenticatedUser;
import com.tomato.live.common.enums.Role;
import com.tomato.live.common.enums.RiderAvailability;
import com.tomato.live.common.exception.BusinessException;
import com.tomato.live.common.enums.OrderStatus;
import com.tomato.live.common.enums.PaymentStatus;
import com.tomato.live.dispatch.service.DispatchOutboxRetryService;
import com.tomato.live.order.entity.Order;
import com.tomato.live.order.repository.OrderRepository;
import com.tomato.live.order.service.OrderTrackingEventService;
import com.tomato.live.rider.dto.RiderOfferResponse;
import com.tomato.live.rider.dto.RiderOffersResponse;
import com.tomato.live.rider.entity.Rider;
import com.tomato.live.rider.entity.RiderOffer;
import com.tomato.live.rider.repository.RiderOfferRepository;
import com.tomato.live.rider.repository.RiderRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class RiderOfferService {
    private final RiderOfferRepository offerRepository;
    private final RiderRepository riderRepository;
    private final OrderRepository orderRepository;
    private final RiderLocationStore locationStore;
    private final DispatchOutboxRetryService dispatchOutboxRetryService;
    private final OrderTrackingEventService trackingEventService;
    private final double dispatchRadiusKm;

    public RiderOfferService(RiderOfferRepository offerRepository,
                             RiderRepository riderRepository,
                             OrderRepository orderRepository,
                             RiderLocationStore locationStore,
                             DispatchOutboxRetryService dispatchOutboxRetryService,
                             OrderTrackingEventService trackingEventService,
                             @Value("${app.dispatch.radius-km:10}")
                             double dispatchRadiusKm) {
        this.offerRepository = offerRepository;
        this.riderRepository = riderRepository;
        this.orderRepository = orderRepository;
        this.locationStore = locationStore;
        this.dispatchOutboxRetryService = dispatchOutboxRetryService;
        this.trackingEventService = trackingEventService;
        if (dispatchRadiusKm <= 0) {
            throw new IllegalArgumentException(
                    "Dispatch radius must be greater than zero");
        }
        this.dispatchRadiusKm = dispatchRadiusKm;
    }

    @Transactional
    public DispatchAssignmentResult assignNext(UUID orderId) {
        Order order = orderRepository.findWithLockById(orderId)
                .orElseThrow();
        if (order.getAssignedRiderId() != null) {
            return DispatchAssignmentResult.ALREADY_ASSIGNED;
        }
        if (order.getStatus() != OrderStatus.READY) {
            return DispatchAssignmentResult.NOT_DISPATCHABLE;
        }
        if (order.getPaymentStatus() != PaymentStatus.PAID) {
            return DispatchAssignmentResult.PAYMENT_NOT_CONFIRMED;
        }
        Instant now = Instant.now();
        offerRepository.expireExpiredByOrder(orderId, now);
        if (offerRepository.existsByOrder_IdAndStatusAndExpiresAtAfter(
                orderId, "OFFERED", now)) {
            return DispatchAssignmentResult.ACTIVE_OFFER_EXISTS;
        }
        var riderIds = locationStore.findNearby(
                order.getRestaurant().getLatitude(),
                order.getRestaurant().getLongitude(),
                dispatchRadiusKm);
        Instant staleCutoff = now.minusSeconds(60);
        for (UUID riderId : riderIds) {
            Rider rider = riderRepository.findWithLockById(riderId).orElse(null);
            var location = locationStore.findLocation(riderId).orElse(null);
            if (rider == null
                    || rider.getAvailability() != RiderAvailability.ONLINE
                    || location == null
                    || !location.lastUpdatedAt().isAfter(staleCutoff)
                    || !rider.hasCapacity()
                    || offerRepository.existsByOrder_IdAndRider_Id(
                            orderId, riderId)) {
                continue;
            }
            offerRepository.save(new RiderOffer(order, rider));
            return DispatchAssignmentResult.ASSIGNED;
        }
        dispatchOutboxRetryService.retryWhenNoRiderIsAvailable(orderId);
        return DispatchAssignmentResult.NO_ELIGIBLE_RIDERS;
    }

    @Transactional(readOnly = true)
    public RiderOffersResponse getOffers(UUID riderId,
                                         Authentication authentication) {
        AuthenticatedUser principal = requireRider(authentication);
        Rider rider = riderRepository.findById(riderId)
                .orElseThrow(() -> new BusinessException(
                        HttpStatus.NOT_FOUND, "NOT_FOUND", "Rider not found"));
        if (!rider.getUser().getId().equals(principal.getId())) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "You cannot view another rider's offers");
        }
        var offers = offerRepository.findByRider_IdAndStatusAndExpiresAtAfter(
                        riderId, "OFFERED", Instant.now())
                .stream()
                .map(offer -> new RiderOfferResponse(
                        offer.getId(), offer.getOrder().getId()))
                .toList();
        return new RiderOffersResponse(offers);
    }

    @Transactional(noRollbackFor = OfferExpiredException.class)
    public void accept(UUID offerId, Authentication authentication) {
        AuthenticatedUser principal = requireRider(authentication);
        RiderOffer offerReference = offerRepository.findById(offerId)
                .orElseThrow(() -> new BusinessException(
                        HttpStatus.NOT_FOUND, "NOT_FOUND", "Offer not found"));
        if (!offerReference.getRider().getUser().getId().equals(principal.getId())) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "You cannot accept another rider's offer");
        }
        UUID orderId = offerReference.getOrder().getId();
        Order lockedOrder = orderRepository.findWithLockById(orderId)
                .orElseThrow();
        RiderOffer offer = offerRepository.findWithLockById(offerId)
                .orElseThrow();
        if (!offer.getRider().getUser().getId().equals(principal.getId())) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "You cannot accept another rider's offer");
        }
        if (!"OFFERED".equals(offer.getStatus())) {
            throw new BusinessException(
                    HttpStatus.CONFLICT, "CONFLICT", "Offer is not active");
        }
        if (!offer.getExpiresAt().isAfter(Instant.now())) {
            offer.expire();
            dispatchOutboxRetryService.retryAfterOfferEnded(orderId);
            throw new OfferExpiredException();
        }
        Rider lockedRider = riderRepository.findWithLockById(
                offer.getRider().getId())
                .orElseThrow();
        if (lockedOrder.getAssignedRiderId() != null
                || !lockedRider.hasCapacity()) {
            throw new BusinessException(
                    HttpStatus.CONFLICT, "CONFLICT",
                    "Order or rider capacity changed before acceptance");
        }
        offer.accept();
        lockedRider.incrementActiveDeliveries();
        riderRepository.save(lockedRider);
        lockedOrder.setAssignedRiderId(lockedRider.getId());
        Order assignedOrder = orderRepository.save(lockedOrder);
        trackingEventService.orderChanged(
                assignedOrder.getId(),
                assignedOrder.getStatus(),
                assignedOrder.getAssignedRiderId());
    }

    @Transactional(noRollbackFor = OfferExpiredException.class)
    public void reject(UUID offerId, Authentication authentication) {
        AuthenticatedUser principal = requireRider(authentication);
        RiderOffer offerReference = offerRepository.findById(offerId)
                .orElseThrow(() -> new BusinessException(
                        HttpStatus.NOT_FOUND, "NOT_FOUND", "Offer not found"));
        if (!offerReference.getRider().getUser().getId().equals(principal.getId())) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "You cannot reject another rider's offer");
        }
        UUID orderId = offerReference.getOrder().getId();
        orderRepository.findWithLockById(orderId).orElseThrow();
        RiderOffer offer = offerRepository.findWithLockById(offerId)
                .orElseThrow();
        if (!offer.getRider().getUser().getId().equals(principal.getId())) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "You cannot reject another rider's offer");
        }
        if (!"OFFERED".equals(offer.getStatus())) {
            throw new BusinessException(
                    HttpStatus.CONFLICT, "CONFLICT", "Offer is not active");
        }
        if (!offer.getExpiresAt().isAfter(Instant.now())) {
            offer.expire();
            dispatchOutboxRetryService.retryAfterOfferEnded(orderId);
            throw new OfferExpiredException();
        }
        offer.reject();
        offerRepository.save(offer);
        dispatchOutboxRetryService.retryAfterOfferEnded(orderId);
    }

    @Scheduled(fixedDelay = 1000)
    @Transactional
    public void expireOffers() {
        Instant now = Instant.now();
        for (UUID offerId : offerRepository.findExpiredOfferIds(now)) {
            RiderOffer offerReference = offerRepository.findById(offerId)
                    .orElse(null);
            if (offerReference == null) {
                continue;
            }
            UUID orderId = offerReference.getOrder().getId();
            orderRepository.findWithLockById(orderId).orElseThrow();
            RiderOffer offer = offerRepository.findWithLockById(offerId)
                    .orElse(null);
            if (offer != null
                    && "OFFERED".equals(offer.getStatus())
                    && !offer.getExpiresAt().isAfter(now)) {
                offer.expire();
                assignNext(orderId);
            }
        }
    }

    private AuthenticatedUser requireRider(Authentication authentication) {
        if (!(authentication.getPrincipal() instanceof AuthenticatedUser principal)
                || principal.getRole() != Role.RIDER) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN, "FORBIDDEN", "Rider role required");
        }
        return principal;
    }
}
