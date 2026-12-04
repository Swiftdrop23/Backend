-- Member 10: demo accounts for the lecture demo, one per role. Password for all: SwiftDrop@2026
-- Merchants sign in with their own merchant registration once an admin approves them.
-- Accounts that already exist (same email) are left unchanged.
-- Change or disable these accounts before any real deployment.

INSERT INTO users (email, full_name, phone, password_hash, role, status)
SELECT v.email, v.full_name, v.phone, v.password_hash, v.role, 'ACTIVE'
FROM (VALUES
    ('customer@swiftdrop.test',   'Demo Customer',   '0771234567',
     '$2a$12$U5xj5jMUjY9RFpAAif6mGequOiOd0C4ac4Q/edIuok8Ttfkf1M70S', 'CUSTOMER'),
    ('courier@swiftdrop.test',    'Demo Courier',    '0772345678',
     '$2a$12$W7MHtFSnkoPCIudlUqcYneFGTiE3iF1QflM6uQVLwWbuCnb9PCCSm', 'COURIER'),
    ('dispatcher@swiftdrop.test', 'Demo Dispatcher', '0773456789',
     '$2a$12$efxffSb6JsHvj1M.eXU/3etXd0DMB66faHiTWj379QHztp/oTnmaS', 'DISPATCHER'),
    ('admin@swiftdrop.test',      'Demo Admin',      '0774567890',
     '$2a$12$KYkt.m83ejA8fg4QilaPCug/OrIug3YJc7T/JL.uHLZWHwEcvak16', 'ADMIN')
) AS v(email, full_name, phone, password_hash, role)
WHERE NOT EXISTS (SELECT 1 FROM users u WHERE lower(u.email) = lower(v.email));

INSERT INTO user_addresses (user_id, label, address, city, is_default)
SELECT u.id, a.label, a.address, a.city, a.is_default
FROM users u
CROSS JOIN (VALUES
    ('Home',   '12 Galle Road, Colombo 03', 'Colombo', TRUE),
    ('Office', '45 Kandy Road, Kadawatha',  'Gampaha', FALSE)
) AS a(label, address, city, is_default)
WHERE lower(u.email) = 'customer@swiftdrop.test'
  AND NOT EXISTS (SELECT 1 FROM user_addresses x WHERE x.user_id = u.id);
