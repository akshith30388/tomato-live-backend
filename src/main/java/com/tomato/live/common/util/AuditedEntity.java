package com.tomato.live.common.util;

import java.time.Instant;

public interface AuditedEntity {
    Instant getCreatedAt();

    void setCreatedAt(Instant createdAt);

    Instant getUpdatedAt();

    void setUpdatedAt(Instant updatedAt);
}
