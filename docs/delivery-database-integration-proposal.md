# Delivery Request and Fee: database integration proposal

Status: proposal for team review on `feature/delivery-request`. All schema names, identifier choices, policies, and rollout steps below require team agreement; they are not implemented or deployed. `CREATED` and preservation of accepted fee/currency are requirements supplied from the project report. No rates, currency defaults, quote lifetime, size limits, or production configuration are invented.

## Current code and scope

- `Parcel` persists an identity-generated Long ID, unique tracking number, sender/receiver names, receiver address, string status, and LocalDateTime creation time. Its lifecycle callback defaults missing status to `PENDING`; `ParcelStatus` does not contain `CREATED`.
- `DeliveryQuoteService` validates addresses, positive kg weight, and positive cm dimensions, resolves zones, and invokes `PricingStrategy`. Results do not yet carry persistent IDs, expiry, rule IDs, or configuration revisions. Units/schema follow the frontend draft and remain provisional.
- `QuoteConfirmationService` reloads server-issued details, requotes, and compares numeric amount/currency. It does not check expiry or consumption. `ConfirmedDeliveryService` checks identity/ownership and delegates serialization/replay to `ConfirmedDeliveryStore`; no production adapters implement these boundaries.
- `ParcelService.createConfirmed()` currently refuses unsupported persistence without writes/events. Legacy `POST /api/parcels` still binds an entity and calls unrestricted `create()`, which generates tracking and sends RabbitMQ before transaction commit. This bypass must not remain a customer creation route when confirmation is enabled.
- JPA/PostgreSQL are configured. `spring.jpa.hibernate.ddl-auto=update` is active; the worker profile inherits it. No versioned migration tool or SQL migration files are present. The actual shared database schema/data were not inspected, so entity annotations are not proof of its exact DDL.

Read alongside [implementation plan](delivery-request-and-fee-plan.md), [pricing assumptions](pricing-core-assumptions.md), [quote application assumptions](delivery-quote-application-assumptions.md), [confirmation assumptions](quote-confirmation-assumptions.md), and [creation gaps](confirmed-delivery-creation-assumptions.md). Earlier documents describe successive milestones; their original existing-code inventories are historical.

## 1. Proposed minimum data model

**Decision D1 — parcel owner + Member 2:** recommend additive `delivery_quotes` and `parcel_confirmations` tables. Keep fulfillment fields in `parcels`; retain immutable quote inputs and ownership in the quote, with an accepted-price record in the confirmation. This avoids many nullable columns/backfills on legacy parcels. A wide-Parcel alternative is valid but should not be implemented simultaneously. Confirmed-delivery reads join these tables rather than assuming all fields are direct Parcel properties.

### Issued quotes: `delivery_quotes`

All fields below are NOT NULL. Persist only a successfully calculated, server-issued quote, never an unavailable/unsupported result.

| Field | Proposed type and constraint | Purpose |
| --- | --- | --- |
| `id` | Application-generated UUID, primary key | Opaque quote reference; UUID choice needs agreement. |
| `customer_id` | Exactly Member 1's canonical customer-key type; FK when its table is available | Immutable authenticated owner. Do not guess a users table or invent an account. |
| `pickup_address`, `dropoff_address` | TEXT, nonblank checks | Validated address snapshot used for review and confirmation. |
| `weight_kg` | NUMERIC, finite and strictly positive | Exact weight snapshot. |
| `length_cm`, `width_cm`, `height_cm` | NUMERIC, finite and strictly positive | Required size representation; no invented volumetric formula. |
| `pickup_zone_id`, `dropoff_zone_id` | TEXT, nonblank checks | Canonical IDs resolved by Member 8, not trusted client zone values. |
| `configuration_revision_id`, `pricing_rule_id` | TEXT nonblank immutable identifiers, or Member 8's agreed matching key types | Identify one consistent zone/rule revision and selected rule. Do not FK to mutable/deletable configuration unless historical versions are retained. |
| `quoted_fee_amount` | NUMERIC, finite and nonnegative | Final server-calculated amount presented for acceptance. |
| `quoted_fee_currency` | VARCHAR(3), uppercase three-letter format plus agreed supported-currency validation | No default currency or automatic conversion. |
| `issued_at`, `expires_at` | TIMESTAMPTZ; `expires_at > issued_at` | Server timestamps; actual lifetime/policy still undecided. |

**Decision D2 — Member 1:** finalize owner key type, account FK/deletion policy, customer-role mapping, and retention before executable DDL. If accounts are external, agree a stable issuer/subject mapping to a local customer record instead of a fictitious cross-service FK.

