package com.tomato.live.common.util;

import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;

import java.time.Instant;

public class InstantAuditListener {

    @PrePersist
    public void prePersist(AuditedEntity entity) {
        Instant now = Instant.now();
        if (entity.getCreatedAt() == null) {
            entity.setCreatedAt(now);
        }
        entity.setUpdatedAt(now);
    }

    @PreUpdate
    public void preUpdate(AuditedEntity entity) {
        entity.setUpdatedAt(Instant.now());
    }
}
