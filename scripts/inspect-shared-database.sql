-- Run as a SCRIPT in DBeaver on the intended shared Neon connection.
-- Read-only metadata and aggregate counts only; no credentials or parcel details.
-- If any statement fails, run ROLLBACK before continuing.
BEGIN TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY;
SET LOCAL statement_timeout = '15s';
SET LOCAL lock_timeout = '3s';

SELECT current_setting('transaction_read_only') AS read_only,
       current_setting('server_version') AS postgres_version,
       current_schema() AS default_schema;

-- Find tables/history in every application schema, not just DBeaver's public tree.
SELECT table_schema, table_name, table_type
FROM information_schema.tables
WHERE table_schema NOT IN ('pg_catalog', 'information_schema')
  AND table_schema NOT LIKE 'pg_toast%'
ORDER BY table_schema, table_name;

SELECT table_schema, table_name, ordinal_position, column_name, data_type,
       udt_name, character_maximum_length, numeric_precision, numeric_scale,
       datetime_precision, is_nullable, column_default, is_identity, identity_generation
FROM information_schema.columns
WHERE table_name IN ('parcels', 'delivery_quotes', 'parcel_confirmations',
                     'delivery_outbox', 'delivery_zones', 'delivery_pricing_rules',
                     'merchant_orders', 'api_credentials', 'flyway_schema_history')
ORDER BY table_schema, table_name, ordinal_position;

SELECT n.nspname AS schema_name, c.relname AS table_name, co.conname AS constraint_name,
       co.contype AS constraint_type, co.convalidated AS validated,
       pg_get_constraintdef(co.oid) AS definition
FROM pg_constraint co
JOIN pg_class c ON c.oid = co.conrelid
JOIN pg_namespace n ON n.oid = c.relnamespace
WHERE n.nspname = 'public'
  AND c.relname IN ('parcels', 'delivery_quotes', 'parcel_confirmations', 'delivery_outbox')
ORDER BY c.relname, co.conname;

SELECT schemaname, tablename, indexname, indexdef
FROM pg_indexes
WHERE schemaname = 'public'
  AND tablename IN ('parcels', 'delivery_quotes', 'parcel_confirmations', 'delivery_outbox')
ORDER BY tablename, indexname;

SELECT n.nspname AS schema_name, c.relname AS table_name, t.tgname AS trigger_name,
       t.tgenabled AS enabled, pg_get_triggerdef(t.oid) AS definition
FROM pg_trigger t
JOIN pg_class c ON c.oid = t.tgrelid
JOIN pg_namespace n ON n.oid = c.relnamespace
WHERE NOT t.tgisinternal AND n.nspname = 'public'
ORDER BY c.relname, t.tgname;

SELECT sequence_schema, sequence_name, data_type, start_value, increment, cycle_option
FROM information_schema.sequences
WHERE sequence_schema = 'public'
ORDER BY sequence_name;

-- Identity sequences are omitted by information_schema.sequences on PostgreSQL.
SELECT pg_get_serial_sequence('public.parcels', 'id') AS parcel_identity_sequence;
SELECT schemaname, sequencename, data_type, start_value, min_value, max_value,
       increment_by, cycle, cache_size, last_value
FROM pg_sequences WHERE schemaname = 'public' ORDER BY sequencename;

SELECT n.nspname AS schema_name, c.relname AS table_name,
       c.relrowsecurity AS row_security_enabled, c.relforcerowsecurity AS row_security_forced
FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
WHERE n.nspname = 'public' AND c.relkind IN ('r', 'p') ORDER BY c.relname;
SELECT schemaname, tablename, policyname, permissive, roles, cmd, qual, with_check
FROM pg_policies WHERE schemaname = 'public' ORDER BY tablename, policyname;

-- Include other modules' foreign keys pointing into parcels.
SELECT n.nspname AS source_schema, c.relname AS source_table, co.conname,
       pg_get_constraintdef(co.oid) AS definition
FROM pg_constraint co JOIN pg_class c ON c.oid = co.conrelid
JOIN pg_namespace n ON n.oid = c.relnamespace
WHERE co.contype = 'f' AND co.confrelid = 'public.parcels'::regclass
ORDER BY n.nspname, c.relname, co.conname;

SELECT count(*) AS parcel_count, count(*) FILTER (WHERE id IS NULL) AS missing_ids,
       count(*) FILTER (WHERE tracking_number IS NULL) AS missing_tracking,
       count(*) FILTER (WHERE sender_name IS NULL OR receiver_name IS NULL
                         OR receiver_address IS NULL) AS missing_participants,
       count(*) FILTER (WHERE created_at IS NULL) AS missing_creation_times
FROM public.parcels;
SELECT status, count(*) AS parcel_count FROM public.parcels GROUP BY status ORDER BY status;
SELECT count(*) AS duplicate_tracking_groups
FROM (SELECT tracking_number FROM public.parcels GROUP BY tracking_number HAVING count(*) > 1) duplicates;

-- Admin configuration: show existing operational records, never insert sample rows.
SELECT id, name, areas, active, created_at, updated_at
FROM public.delivery_zones ORDER BY id;
SELECT id, zone_id, parcel_size, base_fee, fee_per_kg, currency, created_at, updated_at
FROM public.delivery_pricing_rules ORDER BY id;
SELECT 'delivery_zones' AS table_name, count(*) AS row_count FROM public.delivery_zones
UNION ALL SELECT 'delivery_pricing_rules', count(*) FROM public.delivery_pricing_rules
UNION ALL SELECT 'merchant_orders', count(*) FROM public.merchant_orders
UNION ALL SELECT 'api_credentials', count(*) FROM public.api_credentials;

-- Query the history only if present. Dynamic SQL avoids failing on an unmanaged DB.
-- Notices appear in DBeaver's Output panel, not a result grid.
DO $$
DECLARE history record; entry record; found_history boolean := false;
BEGIN
    FOR history IN
        SELECT table_schema, table_name FROM information_schema.tables
        WHERE table_name = 'flyway_schema_history'
    LOOP
        found_history := true;
        RAISE NOTICE 'Flyway history schema: %', history.table_schema;
        FOR entry IN EXECUTE format(
            'SELECT installed_rank, version, type, script, checksum, success FROM %I.%I ORDER BY installed_rank',
            history.table_schema, history.table_name)
        LOOP
            RAISE NOTICE 'Flyway entry: %', row_to_json(entry);
        END LOOP;
    END LOOP;
    IF NOT found_history THEN
        RAISE NOTICE 'NO flyway_schema_history visible. Do not enable migrations or automatic baselining.';
    END IF;
END $$;

ROLLBACK;
