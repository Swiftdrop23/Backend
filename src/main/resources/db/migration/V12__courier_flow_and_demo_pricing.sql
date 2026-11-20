-- Member 10: connects the delivery flow end to end.
--   1. parcels.status also accepts FAILED (courier failed-delivery outcome).
--   2. Every COURIER account gets a courier_profiles row (courier_profiles.user_subject = users.id),
--      so dispatchers can assign parcels to them and the courier module finds them after login.
--   3. Demo zones and pricing rules so customers get real quotes. Existing zones/rules are kept;
--      admins can change everything on the Zones & Pricing screen.

-- 1. FAILED parcel status ---------------------------------------------------
DO $$
DECLARE
    c RECORD;
BEGIN
    FOR c IN
        SELECT conname FROM pg_constraint
        WHERE conrelid = 'parcels'::regclass AND contype = 'c' AND pg_get_constraintdef(oid) LIKE '%status%'
    LOOP
        EXECUTE format('ALTER TABLE parcels DROP CONSTRAINT %I', c.conname);
    END LOOP;
END $$;

ALTER TABLE parcels ADD CONSTRAINT parcels_status_check CHECK (status IN
    ('CREATED', 'PENDING', 'PICKED_UP', 'IN_TRANSIT', 'OUT_FOR_DELIVERY', 'DELIVERED', 'FAILED', 'CANCELLED'));

-- 2. Courier profiles for courier accounts ----------------------------------
INSERT INTO courier_profiles (user_subject)
SELECT u.id::text FROM users u
WHERE u.role = 'COURIER'
ON CONFLICT (user_subject) DO NOTHING;

-- 3. Demo zones and pricing (LKR) -------------------------------------------
INSERT INTO delivery_zones (name, areas)
SELECT v.name, v.areas
FROM (VALUES
    ('Colombo', ARRAY['Colombo', 'Colombo 03', 'Colombo 05', 'Colombo 07', 'Dehiwala', 'Nugegoda', 'Battaramulla']),
    ('Gampaha', ARRAY['Gampaha', 'Kadawatha', 'Negombo', 'Kiribathgoda', 'Ja-Ela']),
    ('Kandy',   ARRAY['Kandy', 'Peradeniya', 'Katugastota'])
) AS v(name, areas)
WHERE NOT EXISTS (SELECT 1 FROM delivery_zones z WHERE lower(z.name) = lower(v.name));

-- The existing Galle zone also covers the city itself.
UPDATE delivery_zones
SET areas = array_append(areas, 'Galle'), updated_at = now()
WHERE lower(name) = 'galle' AND NOT ('Galle' = ANY (areas));

-- Small [0,2) kg, Medium [2,10) kg, Large [10,30) kg: fee = base_fee + fee_per_kg * weight.
INSERT INTO delivery_pricing_rules (zone_id, parcel_size, base_fee, fee_per_kg, currency)
SELECT z.id, r.size, r.base_fee + CASE lower(z.name) WHEN 'colombo' THEN 0 WHEN 'gampaha' THEN 50 ELSE 150 END, r.per_kg, 'LKR'
FROM delivery_zones z
CROSS JOIN (VALUES
    ('Small',  350.00, 50.00),
    ('Medium', 500.00, 60.00),
    ('Large',  900.00, 75.00)
) AS r(size, base_fee, per_kg)
WHERE z.active
ON CONFLICT (zone_id, parcel_size) DO NOTHING;
