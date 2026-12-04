-- Member 10: island-wide delivery. Every Sri Lankan district gets a delivery zone with its main towns,
-- and the demo zones from V12 get more towns (for example Moratuwa in Colombo). Existing zones, areas and
-- pricing rules are never removed or overwritten; admins can still change everything on Zones & Pricing.
-- An area name must belong to one zone only, so none of the names below repeat across zones.

-- 1. More towns for the existing demo zones (only names that are not there yet).
UPDATE delivery_zones z SET areas = z.areas || ARRAY(SELECT a FROM unnest(ARRAY['Colombo 01', 'Colombo 02', 'Colombo 03', 'Colombo 04', 'Colombo 05', 'Colombo 06', 'Colombo 07', 'Colombo 08', 'Colombo 09', 'Colombo 10', 'Colombo 11', 'Colombo 12', 'Colombo 13', 'Colombo 14', 'Colombo 15', 'Moratuwa', 'Mount Lavinia', 'Ratmalana', 'Kotte', 'Sri Jayawardenepura Kotte', 'Rajagiriya', 'Maharagama', 'Kottawa', 'Homagama', 'Piliyandala', 'Kesbewa', 'Boralesgamuwa', 'Kolonnawa', 'Wellampitiya', 'Kaduwela', 'Malabe', 'Athurugiriya', 'Avissawella', 'Padukka', 'Hanwella']) AS a
    WHERE NOT EXISTS (SELECT 1 FROM unnest(z.areas) AS e WHERE lower(e) = lower(a))), updated_at = now()
WHERE lower(z.name) = lower('Colombo');
UPDATE delivery_zones z SET areas = z.areas || ARRAY(SELECT a FROM unnest(ARRAY['Wattala', 'Kelaniya', 'Ragama', 'Kandana', 'Minuwangoda', 'Katunayake', 'Seeduwa', 'Veyangoda', 'Nittambuwa', 'Divulapitiya', 'Mirigama', 'Biyagama', 'Delgoda', 'Ganemulla', 'Mahara']) AS a
    WHERE NOT EXISTS (SELECT 1 FROM unnest(z.areas) AS e WHERE lower(e) = lower(a))), updated_at = now()
WHERE lower(z.name) = lower('Gampaha');
UPDATE delivery_zones z SET areas = z.areas || ARRAY(SELECT a FROM unnest(ARRAY['Gampola', 'Nawalapitiya', 'Kundasale', 'Digana', 'Akurana', 'Pilimathalawa', 'Kadugannawa', 'Teldeniya', 'Wattegama', 'Pallekele']) AS a
    WHERE NOT EXISTS (SELECT 1 FROM unnest(z.areas) AS e WHERE lower(e) = lower(a))), updated_at = now()
WHERE lower(z.name) = lower('Kandy');
UPDATE delivery_zones z SET areas = z.areas || ARRAY(SELECT a FROM unnest(ARRAY['Hikkaduwa', 'Ambalangoda', 'Elpitiya', 'Karapitiya', 'Unawatuna', 'Bentota', 'Baddegama', 'Habaraduwa', 'Ahangama']) AS a
    WHERE NOT EXISTS (SELECT 1 FROM unnest(z.areas) AS e WHERE lower(e) = lower(a))), updated_at = now()
WHERE lower(z.name) = lower('Galle');

