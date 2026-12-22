package com.tomato.live.rider.repository;

import com.tomato.live.rider.entity.Rider;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;

public interface RiderRepository extends JpaRepository<Rider, UUID> {
    Optional<Rider> findByUserId(UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Rider> findWithLockById(UUID id);
}
