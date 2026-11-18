# Member 2 shared Neon deployment

Completed on 2026-11-10 under the user's explicit authorization. This document
supersedes earlier statements that the migration is pending or no shared changes
have occurred. No Git commit, push or merge was performed.

## Later pricing-schema and runtime check (2026-11-14)

A separate read-only inspection confirms Flyway V5 is now successful in shared
Neon and `delivery_zones`/`delivery_pricing_rules` match the V5 migration. Both
tables contain zero rows. The runtime role has the required delivery storage
privileges and SELECT on both pricing tables; the read-only configuration check
passed. The read-only backend smoke test also connects to shared Neon, verifies
legacy reads, and confirms customer-auth/pricing 503 gates. No database rows were
inserted or changed in these checks. Consequently,
the new pricing provider is connected to the shared schema but cannot return a
fee until approved active zones and tariffs are configured.

This addendum does not claim that the backend is deployed, customer authentication
is integrated, delivery persistence is enabled, or a real booking was made.

## Recovery point and rehearsal

The shared schema and Flyway history were re-inspected before deployment: public
contained only parcels, one PENDING row, and no standard Flyway history. The
observed columns, identity, tracking uniqueness and status check matched the
reviewed legacy baseline. The operator refused unexpected schema/history drift.

A custom-format pg_dump archive was taken over a verified TLS **direct** Neon
connection, using an exported snapshot shared with the preservation checks. The
archive contains the actual pre-migration schema, parcel data and identity state;
no credentials were passed as command-line arguments or printed. This follows
Neon's [dump/restore guidance](https://neon.com/docs/import/migrate-from-postgres),
which recommends an unpooled connection.

The active recovery directory is recorded in ignored
`.local-backups/neon-migration-current.txt`. Its completed archive is
`.local-backups/neon-delivery-20261111-061141/before.dump` (directory timestamp is
UTC). `recovery.properties` records the archive SHA-256, combined migration-file
SHA-256, target-identity hash, original parcel count/data hash, identity attachment,
and backup/rehearsal/deployment timestamps. No credentials or parcel field values
are written in that manifest. The archive itself contains private parcel data;
keep the entire directory local and out of Git. It is outside Maven target so
ordinary clean builds do not remove it.

The archive was restored into a new database in the marked loopback-only local
PostgreSQL cluster. The restored parcel values/count and identity attachment
matched the shared snapshot. Explicit baseline 1 and the exact V2-V4 chain passed;
Flyway validation passed; a second migrate executed zero changes. The local
cluster was stopped. No restore was attempted over the live database.

For recovery, first stop application writers and inspect the actual failure.
Restore the verified archive into a **new** disposable database/Neon branch,
validate contents and sequence state, and plan the cutover. Do not blindly
overwrite the shared database or discard any newer records. The archive preserves
the pre-deployment data, not future writes. The application can be rolled back
with Member 2 writes off while retaining additive schema/history; never erase
confirmation history as an automatic rollback. No cloud point-in-time retention
or off-device copy was assumed or verified.

## Shared changes applied

1. Explicit Flyway baseline at 1 created public.flyway_schema_history. V1 CREATE
   TABLE was not executed over existing parcels. Baseline is a separate committed
   metadata operation; baseline-on-migrate remained false.
2. V2 widened sender_name, receiver_name and receiver_address to TEXT, retained
   every old status and added CREATED, and created delivery_quotes,
   parcel_confirmations and delivery_outbox with their checks, indexes, FKs and
   quote/confirmation immutability triggers.
3. V3 prevented deleting completed confirmation links and added the partial
   pending-outbox index.
4. **Revised V4** added the cancellation guard only for parcels linked to
   parcel_confirmations. Legacy parcels return immediately from the trigger, so
   their preexisting status flows are unchanged. Confirmed Member 2 parcels cannot
   reopen CANCELLED, cancel after pickup, or regress pickup/later states to
   CREATED/PENDING.

