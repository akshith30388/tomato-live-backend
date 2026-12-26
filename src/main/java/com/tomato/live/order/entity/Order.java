package com.tomato.live.order.entity;

import com.tomato.live.common.enums.OrderStatus;
import com.tomato.live.common.enums.PaymentStatus;
import com.tomato.live.common.util.AuditedEntity;
import com.tomato.live.restaurant.entity.Restaurant;
import com.tomato.live.user.entity.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.UuidGenerator;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "orders")
public class Order implements AuditedEntity {

    @Id
    @UuidGenerator
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "customer_id", nullable = false)
    private User customer;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "restaurant_id", nullable = false)
    private Restaurant restaurant;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private OrderStatus status;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal total;

    @Column(name = "idempotency_key", nullable = false, length = 255)
    private String idempotencyKey;

    @Column(name = "request_hash", nullable = false, length = 64)
    private String requestHash;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "accepted_at")
    private Instant acceptedAt;

    @Column(name = "ready_at")
    private Instant readyAt;

    @Column(name = "picked_up_at")
    private Instant pickedUpAt;

    @Column(name = "delivered_at")
    private Instant deliveredAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", nullable = false, length = 20)
    private PaymentStatus paymentStatus;

    @Column(name = "assigned_rider_id")
    private UUID assignedRiderId;

    @Column(name = "delivery_latitude", precision = 10, scale = 7)
    private BigDecimal deliveryLatitude;

    @Column(name = "delivery_longitude", precision = 10, scale = 7)
    private BigDecimal deliveryLongitude;

    protected Order() {
    }

    public Order(User customer, Restaurant restaurant, BigDecimal total,
                 String idempotencyKey, String requestHash) {
        this.customer = customer;
        this.restaurant = restaurant;
        this.status = OrderStatus.PLACED;
        this.total = total;
        this.idempotencyKey = idempotencyKey;
        this.requestHash = requestHash;
        this.createdAt = Instant.now();
        this.updatedAt = Instant.now();
        this.paymentStatus = PaymentStatus.PENDING;
    }

    public UUID getId() {
        return id;
    }

    public User getCustomer() {
        return customer;
    }

    public Restaurant getRestaurant() {
        return restaurant;
    }

    public OrderStatus getStatus() {
        return status;
    }

    public BigDecimal getTotal() {
        return total;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public Instant getAcceptedAt() {
        return acceptedAt;
    }

    public Instant getReadyAt() {
        return readyAt;
    }

    public Instant getPickedUpAt() {
        return pickedUpAt;
    }

    public Instant getDeliveredAt() {
        return deliveredAt;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }

    public PaymentStatus getPaymentStatus() {
        return paymentStatus;
    }

    public void markPaid(Instant timestamp) {
        this.paymentStatus = PaymentStatus.PAID;
        this.updatedAt = timestamp;
    }

    public void markPaymentFailed(Instant timestamp) {
        if (paymentStatus == PaymentStatus.PENDING
                || paymentStatus == PaymentStatus.FAILED) {
            this.paymentStatus = PaymentStatus.FAILED;
            this.updatedAt = timestamp;
        }
    }

    public UUID getAssignedRiderId() {
        return assignedRiderId;
    }

    public BigDecimal getDeliveryLatitude() {
        return deliveryLatitude;
    }

    public BigDecimal getDeliveryLongitude() {
        return deliveryLongitude;
    }

    public void transitionTo(OrderStatus status, Instant timestamp) {
        this.status = status;
        this.updatedAt = timestamp;
        switch (status) {
            case ACCEPTED -> this.acceptedAt = timestamp;
            case READY -> this.readyAt = timestamp;
            case PICKED_UP -> this.pickedUpAt = timestamp;
            case DELIVERED -> this.deliveredAt = timestamp;
            case CANCELLED -> this.cancelledAt = timestamp;
            default -> {
            }
        }
    }

    public void setAssignedRiderId(UUID assignedRiderId) {
        this.assignedRiderId = assignedRiderId;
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