**Decision D3 — Member 8 + team:** agree kg/cm compatibility, currency, output scale/rounding, revision keys, effective-time behavior, expiry, and price locking versus revalidation. Use unconstrained NUMERIC provisionally to avoid inventing business precision; approve precision/scale before imposing bounded columns. Preserve the already rounded accepted value, never silently round it again in storage. Database checks must reject NaN/infinities as well as negative/zero quantities; a sign check alone is insufficient for PostgreSQL special numeric values. Zero fee is allowed only from an explicit approved rule.

Make quote data immutable after issuance: no updates to owner, inputs, fee/currency, or configuration references. Enforce through a narrowly privileged application role and/or an update-rejection trigger, with a separate controlled migration role. Consumed quote deletion is restricted. A changed input or renewed price produces a new quote, not an overwritten snapshot. Proposed supporting index: `(customer_id, issued_at)` for owned lookup/history; the primary key already supports confirmation locking.

### Confirmed parcels: retain `parcels`, add `parcel_confirmations`

| Field | Proposed type and constraint | Purpose |
| --- | --- | --- |
| `parcel_id` | BIGINT, primary key, FK to `parcels.id`, delete restricted | At most one confirmation record for a parcel. |
| `quote_id` | UUID, NOT NULL, UNIQUE globally, FK to `delivery_quotes.id`, delete restricted | At most one confirmed parcel per quote, across customers and retry keys. |
| `accepted_fee_amount` | NUMERIC, NOT NULL, finite and nonnegative | Explicit accepted fee snapshot. |
| `accepted_fee_currency` | VARCHAR(3), NOT NULL, same currency validation | Explicit accepted currency snapshot. |
| `confirmed_at` | TIMESTAMPTZ, NOT NULL | Acceptance/creation timestamp; not inferred from legacy creation time. |

The owner, pickup address, measurements, zones, and revision are retained through the mandatory immutable quote relationship; no duplicate owner column is needed. Ownership filtering must join to the quote. To enforce accepted fee/currency equality with the issued quote at the database level, propose `UNIQUE(id, quoted_fee_amount, quoted_fee_currency)` on quotes and a composite FK from `(quote_id, accepted_fee_amount, accepted_fee_currency)` to those columns. That composite FK can supply the quote FK above; a second standalone FK is unnecessary. Its supporting unique index is intentionally redundant with the ID primary key for referential-integrity purposes.

`parcels` retains its existing ID, tracking, names, receiver address, creation timestamp, and lifecycle status. Add `CREATED` to the Java enum and any database status check, retaining all existing states. Set `CREATED` explicitly for confirmed insertion; do not rename it to `PENDING`, require every later status to stay `CREATED`, or retroactively relabel old rows. Keep nonblank required participant/address values and tracking uniqueness. The quoted drop-off address must be copied into `receiver_address` by the transaction, not replaced from client input.

**Decision D4 — parcel owner + frontend + Member 1:** agree sender profile source and recipient name/phone creation fields. Sender/receiver names are already mandatory but absent from quote input. The current command must be extended safely before real creation. If recipient phone is required by the final contract, add a validated nullable-for-legacy field (or companion field) in that later change; do not infer a production phone format from test fixtures. Do not invent sender/recipient names to satisfy existing columns.

Minimal consumption state is the existence of `parcel_confirmations.quote_id`; avoid a redundant mutable consumed flag with independent truth. An explicit quote lifecycle, revocation/supersession, or saved response table can be added after policy agreement. Successful replay can reconstruct the original creation receipt from immutable confirmation/quote data and parcel ID/tracking, returning initial `CREATED` even if the live parcel has progressed. Tracking must be server-controlled and immutable. If exact response replay later needs more data, persist the creation receipt separately.

## 2. Existing rows and API compatibility

- Existing rows receive no fabricated quote, owner, fee, currency, or measurements. They simply have no confirmation companion row. Their IDs, tracking, `PENDING`/later states, and existing timestamp interpretation remain unchanged. Their ownership is unknown unless independently verified; never make them visible as another customer's history by assigning a placeholder owner.
- The additive tables require no bulk nullable delivery columns or synthetic backfill. The confirmation constraints apply only to actual confirmed records. A later legacy-import process needs its own verified provenance and must not masquerade as customer acceptance.
- Move API contracts to explicit DTOs before exposing relationships. Preserve existing read field names where feasible; do not serialize quote ownership/internal pricing metadata or create recursive entity JSON. Keep the new fields behind an explicitly agreed confirmed-delivery representation.
- New confirmed parcels introduce `CREATED` values to any shared listing/tracking response. Consumers must support that value or use an agreed versioned DTO. Adding the enum value is not automatically compatible with exhaustive frontend status handling. Do not silently map it to `PENDING`.
- Compatibility does not justify keeping the unauthenticated direct-create bypass. Protect/retire the legacy write route or make every supported customer write route invoke the same authenticated confirmation transaction. Replace entity binding so clients cannot set ID, status, tracking, owner, or fee. Restrict reads and agree a minimal public tracking DTO if public tracking is retained.
- Do not change old LocalDateTime timestamps to UTC instants by assuming a source timezone. New quote/confirmation timestamps use TIMESTAMPTZ; any historical conversion is a separate agreed migration.

