package com.tomato.live.rider.entity;

import com.tomato.live.order.entity.Order;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.UuidGenerator;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "rider_offers")
public class RiderOffer {
    @Id
    @UuidGenerator
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false)
    private Order order;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "rider_id", nullable = false)
    private Rider rider;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "accepted_at")
    private Instant acceptedAt;

    @Column(name = "rejected_at")
    private Instant rejectedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected RiderOffer() {
    }

    public RiderOffer(Order order, Rider rider) {
        this.order = order;
        this.rider = rider;
        this.status = "OFFERED";
        this.expiresAt = Instant.now().plusSeconds(30);
        this.createdAt = Instant.now();
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public Order getOrder() {
        return order;
    }

    public Rider getRider() {
        return rider;
    }

    public String getStatus() {
        return status;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public void accept() {
        this.status = "ACCEPTED";
        this.acceptedAt = Instant.now();
        this.updatedAt = Instant.now();
    }

    public void reject() {
        this.status = "REJECTED";
        this.rejectedAt = Instant.now();
        this.updatedAt = Instant.now();
    }

    public void expire() {
        this.status = "EXPIRED";
        this.updatedAt = Instant.now();
    }
}
