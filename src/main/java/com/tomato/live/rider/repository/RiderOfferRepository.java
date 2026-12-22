package com.tomato.live.rider.repository;

import com.tomato.live.rider.entity.RiderOffer;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import java.util.Optional;

public interface RiderOfferRepository extends JpaRepository<RiderOffer, UUID> {
    boolean existsByOrder_IdAndRider_Id(UUID orderId, UUID riderId);

    List<RiderOffer> findByRider_IdAndStatus(UUID riderId, String status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<RiderOffer> findWithLockById(UUID id);
}
