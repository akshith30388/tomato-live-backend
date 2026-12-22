ALTER TABLE riders
    ADD CONSTRAINT riders_capacity_active_check
        CHECK (active_delivery_count <= capacity);

CREATE UNIQUE INDEX uk_rider_offers_accepted_order
    ON rider_offers(order_id)
    WHERE status = 'ACCEPTED';
