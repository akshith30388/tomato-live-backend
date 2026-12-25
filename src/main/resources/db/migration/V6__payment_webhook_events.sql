CREATE TABLE payment_webhook_events (
    event_id VARCHAR(255) PRIMARY KEY,
    order_id UUID NOT NULL,
    amount NUMERIC(12,2) NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_payment_webhook_events_order
        FOREIGN KEY (order_id) REFERENCES orders(id),
    CONSTRAINT payment_webhook_events_amount_check CHECK (amount > 0)
);

CREATE INDEX idx_payment_webhook_events_order
    ON payment_webhook_events(order_id);
