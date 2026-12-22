package com.tomato.live.rider.entity;

import com.tomato.live.common.enums.RiderAvailability;
import com.tomato.live.common.util.AuditedEntity;
import com.tomato.live.user.entity.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.UuidGenerator;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "riders")
public class Rider implements AuditedEntity {
    @Id
    @UuidGenerator
    private UUID id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, unique = true)
    private User user;

    @Column(nullable = false)
    private int capacity;

    @Column(name = "active_delivery_count", nullable = false)
    private int activeDeliveryCount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private RiderAvailability availability;

    @Column(precision = 10, scale = 7)
    private BigDecimal latitude;

    @Column(precision = 10, scale = 7)
    private BigDecimal longitude;

    @Column(name = "last_seen_at")
    private Instant lastSeenAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Rider() {
    }

    public Rider(User user, int capacity) {
        this.user = user;
        this.capacity = capacity;
        this.activeDeliveryCount = 0;
        this.availability = RiderAvailability.OFFLINE;
        this.createdAt = Instant.now();
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public User getUser() {
        return user;
    }

    public int getCapacity() {
        return capacity;
    }

    public int getActiveDeliveryCount() {
        return activeDeliveryCount;
    }

    public RiderAvailability getAvailability() {
        return availability;
    }

    public Instant getLastSeenAt() {
        return lastSeenAt;
    }

    public BigDecimal getLatitude() {
        return latitude;
    }

    public BigDecimal getLongitude() {
        return longitude;
    }

    public void setAvailability(RiderAvailability availability) {
        this.availability = availability;
        this.updatedAt = Instant.now();
    }

    public void recordLocation(BigDecimal latitude, BigDecimal longitude) {
        this.latitude = latitude;
        this.longitude = longitude;
        this.lastSeenAt = Instant.now();
        this.updatedAt = Instant.now();
    }

    public boolean hasCapacity() {
        return activeDeliveryCount < capacity;
    }

    public void incrementActiveDeliveries() {
        this.activeDeliveryCount++;
        this.updatedAt = Instant.now();
    }

    public void decrementActiveDeliveries() {
        this.activeDeliveryCount = Math.max(0, this.activeDeliveryCount - 1);
        this.updatedAt = Instant.now();
    }

    @Override
    public Instant getCreatedAt() {
        return createdAt;
    }

    @Override
    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    @Override
    public Instant getUpdatedAt() {
        return updatedAt;
    }

    @Override
    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
