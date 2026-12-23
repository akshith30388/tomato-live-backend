package com.tomato.live.rider.repository;

import com.tomato.live.rider.entity.Rider;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import com.tomato.live.common.enums.RiderAvailability;

public interface RiderRepository extends JpaRepository<Rider, UUID> {
    Optional<Rider> findByUserId(UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Rider> findWithLockById(UUID id);

    @Modifying
    @Query("""
            UPDATE Rider rider
            SET rider.availability = :offline, rider.updatedAt = :now
            WHERE rider.availability = :online
              AND (rider.lastSeenAt IS NULL OR rider.lastSeenAt <= :cutoff)
            """)
    int markStaleOffline(
            @Param("online") RiderAvailability online,
            @Param("offline") RiderAvailability offline,
            @Param("cutoff") Instant cutoff,
            @Param("now") Instant now);
}
