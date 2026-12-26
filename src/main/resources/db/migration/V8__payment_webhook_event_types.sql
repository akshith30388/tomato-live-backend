ALTER TABLE payment_webhook_events
    ADD COLUMN event_type VARCHAR(100) NOT NULL
        DEFAULT 'payment.succeeded';

ALTER TABLE payment_webhook_events
    ALTER COLUMN event_type DROP DEFAULT;

ALTER TABLE payment_webhook_events
    ADD CONSTRAINT payment_webhook_events_type_check
        CHECK (event_type IN ('payment.succeeded', 'payment.failed'));