## 3. One parcel per quote: proposed atomic transaction

`ConfirmedDeliveryStore` must become a real transaction boundary; a Java callback or JVM lock is not itself a durable guarantee.

1. Derive customer identity/role from Member 1. Begin a database transaction and lock the authoritative quote row for that owner (`SELECT ... FOR UPDATE` with ID and owner predicates). Missing/foreign quote returns the same not-found response. Recheck ownership inside this boundary, not only in the coordinator's current preflight check.
2. Look for its confirmation. If present, return the owned original creation result before expiry/repricing. If additional recipient fields are accepted, compare an agreed canonical request fingerprint and reject conflicting reuse. Quote uniqueness remains global even when a future client idempotency key differs.
3. For an unused quote, validate immutable details, expiry, and configuration applicability; run the existing confirmation decision against that same snapshot. Only `MayProceed` can reach insertion. Invalid/unavailable/unsupported/price-changed results create no parcel or confirmation. Issue/persist any replacement quote through the quote-issuance workflow and require renewed review.
4. Coordinate one immutable configuration revision for zone resolution and pricing. If configuration is in this database, lock/check the active revision consistently. If external, a local transaction cannot freeze it: Member 8 and product must agree a version-token/recheck or price-lock contract. Do not claim atomic current-price enforcement across independent stores.
5. Adapt the existing parcel-owned creation boundary to insert the parcel as `CREATED`, using its single tracking-generation implementation. Insert the confirmation and accepted fee/currency in the same transaction. Do not invoke the current legacy method that publishes immediately. All repositories must participate in the same transaction; no independent `REQUIRES_NEW` insert or in-memory replay cache.
6. Commit before returning success. A duplicate `quote_id` fails at the database constraint even if a caller misses locking. Roll back and recover the committed owned result in a new transaction. A tracking collision needs bounded transaction retry/new tracking, not an unconditional retry in an already-aborted PostgreSQL transaction.

Failure after parcel insertion but before confirmation must roll back both. Otherwise a bare parcel could survive without a unique quote link. Prevent direct confirmed writes outside this transaction; if a database-only guarantee against orphan confirmed rows is required, agree a deferred integrity trigger that requires a confirmation for newly inserted `CREATED` parcels. Ordinary application transactions plus quote uniqueness guarantee at most one correctly linked result, not protection against arbitrary privileged manual SQL.

**Decision D5 — backend/events owners:** add an outbox row in that same transaction before enabling production creation events. Suggested later fields: stable event ID, parcel ID, event type/schema version, payload, creation time, and delivery/retry metadata. Publish after commit with consumer deduplication. This is not implemented, not a claim of exactly-once delivery, and not required for the first quote-storage slice. Preserve the current event payload initially or agree a versioned change with the notification worker. The worker currently only logs recipient information.

## 4. Migration and deployment approach

**Decision D6 — team/database owner:** select a versioned migration tool and a single migration deployment owner. Neither Flyway nor Liquibase is currently configured. The following are proposed migration stages, not runnable migrations or fixed version numbers.

### Fresh database

1. Create a reviewed baseline migration for the current parcels schema, including identity sequence, unique tracking, required names/address/status, and the actual agreed status constraints. Preserve current timestamp semantics.
2. Add issued-quote storage after the Member 1 key contract and Member 8 revision metadata are approved. Add the confirmation table, accepted-price constraints, indexes, and status-check expansion in a subsequent slice when confirmed creation is ready.
3. Run the complete migration chain only against a disposable database first, then validate ORM mappings. Populate no production rates, zones, currencies, customers, or quotes as migration seed data.

### Existing database

1. A separately authorized operator must inventory schema, migration history, data quality, sequence ownership, and status checks, and prepare a recoverable backup/restore process. No shared database inspection or connection was performed for this proposal.
2. Compare that actual schema to the reviewed baseline. Baseline an existing nonempty schema only after verifying equivalence; do not replay the fresh parcels-creation migration over it or enable automatic baselining blindly. Repair drift through an explicit reviewed migration, not destructive recreation.
3. Apply additive tables/indexes and compatible constraint expansion. Inspect existing tracking uniqueness and status values before changing constraints. Plan lock duration and index creation strategy for real table sizes; no downtime/online-safety promise is made without that assessment.
4. Deploy code/DTO consumers that understand `CREATED` before allowing new confirmed records. Keep confirmed writes disabled until authentication, participants, mappings/rates, transaction/replay adapters, and event handling are integrated. Retain old statuses and do not delete historical data.
5. Prefer forward-compatible rollback: disable new writes and retain additive tables/data if code must roll back. Old binaries unable to decode `CREATED` are not safe rollback targets after those records exist. Rehearse recovery rather than dropping confirmed data.

