WITH ranked_active_offers AS (
    SELECT id,
           ROW_NUMBER() OVER (
               PARTITION BY order_id
               ORDER BY created_at DESC, id DESC
           ) AS offer_rank
    FROM rider_offers
    WHERE status = 'OFFERED'
)
UPDATE rider_offers AS offer
SET status = 'EXPIRED',
    updated_at = NOW()
FROM ranked_active_offers AS ranked
WHERE offer.id = ranked.id
  AND ranked.offer_rank > 1;

CREATE UNIQUE INDEX uk_rider_offers_active_order
    ON rider_offers(order_id)
    WHERE status = 'OFFERED';

CREATE INDEX idx_dispatch_outbox_due
    ON dispatch_outbox(next_attempt_at, created_at)
    WHERE status IN ('PENDING', 'FAILED');
