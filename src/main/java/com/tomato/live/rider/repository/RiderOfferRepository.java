package com.tomato.live.rider.repository;

import com.tomato.live.rider.entity.RiderOffer;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import java.util.Optional;
import java.time.Instant;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Modifying;

public interface RiderOfferRepository extends JpaRepository<RiderOffer, UUID> {
    boolean existsByOrder_IdAndRider_Id(UUID orderId, UUID riderId);

    boolean existsByOrder_IdAndStatusAndExpiresAtAfter(
            UUID orderId, String status, Instant cutoff);

    @Modifying
    @Query("""
            UPDATE RiderOffer offer
            SET offer.status = 'EXPIRED', offer.updatedAt = :cutoff
            WHERE offer.order.id = :orderId
              AND offer.status = 'OFFERED'
              AND offer.expiresAt <= :cutoff
            """)
    int expireExpiredByOrder(
            @Param("orderId") UUID orderId,
            @Param("cutoff") Instant cutoff);

    List<RiderOffer> findByRider_IdAndStatusAndExpiresAtAfter(
            UUID riderId, String status, Instant cutoff);

    @Query(value = """
            SELECT id
            FROM rider_offers
            WHERE status = 'OFFERED' AND expires_at <= :cutoff
            ORDER BY expires_at
            LIMIT 100
            """, nativeQuery = true)
    List<UUID> findExpiredOfferIds(@Param("cutoff") Instant cutoff);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<RiderOffer> findWithLockById(UUID id);
}
