package com.tomato.live.dispatch;

import com.tomato.live.dispatch.entity.DispatchOutbox;
import com.tomato.live.dispatch.repository.DispatchOutboxRepository;
import com.tomato.live.dispatch.service.DispatchOutboxRetryService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DispatchOutboxRetryServiceTest {
    @Test
    void noRiderOutcomePersistsRetryableOutboxState() {
        UUID orderId = UUID.randomUUID();
        DispatchOutbox outbox = new DispatchOutbox(null, "payload");
        outbox.published();
        DispatchOutboxRepository repository = mock(DispatchOutboxRepository.class);
        when(repository.findWithLockByOrder_Id(orderId))
                .thenReturn(Optional.of(outbox));

        new DispatchOutboxRetryService(repository)
                .retryWhenNoRiderIsAvailable(orderId);

        assertEquals("FAILED", outbox.getStatus());
        assertEquals(1, outbox.getAttempts());
        assertTrue(outbox.getNextAttemptAt().isAfter(Instant.now()));
    }
}
