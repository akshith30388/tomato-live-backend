package com.tomato.live.dispatch.service;

import com.tomato.live.dispatch.repository.DispatchOutboxRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class DispatchOutboxRetryService {
    private static final Logger logger =
            LoggerFactory.getLogger(DispatchOutboxRetryService.class);

    private final DispatchOutboxRepository outboxRepository;

    public DispatchOutboxRetryService(DispatchOutboxRepository outboxRepository) {
        this.outboxRepository = outboxRepository;
    }

    @Transactional
    public void retryWhenNoRiderIsAvailable(UUID orderId) {
        var outbox = outboxRepository.findWithLockByOrder_Id(orderId);
        if (outbox.isEmpty()) {
            logger.warn("Cannot schedule dispatch retry because order {} has no outbox row",
                    orderId);
            return;
        }
        if ("PUBLISHED".equals(outbox.get().getStatus())) {
            outbox.get().failed();
            logger.info("Scheduled dispatch retry for order {} after no eligible riders",
                    orderId);
        }
    }

    @Transactional
    public void retryAfterTransientFailure(UUID orderId, RuntimeException failure) {
        var outbox = outboxRepository.findWithLockByOrder_Id(orderId)
                .orElseThrow(() -> new IllegalStateException(
                        "Cannot schedule dispatch retry because order "
                                + orderId + " has no outbox row",
                        failure));
        if ("FAILED".equals(outbox.getStatus())) {
            logger.debug("Dispatch retry is already scheduled for order {}", orderId);
            return;
        }
        if (!"PENDING".equals(outbox.getStatus())
                && !"PUBLISHED".equals(outbox.getStatus())) {
            throw new IllegalStateException(
                    "Cannot retry dispatch for order " + orderId
                            + " from outbox status " + outbox.getStatus(),
                    failure);
        }
        outbox.failed();
        logger.info("Scheduled dispatch retry for order {} after transient processing failure",
                orderId);
    }

    @Transactional
    public void retryAfterOfferEnded(UUID orderId) {
        var outbox = outboxRepository.findWithLockByOrder_Id(orderId)
                .orElseThrow(() -> new IllegalStateException(
                        "Cannot schedule dispatch retry because order "
                                + orderId + " has no outbox row"));
        outbox.retryImmediately();
        logger.info("Scheduled immediate dispatch retry for order {} after offer ended",
                orderId);
    }
}
