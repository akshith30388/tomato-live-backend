package com.tomato.live.dispatch.entity;

import com.tomato.live.order.entity.Order;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.UuidGenerator;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "dispatch_outbox")
public class DispatchOutbox {
    @Id
    @UuidGenerator
    private UUID id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false, unique = true)
    private Order order;

    @Column(nullable = false, length = 4000)
    private String payload;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected DispatchOutbox() {
    }

    public DispatchOutbox(Order order, String payload) {
        this.order = order;
        this.payload = payload;
        this.status = "PENDING";
        this.attempts = 0;
        this.nextAttemptAt = Instant.now();
        this.createdAt = Instant.now();
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public Order getOrder() {
        return order;
    }

    public String getPayload() {
        return payload;
    }

    public String getStatus() {
        return status;
    }

    public int getAttempts() {
        return attempts;
    }

    public Instant getNextAttemptAt() {
        return nextAttemptAt;
    }

    public void published() {
        this.status = "PUBLISHED";
        this.publishedAt = Instant.now();
        this.updatedAt = Instant.now();
    }

    public void failed() {
        this.attempts++;
        this.status = "FAILED";
        this.nextAttemptAt = Instant.now().plusSeconds(
                Math.min(300, 10L * (1L << Math.min(attempts, 5))));
        this.updatedAt = Instant.now();
    }

    public void retryImmediately() {
        this.attempts++;
        this.status = "FAILED";
        this.nextAttemptAt = Instant.now();
        this.updatedAt = Instant.now();
    }

    public void makeDueNow() {
        this.status = "FAILED";
        this.nextAttemptAt = Instant.now();
        this.updatedAt = Instant.now();
    }
}
