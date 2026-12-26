package com.tomato.live.payment.service;

import com.tomato.live.common.enums.OrderStatus;
import com.tomato.live.common.enums.PaymentStatus;
import com.tomato.live.common.exception.BusinessException;
import com.tomato.live.dispatch.entity.DispatchOutbox;
import com.tomato.live.dispatch.repository.DispatchOutboxRepository;
import com.tomato.live.order.entity.Order;
import com.tomato.live.order.repository.OrderRepository;
import com.tomato.live.payment.dto.PaymentWebhookPayload;
import com.tomato.live.payment.dto.PaymentWebhookResponse;
import com.tomato.live.payment.repository.PaymentWebhookEventRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Service
public class PaymentWebhookService {
    private static final String SUCCEEDED_EVENT = "payment.succeeded";
    private static final String FAILED_EVENT = "payment.failed";

    private final OrderRepository orderRepository;
    private final PaymentWebhookEventRepository eventRepository;
    private final DispatchOutboxRepository outboxRepository;

    public PaymentWebhookService(OrderRepository orderRepository,
                                 PaymentWebhookEventRepository eventRepository,
                                 DispatchOutboxRepository outboxRepository) {
        this.orderRepository = orderRepository;
        this.eventRepository = eventRepository;
        this.outboxRepository = outboxRepository;
    }

    @Transactional
    public PaymentWebhookResponse process(PaymentWebhookPayload payload) {
        if (!SUCCEEDED_EVENT.equals(payload.type())
                && !FAILED_EVENT.equals(payload.type())) {
            return new PaymentWebhookResponse("ignored");
        }
        validatePaymentPayload(payload);

        var existingEvent = eventRepository.findById(payload.eventId());
        if (existingEvent.isPresent()) {
            verifyDuplicateMatches(existingEvent.get().getOrderId(),
                    existingEvent.get().getEventType(),
                    existingEvent.get().getAmount(), payload);
            return new PaymentWebhookResponse("duplicate");
        }

        Order order = orderRepository.findWithLockById(payload.orderId())
                .orElseThrow(() -> new BusinessException(
                        HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND",
                        "Payment webhook references an unknown order"));
        if (payload.amount().compareTo(order.getTotal()) != 0) {
            throw new BusinessException(
                    HttpStatus.CONFLICT, "PAYMENT_AMOUNT_MISMATCH",
                    "Payment amount does not match the order total");
        }
        if (SUCCEEDED_EVENT.equals(payload.type())
                && (order.getStatus() == OrderStatus.CANCELLED
                || order.getPaymentStatus() == PaymentStatus.REFUNDED)) {
            throw new BusinessException(
                    HttpStatus.CONFLICT, "ORDER_NOT_PAYABLE",
                    "The order cannot be marked as paid");
        }

        int inserted = eventRepository.insertIfAbsent(
                payload.eventId(), payload.orderId(), payload.type(),
                payload.amount(),
                Instant.now());
        if (inserted == 0) {
            var conflictingEvent = eventRepository.findById(payload.eventId())
                    .orElseThrow(() -> new IllegalStateException(
                            "Payment event conflict was not visible"));
            verifyDuplicateMatches(conflictingEvent.getOrderId(),
                    conflictingEvent.getEventType(),
                    conflictingEvent.getAmount(), payload);
            return new PaymentWebhookResponse("duplicate");
        }

        if (FAILED_EVENT.equals(payload.type())) {
            if (order.getPaymentStatus() == PaymentStatus.PAID
                    || order.getPaymentStatus() == PaymentStatus.REFUNDED) {
                return new PaymentWebhookResponse("ignored");
            }
            order.markPaymentFailed(Instant.now());
            return new PaymentWebhookResponse("processed");
        }

        order.markPaid(Instant.now());
        if (order.getStatus() == OrderStatus.READY) {
            ensureDispatchOutbox(order);
        }
        return new PaymentWebhookResponse("processed");
    }

    private void validatePaymentPayload(PaymentWebhookPayload payload) {
        if (payload.orderId() == null || payload.amount() == null
                || payload.amount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST, "INVALID_PAYMENT_EVENT",
                    "A payment event requires an order ID and positive amount");
        }
    }

    private void verifyDuplicateMatches(UUID storedOrderId,
                                        String storedEventType,
                                        BigDecimal storedAmount,
                                        PaymentWebhookPayload payload) {
        if (!storedOrderId.equals(payload.orderId())
                || !storedEventType.equals(payload.type())
                || storedAmount.compareTo(payload.amount()) != 0) {
            throw new BusinessException(
                    HttpStatus.CONFLICT, "PAYMENT_EVENT_ID_CONFLICT",
                    "Payment event ID was reused with different payment data");
        }
    }

    private void ensureDispatchOutbox(Order order) {
        var outbox = outboxRepository.findWithLockByOrder_Id(order.getId());
        if (outbox.isEmpty()) {
            outboxRepository.save(new DispatchOutbox(
                    order,
                    order.getId().toString()
                            + "|" + order.getRestaurant().getId()
                            + "|" + order.getRestaurant().getLatitude()
                            + "|" + order.getRestaurant().getLongitude()));
        } else if (order.getAssignedRiderId() == null) {
            outbox.get().makeDueNow();
        }
    }
}