### Hibernate risks

`ddl-auto=update` is not a migration history, backfill mechanism, or a guarantee that hand-designed checks/indexes match deployed schema. Startup can alter schema outside the reviewed rollout; the worker inherits the same setting and can race with an API instance or migration runner. Proposed follow-up: use migrations as schema owner and `ddl-auto=validate` (or deliberately disabled schema mutation) consistently for API, worker, and integration profiles. Do not leave automatic update enabled alongside managed migrations. Validate numeric mapping/precision and enum checks explicitly; inspect migration constraints in tests because ORM validation alone does not prove every CHECK/FK/index exists.

No configuration change is authorized or performed by this document.

## 5. Member integration contracts

| Owner | Needed contract and proposed adapter work |
| --- | --- |
| Member 1 | Canonical customer ID/type and account reference; authenticated customer role; sender profile; account deletion/retention; real implementation of `CustomerIdentityProvider`. Implement ownership/issued-quote queries scoped to that identity, without accepting body-supplied ownership. |
| Member 8 | Location mappings, ambiguity/coverage outcomes, rule keys, immutable shared configuration revision, approved rates, kg units, currency/scale/rounding, and effective-time policy. Implement `LocationZoneResolver` and `PricingRuleProvider`; expose metadata needed for quote persistence. Their current separate interfaces do not enforce a common revision. |
| Member 2 + parcel owner | Select additive companion design versus wide Parcel; add `CREATED` safely; preserve accepted price and input snapshots; adapt `IssuedQuoteLookup`, `QuoteOwnershipChecker`, `ConfirmedDeliveryStore`, and `createConfirmed()`; agree participant fields and the single creation transaction. |
| Frontend/events owners | Final DTO/error/decimal encoding, quote ID/expiry/review lifecycle, recipient fields and duplicate semantics; event/outbox compatibility and worker deduplication. |

Current confirmation result types need extension or an adapter to carry authoritative quote identity/owner/expiry/revision metadata inside the transaction. Do not treat a standalone `MayProceed` as proof of authenticated ownership or a lasting price reservation. Missing real providers must continue to return explicit unavailable results; do not fill gaps with production fixtures.

## 6. Smallest first implementation slice and tests

**Proposed first slice, after D2/D3 identity and metadata contracts are agreed:** implement issued-quote storage only. Add the approved migration framework/baseline and first quote-table migration, a persistable immutable quote snapshot, and owner-scoped insert/lookup adapters. Preserve `createConfirmed()` refusal, add no public endpoint, and leave parcels/confirmation/event writes disabled. This isolates storage/decimal/ownership decisions before touching fulfillment. If those contracts are not agreed, first implement only the snapshot/port contract and fixture tests; do not ship placeholder IDs, fake owners, or guessed revisions as production data.

Required tests for that slice, against disposable PostgreSQL only:

- Entire fresh migration chain; existing-schema baseline/upgrade rehearsal preserving every legacy parcel value and sequence; rerun with no pending migrations. Include a drift case that refuses unsafe automatic baseline.
- Quote round-trip of addresses, kg/cm decimals, amount/currency, UTC times, and revision metadata without rounding. Numeric scale-only differences must not become price changes. No guessed precision or currency default.
- Null/blank values, zero/negative/non-finite quantities, negative/non-finite amounts, invalid expiry, and immutable-field update attempts are rejected. Customer A cannot retrieve B's quote; unavailable persistence is not reported as not-found or zero fee.
- Confirm all shared services remain unused: issuing/reading a quote creates no parcel, tracking number, or event. Production configuration is absent in tests; mappings/rates/identities are isolated fixtures.

Later confirmation-storage tests must cover two independent transactions/service instances confirming the same quote, global quote uniqueness, accepted-price FK mismatch, rollback after parcel insert, replay after process restart/unknown commit result, expiry-before-first-use versus replay-after-expiry, altered recipient fingerprints, configuration races, and tracking collisions. Add actual security/legacy-endpoint tests with Member 1, and outbox/worker failure tests with the events owner. Existing synchronized-store unit tests do not establish any of these database guarantees.

This proposal creates no migrations, application changes, shared configuration changes, or database objects. No application, migration runner, database connection, or test suite was run to prepare it.
