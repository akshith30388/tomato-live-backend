package com.tomato.live.rider.service;

import com.tomato.live.auth.security.AuthenticatedUser;
import com.tomato.live.common.enums.Role;
import com.tomato.live.common.enums.RiderAvailability;
import com.tomato.live.common.exception.BusinessException;
import com.tomato.live.order.entity.Order;
import com.tomato.live.order.repository.OrderRepository;
import com.tomato.live.rider.dto.RiderOfferResponse;
import com.tomato.live.rider.dto.RiderOffersResponse;
import com.tomato.live.rider.entity.Rider;
import com.tomato.live.rider.entity.RiderOffer;
import com.tomato.live.rider.repository.RiderOfferRepository;
import com.tomato.live.rider.repository.RiderRepository;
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

    public RiderOfferService(RiderOfferRepository offerRepository,
                             RiderRepository riderRepository,
                             OrderRepository orderRepository,
                             RiderLocationStore locationStore) {
        this.offerRepository = offerRepository;
        this.riderRepository = riderRepository;
        this.orderRepository = orderRepository;
        this.locationStore = locationStore;
    }

    @Transactional
    public void assignNext(UUID orderId) {
        Order order = orderRepository.findWithLockById(orderId)
                .orElseThrow();
        if (order.getAssignedRiderId() != null) {
            return;
        }
        var riderIds = locationStore.findNearby(
                order.getRestaurant().getLatitude(),
                order.getRestaurant().getLongitude(),
                10);
        for (UUID riderId : riderIds) {
            Rider rider = riderRepository.findWithLockById(riderId).orElse(null);
            if (rider == null
                    || rider.getAvailability() != RiderAvailability.ONLINE
                    || !rider.hasCapacity()
                    || offerRepository.existsByOrder_IdAndRider_Id(
                            orderId, riderId)) {
                continue;
            }
            offerRepository.save(new RiderOffer(order, rider));
            return;
        }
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
        var offers = offerRepository.findByRider_IdAndStatus(riderId, "OFFERED")
                .stream()
                .filter(offer -> offer.getExpiresAt().isAfter(Instant.now()))
                .map(offer -> new RiderOfferResponse(
                        offer.getId(), offer.getOrder().getId()))
                .toList();
        return new RiderOffersResponse(offers);
    }

    @Transactional
    public void accept(UUID offerId, Authentication authentication) {
        AuthenticatedUser principal = requireRider(authentication);
        RiderOffer offer = offerRepository.findWithLockById(offerId)
                .orElseThrow(() -> new BusinessException(
                        HttpStatus.NOT_FOUND, "NOT_FOUND", "Offer not found"));
        if (!offer.getRider().getUser().getId().equals(principal.getId())) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "You cannot accept another rider's offer");
        }
        if (!"OFFERED".equals(offer.getStatus())) {
            throw new BusinessException(
                    HttpStatus.CONFLICT, "CONFLICT", "Offer is not active");
        }
        if (offer.getExpiresAt().isBefore(Instant.now())) {
            offer.expire();
            throw new BusinessException(
                    HttpStatus.CONFLICT, "CONFLICT", "Offer has expired");
        }
        if (!offer.getRider().hasCapacity()) {
            throw new BusinessException(
                    HttpStatus.CONFLICT, "CONFLICT", "Rider capacity reached");
        }
        if (offer.getOrder().getAssignedRiderId() != null) {
            throw new BusinessException(
                    HttpStatus.CONFLICT, "CONFLICT",
                    "Order already has an assigned rider");
        }
        Order lockedOrder = orderRepository.findWithLockById(
                offer.getOrder().getId())
                .orElseThrow();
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
        orderRepository.save(lockedOrder);
    }

    @Transactional
    public void reject(UUID offerId, Authentication authentication) {
        AuthenticatedUser principal = requireRider(authentication);
        RiderOffer offer = offerRepository.findWithLockById(offerId)
                .orElseThrow(() -> new BusinessException(
                        HttpStatus.NOT_FOUND, "NOT_FOUND", "Offer not found"));
        if (!offer.getRider().getUser().getId().equals(principal.getId())) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "You cannot reject another rider's offer");
        }
        if (!"OFFERED".equals(offer.getStatus())) {
            throw new BusinessException(
                    HttpStatus.CONFLICT, "CONFLICT", "Offer is not active");
        }
        offer.reject();
        offerRepository.save(offer);
        assignNext(offer.getOrder().getId());
    }

    @Scheduled(fixedDelay = 10000)
    @Transactional
    public void expireOffers() {
        riderRepository.findAll();
        offerRepository.findAll().stream()
                .filter(offer -> "OFFERED".equals(offer.getStatus()))
                .filter(offer -> offer.getExpiresAt().isBefore(Instant.now()))
                .forEach(offer -> {
                    offer.expire();
                    assignNext(offer.getOrder().getId());
                });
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
