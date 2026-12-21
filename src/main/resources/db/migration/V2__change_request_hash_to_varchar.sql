ALTER TABLE orders
    ALTER COLUMN request_hash TYPE VARCHAR(64)
    USING BTRIM(request_hash);
