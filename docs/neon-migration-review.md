# Member 2 migration and API review

Executed update: the user authorized deployment, and baseline 1 plus V2-V4 have
now been applied after a verified archive restore/rehearsal. V4 was narrowed to
confirmed parcels and legacy-mode API compatibility was restored. This earlier
review is historical where it says pending or describes an unconditional API
retirement/global status guard. See [deployment and recovery report](neon-deployment-report.md).

Status: prepared for review only. No shared database baseline, schema migration,
or data write is authorized or performed. This review uses the completed
[read-only Neon inspection](neon-inspection-results.md), not entity assumptions.
Re-inspect before execution because teammates can change the shared database.

## Starting point and baseline decision

The inspected public schema contains only parcels and one PENDING row. It has
no visible standard Flyway history. Its seven columns, BIGINT identity, tracking
uniqueness, nullable timestamp(6) without time zone, and named status check match
the semantics of V1. The observed column order and generated tracking-constraint
name differ; both are preserved by the upgrade. No existing user triggers,
incoming foreign keys or row-security policies were found.

For this existing database, propose an explicit Flyway baseline at version 1 in
public, creating only flyway_schema_history metadata. Do not execute V1's CREATE
TABLE over parcels. First confirm the team has no custom Flyway history and no
other migration branch claiming versions 1-4. Baseline is itself a shared write
and remains pending approval. Keep baseline-on-migrate=false; do not use repair,
clean, Hibernate update, drop/recreate, or a sequence reset as adoption shortcuts.

## Exact reviewed SQL changes

| File | Operations | Effect on existing data / other members |
| --- | --- | --- |
| [V1](../src/main/resources/db/migration/V1__parcel_baseline.sql) | CREATE parcels for fresh databases only. | Skipped through explicit baseline on the inspected existing database. |
| [V2](../src/main/resources/db/migration/V2__delivery_quotes_confirmations_and_outbox.sql) | ALTER sender_name, receiver_name, receiver_address to TEXT. Replace parcels_status_check with all old statuses plus CREATED. CREATE delivery_quotes, parcel_confirmations and delivery_outbox, indexes, checks/FKs, and quote/confirmation update-rejection functions/triggers. | Keeps existing parcel values, identity and unique tracking constraint. Takes table locks. Older status clients must handle CREATED. New history contains addresses/contact details and requires agreed retention/access policy. |
| [V3](../src/main/resources/db/migration/V3__protect_confirmation_history.sql) | Extend confirmation trigger to reject DELETE as well as UPDATE; CREATE partial pending-outbox index. | Completed quote links cannot be removed to reset duplicate protection. Cleanup/admin tooling must preserve confirmation history. |
| [V4](../src/main/resources/db/migration/V4__guard_delivery_cancellation.sql) | CREATE cancellation guard function and BEFORE UPDATE OF status trigger on parcels. | Affects every writer, including dispatch/courier code: rejects reopening CANCELLED, cancellation after pickup, and returning pickup/later states to CREATED/PENDING. Requires parcel lifecycle owner agreement. |

The additive model retains immutable quote inputs, owner, resolved zones,
configuration revision, amount/currency and expiry. A composite foreign key
requires accepted amount/currency to match the quote; UNIQUE quote_id permits at
most one confirmation per quote. Confirmation recipient name/phone and fee are
historical facts. The outbox stores the existing creation-event data and delivery
attempt/publication state; cancellation adds no new event or refund behavior.

No migration inserts prices, zones, customers, demo quotes or parcels. No old
parcel is assigned an invented owner or fee. No original timestamp interpretation
is changed. No customer-table FK is guessed: customer_id is provisionally TEXT,
pending Member 1's canonical identity and retention contract.

## HTTP/API compatibility

| Contract | Result and consumer impact |
| --- | --- |
| POST /api/v1/delivery-estimates | Public indicative fee only, no stored booking. Missing approved pricing returns unavailable. |
| POST /api/v1/customer/delivery-quotes | Authenticated customer; addresses and decimal-string kg/cm inputs. Returns persisted quote reference, fee, expiry and pricing revision. No client-provided owner. |
| POST /api/v1/customer/deliveries | quoteId plus recipient name/phone. Returns committed CREATED receipt and decimal-string accepted fee. Same owner/reference/canonical recipient replays; changed recipient conflicts. Expired unused quotes refuse; changed price requires replacement quote and renewed acceptance. |
| GET /api/v1/customer/deliveries/by-quote/{quoteId} | Owned original creation receipt; does not claim its CREATED status is the current fulfillment state. |
| GET /api/v1/customer/deliveries/track/{trackingNumber} | Owned current status only. Missing, foreign and ownerless legacy rows are 404. |
| POST /api/v1/customer/deliveries/cancel | Owner-scoped, locked current-state check. CREATED/PENDING can become CANCELLED; repeat cancellation replays. No refund/waiver promise. |
| POST /api/parcels | 410 LEGACY_CREATION_DISABLED, even while delivery persistence is disabled. Existing clients must migrate to quote confirmation. |
| GET /api/parcels and /api/parcels/track/{trackingNumber} | Authenticated customer-owned confirmed rows only. Existing staff-wide/anonymous/legacy reads are incompatible and require separate authorized contracts. |