V2-V4 were executed as one Flyway grouped transaction with short lock and statement
timeouts. A callback acquired an ACCESS EXCLUSIVE parcels lock before V2,
rechecked the baseline schema and original parcel hash/count/identity, and checked
preservation after each migration. Drift or failed checks would stop/roll back
that migration group. See Flyway's
[transaction handling](https://documentation.red-gate.com/fd/migration-transaction-handling-273973399.html).

Post-deployment verification succeeded twice: Flyway validates versions 1-4, the
original parcel values/count/identity attachment match the restored backup, the
original parcel remains PENDING, new tables are empty, and expected triggers are
present. No sample customers, tariffs, quotes or bookings were inserted. The
identity sequence was not reset or advanced by testing. V1-V4 are now deployed
history: **do not edit their SQL**; use a new migration for future schema changes.

## Compatibility fixes included in local code

While `swiftdrop.delivery.persistence-enabled=false` (the default), POST /api/parcels
retains legacy HTTP 201 creation using senderName, receiverName and receiverAddress,
server-generated tracking and PENDING. It ignores attempted client IDs/tracking/
status rather than binding an entity. Legacy creation retains the team's existing
RabbitMQ event behavior; it does not issue a priced/confirmed Member 2 delivery.
It does not gain an exactly-once or durable-publication guarantee from the new
Member 2 outbox.

In that mode, original parcel list/tracking routes return **legacy rows only**;
confirmed customer rows are excluded even if Member 2 is later disabled. The
configured frontend createParcel helper forwards to the server and honors its
readiness decision; missing configuration never fabricates a saved parcel.

When Member 2 persistence is enabled, direct legacy POST returns 410 and parcel
reads require real customer ownership, as do the versioned Member 2 routes.
Legacy creation is also blocked at its service boundary. **Enabling that switch
is a separate API cutover**: coordinate staff/public/legacy consumers first.
The shared migration did not deploy a server, change anyone else's runtime
settings, enable this switch globally, or replace authentication.

All old parcel statuses remain allowed. The reconciled frontend handles CREATED.
Other branches that consume Member 2 parcels must add that status and retain the
new cancellation rules for confirmed rows. All applications should use managed
migrations and ddl-auto=validate; old Hibernate update instances can cause schema
drift. The SQL is additive and does not invent owners/fees for old parcels.

## Verification completed

- 230 backend tests pass, including 35 disposable PostgreSQL integration tests.
  These include legacy-mode API/DTO/service compatibility, confirmed-only status
  guards, original-data migration preservation, concurrency/replay/rollback, and
  real React HTTP requests into Spring and local PostgreSQL.
- 95 frontend tests pass. The two local HTTP cases skipped by ordinary npm test
  run separately in the backend suite. Lint, TypeScript check, frontend production
  build and backend JAR packaging pass.
- The updated JAR was started twice on loopback against **read-only** Neon
  connections, bypassing the old personal local.properties. Both health checks
  reported UP, proving live ORM schema validation/connectivity. Legacy-mode list
  and tracking returned 200 for the original row without printing its details.
  Customer-mode missing auth/pricing returned safe 503 responses; legacy POST
  was blocked with 410. No shared create/cancel booking was executed. Both servers
  stopped. A final read-only preservation and Flyway validation passed afterward.

The disposable integration-test runner now recreates only its fixed test database
after verifying the marked loopback cluster/data-directory path. This prevents
old local migration checksums from hiding a fresh-chain test. It never repairs
shared history or drops a shared database. Detailed local test output is ignored
in target/delivery-test.log; sanitized live metadata is target/neon-inspection.txt.

## Remaining integrations and local configuration

The database is ready for the implemented storage layer. Successful shared customer
booking still requires Member 1's CustomerIdentityProvider and CustomerSenderProfile
with real customer-role enforcement, stable owner keys and agreed auth transport;
approved active zones/tariffs for the V5 pricing provider; and an approved positive quote lifetime.
No demo identity or tariff was enabled. Live broker delivery, browser auth/CSRF
behavior, cross-refresh uncertain-request recovery, and cancellation notification/
financial/audit policies remain separate integration work.

The original personal local.properties is unchanged. Shared credentials remain
only in ignored local.neon.properties and temporary process environments, not
frontend variables. The live smoke helper supplies them securely without loading
the personal file. Normal application startup is not silently redirected to Neon.
Repeat a safe live read-only check with `scripts/smoke-neon.ps1`; repeat schema/data
verification with `scripts/manage-neon-migration.ps1 verify`. Apply mode is not an
idempotent general-purpose deploy command: it refuses the now-managed starting
schema instead of re-baselining. Future deployments need a new reviewed plan.