-- 2. A zone for every other district.
INSERT INTO delivery_zones (name, areas)
SELECT v.name, v.areas
FROM (VALUES
    ('Kalutara', ARRAY['Kalutara', 'Panadura', 'Horana', 'Beruwala', 'Aluthgama', 'Matugama', 'Wadduwa', 'Bandaragama', 'Ingiriya', 'Agalawatta']),
    ('Matale', ARRAY['Matale', 'Dambulla', 'Sigiriya', 'Galewela', 'Ukuwela', 'Rattota', 'Naula']),
    ('Nuwara Eliya', ARRAY['Nuwara Eliya', 'Hatton', 'Talawakele', 'Nanu Oya', 'Kotagala', 'Maskeliya', 'Ragala', 'Walapane']),
    ('Matara', ARRAY['Matara', 'Weligama', 'Akuressa', 'Dikwella', 'Hakmana', 'Kamburupitiya', 'Deniyaya', 'Mirissa']),
    ('Hambantota', ARRAY['Hambantota', 'Tangalle', 'Tissamaharama', 'Ambalantota', 'Beliatta', 'Weeraketiya', 'Sooriyawewa']),
    ('Jaffna', ARRAY['Jaffna', 'Chavakachcheri', 'Point Pedro', 'Nallur', 'Kankesanthurai', 'Valvettithurai', 'Kayts']),
    ('Kilinochchi', ARRAY['Kilinochchi', 'Paranthan', 'Pallai']),
    ('Mannar', ARRAY['Mannar', 'Madhu', 'Murunkan', 'Talaimannar']),
    ('Vavuniya', ARRAY['Vavuniya', 'Cheddikulam', 'Nedunkerny']),
    ('Mullaitivu', ARRAY['Mullaitivu', 'Puthukkudiyiruppu', 'Oddusuddan']),
    ('Batticaloa', ARRAY['Batticaloa', 'Kattankudy', 'Eravur', 'Valaichchenai', 'Kaluwanchikudy']),
    ('Ampara', ARRAY['Ampara', 'Kalmunai', 'Sainthamaruthu', 'Akkaraipattu', 'Pottuvil', 'Sammanthurai', 'Dehiattakandiya']),
    ('Trincomalee', ARRAY['Trincomalee', 'Kinniya', 'Kantale', 'Muttur', 'Nilaveli']),
    ('Kurunegala', ARRAY['Kurunegala', 'Kuliyapitiya', 'Pannala', 'Narammala', 'Nikaweratiya', 'Wariyapola', 'Polgahawela', 'Mawathagama', 'Alawwa', 'Maho', 'Giriulla']),
    ('Puttalam', ARRAY['Puttalam', 'Chilaw', 'Wennappuwa', 'Marawila', 'Nattandiya', 'Anamaduwa', 'Kalpitiya', 'Dankotuwa']),
    ('Anuradhapura', ARRAY['Anuradhapura', 'Kekirawa', 'Medawachchiya', 'Thambuttegama', 'Eppawala', 'Mihintale', 'Habarana', 'Galenbindunuwewa']),
    ('Polonnaruwa', ARRAY['Polonnaruwa', 'Kaduruwela', 'Hingurakgoda', 'Medirigiriya', 'Minneriya', 'Bakamuna', 'Thalpotha', 'Welikanda', 'Aralaganwila']),
    ('Badulla', ARRAY['Badulla', 'Bandarawela', 'Haputale', 'Ella', 'Welimada', 'Mahiyanganaya', 'Passara', 'Hali-Ela', 'Diyatalawa']),
    ('Monaragala', ARRAY['Monaragala', 'Wellawaya', 'Bibile', 'Buttala', 'Kataragama', 'Siyambalanduwa']),
    ('Ratnapura', ARRAY['Ratnapura', 'Embilipitiya', 'Balangoda', 'Pelmadulla', 'Eheliyagoda', 'Kuruwita', 'Kahawatta', 'Rakwana']),
    ('Kegalle', ARRAY['Kegalle', 'Mawanella', 'Warakapola', 'Rambukkana', 'Ruwanwella', 'Dehiowita', 'Yatiyantota', 'Kitulgala'])
) AS v(name, areas)
WHERE NOT EXISTS (SELECT 1 FROM delivery_zones z WHERE lower(z.name) = lower(v.name));

-- 3. LKR pricing by distance from Colombo: fee = base_fee + fee_per_kg * weight (destination zone).
--    Small [0,2) kg, Medium [2,10) kg, Large [10,30) kg.
INSERT INTO delivery_pricing_rules (zone_id, parcel_size, base_fee, fee_per_kg, currency)
SELECT z.id, r.size, r.base_fee + t.extra, r.per_kg, 'LKR'
FROM delivery_zones z
JOIN (VALUES
    ('Colombo', 0),
    ('Gampaha', 50),
    ('Kalutara', 50),
    ('Kandy', 150),
    ('Galle', 150),
    ('Kurunegala', 150),
    ('Kegalle', 150),
    ('Ratnapura', 150),
    ('Matale', 150),
    ('Puttalam', 150),
    ('Matara', 150),
    ('Nuwara Eliya', 250),
    ('Badulla', 250),
    ('Hambantota', 250),
    ('Anuradhapura', 250),
    ('Polonnaruwa', 250),
    ('Monaragala', 250),
    ('Jaffna', 350),
    ('Kilinochchi', 350),
    ('Mannar', 350),
    ('Vavuniya', 350),
    ('Mullaitivu', 350),
    ('Batticaloa', 350),
    ('Ampara', 350),
    ('Trincomalee', 350)
) AS t(name, extra) ON lower(t.name) = lower(z.name)
CROSS JOIN (VALUES
    ('Small',  350.00, 50.00),
    ('Medium', 500.00, 60.00),
    ('Large',  900.00, 75.00)
) AS r(size, base_fee, per_kg)
WHERE z.active
ON CONFLICT (zone_id, parcel_size) DO NOTHING;