Delivery IDs are strings to preserve Java Long precision in JavaScript; amounts
and measurements are decimal strings, currencies uppercase, timestamps ISO UTC.
The shared legacy Parcel DTO remains separate and still has numeric IDs. Do not
silently treat it as the new receipt contract. Expected delivery errors are
400 malformed request, 401 unauthenticated, 404 missing/foreign, 409 conflicting/
expired/repriced requests, 422 validation and 503 unavailable/uncertain outcome.
Uncertain POST outcomes require identical retry; never infer success or issue a
new booking automatically. There is no independent Idempotency-Key contract.

## Team review decisions

- Leader/database owner: reserve migration versions; confirm history location;
  identify one migration runner, recoverable backup and restore procedure;
  coordinate the lock window and stop old ddl-auto=update processes.
- Parcel/dispatch/courier owners: approve CREATED, V4 transitions, handling
  rejected writes and new staff/public read contracts. Confirm creation-event
  consumers understand initial creation versus current cancellation state.
- Member 1: provide real customer identity/profile adapters, role enforcement,
  stable customer key, account deletion/retention, auth transport and CSRF policy.
- Member 8: approve mappings, tariff, currency/rounding, revision consistency,
  quote lifetime and price revalidation policy. No production defaults are seeded.
- Events/payment owners: agree outbox consumer deduplication and broker setup;
  cancellation currently has no event, refund or cancellation audit trail beyond
  the current parcel status and preserved accepted-price history.

## Execution plan for the designated owner, after separate approval

1. Take and verify a recoverable backup/snapshot. Repeat the read-only inspection
   on the exact intended target; compare the schema/history and migration files.
   Rehearse on a disposable copy of the actual schema. The existing local test
   already recreates the observed schema without copying shared parcel contents.
2. Confirm no existing caller relies on the retired creation or unrestricted
   reads, and update status-aware consumers before enabling new confirmed writes.
3. Use a dedicated migration invocation (not ordinary API/worker startup), fixed
   to the approved public schema and credentials supplied only locally. Run
   explicit baseline(1); validate the baseline; migrate V2-V4 with group=true,
   reviewed lock/statement timeouts, then validate again. Baseline metadata is a
   separate operation: a later migration rollback can leave that baseline recorded.
4. Verify the original parcel count/values/status/identity attachment and tracking
   uniqueness, successful history entries 1-4, all new constraints/triggers/indexes,
   and empty quote/confirmation/outbox tables. Do not insert test bookings in the
   shared database as a migration check.
5. Keep Flyway off during ordinary startup, ddl-auto=validate, delivery persistence
   and outbox off until the real integration/readiness checks are approved. Supply
   the approved quote lifetime; enable broker publishing separately after testing.

For recovery, disable new writes and retain additive history. Do not drop tables
or erase accepted prices. Old binaries that cannot decode CREATED are unsafe
rollback targets after new deliveries exist. If a migration fails, inspect its
transaction/history state and prepare a reviewed forward fix; do not repair
history or remove protections speculatively.

## Validation evidence

After frontend reconciliation, 93 frontend tests pass; lint, strict TypeScript
checking and production build pass. All 227 isolated backend tests pass,
including 34 database tests and the real React HTTP cases loading the migrated
TypeScript screens/client. Shared Neon was not contacted during reconciliation.
The original frontend source and file-hash manifest are preserved in Git-ignored
`.local-backups/frontend-before-typescript-20261110/`, outside Maven's target
directory so an ordinary clean build does not remove this source backup.

The isolated PostgreSQL suite verifies fresh creation, unmanaged-schema refusal,
explicit baseline adoption, upgrade of the observed Neon layout, preservation of
legacy row values/tracking uniqueness/identity attachment, whole-group rollback
before V4, safe repeated migration, accepted-price constraints, expiry, ownership,
concurrent confirmation/cancellation, write rollback and outbox retry behavior.
Its real React HTTP cases use test authentication/prices and local PostgreSQL;
they do not establish live authentication, approved tariffs or real broker delivery.
