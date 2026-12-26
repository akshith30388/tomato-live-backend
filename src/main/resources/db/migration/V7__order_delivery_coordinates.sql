ALTER TABLE orders
    ADD COLUMN delivery_latitude NUMERIC(10,7),
    ADD COLUMN delivery_longitude NUMERIC(10,7);

ALTER TABLE orders
    ADD CONSTRAINT orders_delivery_coordinates_pair_check
        CHECK ((delivery_latitude IS NULL) = (delivery_longitude IS NULL)),
    ADD CONSTRAINT orders_delivery_latitude_check
        CHECK (delivery_latitude IS NULL OR delivery_latitude BETWEEN -90 AND 90),
    ADD CONSTRAINT orders_delivery_longitude_check
        CHECK (delivery_longitude IS NULL OR delivery_longitude BETWEEN -180 AND 180);
