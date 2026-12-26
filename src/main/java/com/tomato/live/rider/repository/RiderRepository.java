package com.tomato.live.rider.repository;

import com.tomato.live.rider.entity.Rider;
import com.tomato.live.common.enums.RiderAvailability;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

public interface RiderRepository extends JpaRepository<Rider, UUID> {
    Optional<Rider> findByUserId(UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Rider> findWithLockById(UUID id);

    @Modifying
    @Query("""
            UPDATE Rider rider
            SET rider.availability = :offline, rider.updatedAt = :now
            WHERE rider.availability = :online AND rider.id IN :riderIds
            """)
    int markOfflineByIds(
            @Param("online") RiderAvailability online,
            @Param("offline") RiderAvailability offline,
            @Param("now") Instant now,
            @Param("riderIds") Collection<UUID> riderIds);
}
