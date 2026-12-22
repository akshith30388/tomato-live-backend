ALTER TABLE restaurants
    ADD COLUMN owner_id UUID;

ALTER TABLE restaurants
    ADD CONSTRAINT fk_restaurants_owner FOREIGN KEY (owner_id) REFERENCES users(id);

CREATE INDEX idx_restaurants_owner ON restaurants(owner_id);

CREATE TABLE menu_items (
    id UUID PRIMARY KEY,
    restaurant_id UUID NOT NULL,
    name VARCHAR(150) NOT NULL,
    description VARCHAR(1000),
    price NUMERIC(12,2) NOT NULL,
    available BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_menu_items_restaurant FOREIGN KEY (restaurant_id) REFERENCES restaurants(id),
    CONSTRAINT menu_items_price_check CHECK (price > 0)
);

CREATE INDEX idx_menu_items_restaurant_available ON menu_items(restaurant_id, available);

CREATE TABLE order_items (
    id UUID PRIMARY KEY,
    order_id UUID NOT NULL,
    menu_item_id UUID NOT NULL,
    item_name VARCHAR(150) NOT NULL,
    unit_price NUMERIC(12,2) NOT NULL,
    quantity INTEGER NOT NULL,
    line_total NUMERIC(12,2) NOT NULL,
    CONSTRAINT fk_order_items_order FOREIGN KEY (order_id) REFERENCES orders(id) ON DELETE CASCADE,
    CONSTRAINT fk_order_items_menu_item FOREIGN KEY (menu_item_id) REFERENCES menu_items(id),
    CONSTRAINT order_items_quantity_check CHECK (quantity > 0),
    CONSTRAINT order_items_price_check CHECK (unit_price > 0),
    CONSTRAINT order_items_line_total_check CHECK (line_total > 0)
);

CREATE INDEX idx_order_items_order ON order_items(order_id);

ALTER TABLE orders
    ADD COLUMN accepted_at TIMESTAMPTZ,
    ADD COLUMN ready_at TIMESTAMPTZ,
    ADD COLUMN picked_up_at TIMESTAMPTZ,
    ADD COLUMN delivered_at TIMESTAMPTZ,
    ADD COLUMN cancelled_at TIMESTAMPTZ,
    ADD COLUMN payment_status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    ADD COLUMN assigned_rider_id UUID;

ALTER TABLE orders
    ADD CONSTRAINT orders_payment_status_check
        CHECK (payment_status IN ('PENDING', 'PAID', 'FAILED', 'REFUNDED'));

ALTER TABLE orders
    DROP CONSTRAINT IF EXISTS orders_status_check;

ALTER TABLE orders
    ADD CONSTRAINT orders_status_check
        CHECK (status IN ('PLACED', 'ACCEPTED', 'READY', 'PICKED_UP',
                          'DELIVERED', 'CANCELLED'));

CREATE TABLE riders (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL,
    capacity INTEGER NOT NULL,
    active_delivery_count INTEGER NOT NULL DEFAULT 0,
    availability VARCHAR(20) NOT NULL DEFAULT 'OFFLINE',
    latitude NUMERIC(10,7),
    longitude NUMERIC(10,7),
    last_seen_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_riders_user FOREIGN KEY (user_id) REFERENCES users(id),
    CONSTRAINT uk_riders_user UNIQUE (user_id),
    CONSTRAINT riders_capacity_check CHECK (capacity >= 1),
    CONSTRAINT riders_active_count_check CHECK (active_delivery_count >= 0),
    CONSTRAINT riders_availability_check CHECK (availability IN ('ONLINE', 'OFFLINE'))
);

CREATE TABLE rider_offers (
    id UUID PRIMARY KEY,
    order_id UUID NOT NULL,
    rider_id UUID NOT NULL,
    status VARCHAR(20) NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    accepted_at TIMESTAMPTZ,
    rejected_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_rider_offers_order FOREIGN KEY (order_id) REFERENCES orders(id),
    CONSTRAINT fk_rider_offers_rider FOREIGN KEY (rider_id) REFERENCES riders(id),
    CONSTRAINT rider_offers_status_check
        CHECK (status IN ('OFFERED', 'ACCEPTED', 'REJECTED', 'EXPIRED')),
    CONSTRAINT uk_rider_offer_order_rider UNIQUE (order_id, rider_id)
);

CREATE INDEX idx_rider_offers_rider_status ON rider_offers(rider_id, status);
CREATE INDEX idx_rider_offers_expiry ON rider_offers(status, expires_at);

ALTER TABLE orders
    ADD CONSTRAINT fk_orders_assigned_rider
        FOREIGN KEY (assigned_rider_id) REFERENCES riders(id);

CREATE TABLE dispatch_outbox (
    id UUID PRIMARY KEY,
    order_id UUID NOT NULL,
    payload VARCHAR(4000) NOT NULL,
    status VARCHAR(20) NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    published_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_dispatch_outbox_order FOREIGN KEY (order_id) REFERENCES orders(id),
    CONSTRAINT uk_dispatch_outbox_order UNIQUE (order_id),
    CONSTRAINT dispatch_outbox_status_check
        CHECK (status IN ('PENDING', 'PUBLISHED', 'FAILED'))
);
