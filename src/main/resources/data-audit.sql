INSERT INTO restaurants (
    id, name, email, address, latitude, longitude, active, created_at, updated_at
) VALUES (
    'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
    'Audit Restaurant',
    'audit-restaurant@example.com',
    'Audit Address',
    17.3850000,
    78.4867000,
    TRUE,
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP
);

INSERT INTO restaurants (
    id, name, email, address, latitude, longitude, active, created_at, updated_at
) VALUES (
    'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb',
    'Inactive Audit Restaurant',
    'inactive-audit-restaurant@example.com',
    'Inactive Audit Address',
    17.3850000,
    78.4867000,
    FALSE,
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP
);
