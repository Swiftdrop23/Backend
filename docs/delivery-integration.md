# Delivery Request and Fee: implemented integration and handoff

Current readiness update (2026-11-14): owner-protected saved-confirmation lookup
and current-state verification after cancellation are implemented. The backend
now wires `JdbcDeliveryPricingConfigurationProvider` to the V5 admin zone/rule
tables; automated tests cover its pricing behavior. A read-only shared database
inspection (2026-11-14) confirms V5 is applied and runtime SELECT access works,
but both pricing tables are empty. Real customer authentication and sender-profile
integration are still unavailable. A clean backend run passes 233 tests with 36 opt-in tests
skipped; the isolated PostgreSQL runner passes 232 focused checks including all
35 database integration tests. Frontend `npm test` passes 113 tests with two
opt-in HTTP tests covered by that runner. See [exact configuration and booking
requirements](member2-booking-readiness.md).

The updated read-only runtime configuration check and `scripts/smoke-neon.ps1`
also pass. They confirm the backend connects to shared Neon and can read V5
pricing tables; customer quote requests still return safe 503 responses because
customer auth and tariff rows are absent. No shared booking was created.

Current deployment update: baseline 1 and V2-V4 have now been applied to shared
Neon after backup/restore rehearsal. V4 protects confirmed Member 2 parcels only;
legacy-mode APIs are retained while delivery persistence is off. This update
supersedes older unconditional legacy-route retirement and pending-deployment
statements below. A later read-only inspection confirms V5 is also applied, with
empty pricing tables. See [verified deployment and remaining integrations](neon-deployment-report.md).

This is the current implementation status. Earlier plan/assumptions documents are retained as milestone history; statements there that persistence/endpoints or the pricing adapter are absent are superseded by this document. V5 tables exist in shared Neon but no zones/tariffs have been entered. The latest inspection and runtime permission check were read-only; no data was written. See [inspection results and pending rollout](neon-inspection-results.md).

## Implemented flow

- The frontend customer form sends full pickup/drop-off addresses, decimal-string kg weight and cm dimensions to the quote API. A successful server quote is persisted with its owner, immutable inputs, resolved zone pair, configuration revision, amount/currency, and expiry. Recipient details are sent only during confirmation.
- The UI displays the actual server amount/currency, requires explicit acceptance, and invalidates quotes on edit. Aborted/late quote responses cannot restore stale prices. Expired quotes cannot be submitted as new confirmations.
- Confirmation locks the authoritative owner-scoped quote row in PostgreSQL, checks expiry for unused quotes, revalidates details/pricing, and creates only after `MayProceed`. A changed amount or currency returns a persisted replacement quote with HTTP 409; the UI clears acceptance and requires a new confirmation. There is no fallback production tariff.
- One transaction includes `CREATED` parcel insertion, confirmation linkage/accepted fee/recipient details, and the creation-event outbox row. The existing parcel-owned tracking implementation is retained. The global unique quote link prevents two linked parcels for one quote; completion history cannot be updated/deleted through ordinary DML. Recognized rolled-back SQL uniqueness conflicts retry the whole transaction up to three attempts; unknown commit outcomes are not automatically retried.
- Same-owner/same-canonical-recipient retries return the original receipt before repricing or expiry checks. Different recipient details conflict. Foreign owners cannot retrieve quotes, receipts, or parcel rows. On an uncertain creation response, the UI freezes the original request and offers only the identical retry; it does not automatically re-quote or fabricate success.
- The public city/weight form calls a separate indicative-estimate API. It creates neither a quote nor a parcel and does not invent dimensions. A city must actually resolve through Member 8's provider; input validity is not proof of coverage.

## HTTP contract now implemented

Customer cancellation is implemented separately from creation; see
[delivery-cancellation.md](delivery-cancellation.md) for the screen/API,
transaction and ownership behavior, V4 migration, tests, and provisional
pre-pickup/terminal-state policy requiring parcel-owner agreement.

Paths below include the `/api` base. JSON quantities and money use decimal strings; identifiers are opaque. Creation IDs are returned as strings to preserve Java Long precision in JavaScript. Dates are explicit ISO UTC strings.

| Method/path | Behavior |
| --- | --- |
| `POST /api/v1/delivery-estimates` | `{pickupCity, dropoffCity, weightKg}` -> `{fee:{amount,currency}, indicative:true}`; no booking. |
| `POST /api/v1/customer/delivery-quotes` | Existing `DeliveryQuoteRequest` shape -> 201 `{quoteId, fee, expiresAt, pricingVersion}`. Requires real customer identity and enabled persistence. |
| `POST /api/v1/customer/deliveries` | `{quoteId, recipient:{name,phone}}` -> 201 `{deliveryId,quoteId,trackingNumber,status:"CREATED",fee,createdAt}` after commit; same request safely replays. |
| `GET /api/v1/customer/deliveries/by-quote/{quoteId}` | Owned persisted creation receipt, or 404. |
| `GET /api/v1/customer/deliveries/track/{trackingNumber}` | Owned current state as `{trackingNumber,status}`; foreign, missing and ownerless legacy rows are 404. No recipient/address/entity fields. Member 2's cancellation UI uses this endpoint. |
| `POST /api/parcels` | 410 `LEGACY_CREATION_DISABLED`; entity binding cannot bypass confirmation. The old service create method also refuses direct writes. |
| `GET /api/parcels`, `GET /api/parcels/track/{trackingNumber}` | Authenticated, owner-filtered confirmed parcels using the existing entity response fields; unknown/foreign tracking is 404. |

Errors contain `code`, safe `message`, and optional `fieldErrors`. Validation is 422; malformed JSON/decimals are 400; unauthenticated is 401; missing/foreign quote is 404; expiry/changed price/changed recipient are 409; missing integrations/storage are 503. A price-change response includes `revisedQuote`, which is actually issued and persisted. A POST storage failure reports `OUTCOME_UNKNOWN`; retry the same reference/details or retrieve its receipt. No raw SQL, connection details, or exception stack is returned.

The current duplicate identity is quote + owner + canonical recipient name/phone. There is no separately implemented client `Idempotency-Key` header contract; older drafts proposing it remain proposals. Outer whitespace is stripped, but case/internal spaces/phone formatting remain significant. Recipient format and normalization still require team agreement. Quoted addresses/measurements cannot be replaced in a confirmation body.

## Persistence and compatibility

Delivery error advice is explicitly scoped to delivery controllers and the
existing parcel controller. It does not translate exceptions from other members'
authentication, dispatch or other controllers into Member 2's error contract.

### Cross-team API handoff (breaking changes; agreement required)

| Existing consumer | Impact and required coordination |
| --- | --- |
| Parcel owner / old creation clients | `POST /api/parcels` always returns 410, including when delivery persistence is disabled; `ParcelService.create` also refuses. Migrate callers to issued-quote confirmation after authentication/pricing are ready. There is no temporary unauthenticated write fallback. |
| Dispatch, courier and admin screens | Existing parcel GET routes now return only an authenticated customer's confirmed rows. They cannot serve fleet-wide lists or historical ownerless parcels. Agree separate authorized staff reads with the parcel/auth owners before enabling those screens. |
| Tracking consumers | Anonymous tracking is no longer supported by the existing route. Unknown/foreign tracking is 404; legacy rows remain stored but hidden. Agree a privacy-safe public tracking contract separately if required. |
| Worker and older backend binaries | Event fields/routing remain unchanged, but consumers of parcel status must recognize CREATED. Upgrade status-aware consumers before enabling writes; enable the outbox only after broker verification. Older binaries must not be used as a blind rollback after CREATED rows exist. |

Member 2's frontend now uses the versioned customer status lookup and no longer depends on shared legacy parcel reads. No other in-repository frontend callers of the legacy parcel endpoints were found during review; this does not establish compatibility for other members' branches or external clients. These API restrictions are already implemented security behavior, while the replacement staff/public contracts and rollout order still require team agreement. The new minimal read does not resolve the legacy compatibility decision or authorize staff access.

The independent Member 2 flow now covers public estimates, delivery input, review/acceptance, confirmation/success and pre-pickup cancellation. Customer history and live-tracking dashboard entries remain other module placeholders; they are not implemented by this feature. Production completion still requires verified Member 1 identity/profile integration, approved Member 8 configuration, authorized migration/rollout, and live browser/broker verification. Cross-refresh uncertain-request recovery remains an explicit limitation: defining account-scoped storage and logout/session handling must accompany that UX, rather than persisting recipient details under the existing demo session.

The confirmation persistence boundary rejects calls inside an existing transaction before running any decision or writes. It owns the complete transaction, returns a receipt after commit, and can retry a recognized uniqueness rollback in a fresh transaction. Call it outside a caller-owned transaction; wrapping it in a service-level transaction is unsupported and tested to fail before creation.

- `V1__parcel_baseline.sql`: creates the reviewed legacy parcels layout for a fresh database. Never replay this over a nonempty unmanaged schema.
- `V2__delivery_quotes_confirmations_and_outbox.sql`: adds immutable issued quotes, unique confirmation linkage, accepted-price foreign key, explicit recipient/contact history, outbox, `CREATED` support, and lossless widening of name/address columns to TEXT. No owner or fee is invented for historical parcels.
- `V3__protect_confirmation_history.sql`: prevents completed-link deletion and adds the pending-outbox index.
- `V4__guard_delivery_cancellation.sql`: guards cancellation and prevents reopening cancelled parcels or resetting pickup history to a pre-pickup state; no existing rows are rewritten.
- Legacy IDs, tracking values, statuses, and historical LocalDateTime values are retained. Legacy rows have no confirmation/owner and are therefore not exposed as a customer's history. This is a deliberate security change, not a promise that old unauthenticated consumers continue unchanged. Consumers must support the new `CREATED` status.
- API customer IDs are stable opaque TEXT values until Member 1's actual customer schema/type is agreed. No fictitious accounts/FKs are created. Consumed quote links and accepted amount/currency have real PostgreSQL foreign keys; quote and confirmation update triggers preserve accepted history. Owner/account deletion and retention policy remain to agree.
- Explicit SQL stores unrestricted NUMERIC with finite/positive/nonnegative checks, preserving BigDecimal values without an invented monetary scale. Currency/rates/rounding come from the supplied pricing snapshot; migrations seed none.
- `ddl-auto` is now `validate`, including the worker's inherited settings. Flyway is opt-in and automatic baselining is disabled. Datasource settings use environment references with empty defaults, optionally overridden by ignored local.properties in the process working directory. No shared connection is embedded as a fallback. Missing database configuration causes startup refusal.

For an existing database, an authorized owner must first verify/backup the actual schema and compare it with V1, reconcile differences (including the named status constraint), then deliberately baseline at version 1 and apply later migrations. This procedure was rehearsed only on an isolated synthetic legacy schema. Never turn on automatic baseline-on-migrate to skip verification. Newer code must understand `CREATED` before writes are enabled; old binaries are not safe rollback targets once such rows exist.

## Runtime switches and missing team integration

For local development, run from the Backend repository root (or set that as the
IDE working directory). `spring.config.import=optional:file:./local.properties`
loads local settings when present and tolerates their absence. The root file is
ignored by Git and must remain untracked. It may supply standard datasource
properties; no local secrets belong in this document or committed configuration.
Migrations remain disabled by default, automatic baselining stays disabled, and
Hibernate only validates the schema. Local properties, environment variables or
launch arguments can override defaults, so review migration/schema overrides
before authorizing a connection. Schema incompatibility requires coordination
with the migration owner rather than enabling automatic schema updates.

All are configuration names, not stored secret values:

- `SWIFTDROP_DB_URL`, `SWIFTDROP_DB_USER`, `SWIFTDROP_DB_PASSWORD`: operator-supplied datasource configuration. Do not point local/test runs at the shared Neon database.
- `SWIFTDROP_MIGRATIONS_ENABLED`: defaults false; enable only under a designated migration owner against an approved target.
- `SWIFTDROP_DELIVERY_PERSISTENCE_ENABLED`: defaults false; endpoint readiness switch after migrations and integrations.
- `SWIFTDROP_QUOTE_VALIDITY`: required positive ISO duration before issuing a quote; no production lifetime is invented.
- `SWIFTDROP_OUTBOX_ENABLED`: defaults false. Opt-in scheduled dispatch uses existing exchange/routing/payload and broker confirms/returns. Do not enable without an approved broker setup.
- `SWIFTDROP_RABBITMQ_USER`, `SWIFTDROP_RABBITMQ_PASSWORD`: operator-supplied broker credentials, with blank application defaults. Compose also requires explicit database and broker credentials instead of embedding them. Existing Compose database initialization variables apply only to new volumes: changing these values does not rotate credentials in an existing volume. Coordinate rotation separately; do not delete a volume to resolve it.

Both repositories ignore local `.env` files while retaining placeholder-only `.env.example` templates. Spring Boot reads environment variables, not `.env` automatically. Removing existing credential literals from the working tree does not remove them from Git history; the credential owner must assess rotation before sharing history.

**Member 1:** implement `CustomerIdentityProvider` from a verified server principal with customer-role checks and stable customer ID, plus `CustomerSenderProfile` for a real sender display name. Supply real token/cookie validation, lifecycle/retention, CORS and CSRF policy as appropriate. No JWT parser, demo user, body-supplied role, or permissive authentication was introduced. Missing identity returns `AUTHENTICATION_UNAVAILABLE`; missing sender profile prevents creation. The pre-existing frontend demo session is still only a UI mock and is never accepted by the backend as proof of identity.

**Pricing configuration:** `JdbcDeliveryPricingConfigurationProvider` now reads one immutable revision of active zones and destination tariffs from V5. The current documented policy uses kg bands Small [0,2), Medium [2,10), Large [10,30), `baseFee + feePerKg * actualWeight`, and LKR rounded HALF_UP to two decimals. The team must approve that policy and admins must enter active zones/areas and tariffs. No rates are seeded. Missing V5 or missing tariffs returns unavailable. Configuration revision fingerprints the loaded active zones and tariffs; a separate selected-rule ID/history service remains a future policy choice.

**Provisional pricing policy:** confirmation recalculates and compares current amount/currency. It permits an unchanged price even if a revision changed. A configuration change after calculation is not atomically frozen by a local quote-row lock; before production, agree whether immutable revision acceptance, an active-revision lock/check, or a price guarantee until expiry is required. Expiry is checked before first confirmation; a completed receipt replays after expiry. These are explicit implementation choices, not claims of settled production policy.

**Events/worker owner:** outbox insertion is transactional; the dispatcher is at least once and uses a stable message ID across retries. The existing `ParcelCreatedEvent` fields and queue/exchange keys are unchanged, so the current logging listener remains structurally compatible. Real broker routing/ACK behavior was not tested. Add consumer deduplication before email/SMS side effects, and agree dead-letter, backoff, monitoring and retention. The dispatcher currently handles five rows per pass and holds row locks while awaiting bounded broker confirmation; this is a practical initial dispatcher, not a throughput or exactly-once guarantee.

## Local validation and limits

Backend `feature/delivery-request` now includes leader commit `778484e` by
fast-forward. The optional local-properties import and broader ignore rule are
reconciled with Member 2's environment references, Hibernate validation and
disabled-by-default migration/delivery switches. The pre-integration preservation
stash is retained; no Member 2 project commit was created.

The preceding migration review describes the V1-V4 deployment. A later read-only
inspection confirms V5 is present in shared Neon. Do not rerun the historical
V1-V4 baseline/apply workflow. Future schema changes require a new reviewed
migration and an approved owner-role deployment.

Fresh branches still expose no real backend customer authentication/profile
adapter. The frontend's existing demo login remains UI scaffolding and is never
proof of server identity. The pricing adapter is present; production prices still
require approved zone and tariff rows.

Run `scripts/test-delivery-postgres.ps1` from the backend. It initializes/reuses only a marked cluster under `target/delivery-postgres`, starts loopback port 55439, uses only `swiftdrop_member2_test`, runs the focused suite, and stops that cluster in `finally`. It never reads a datasource URL from environment/application settings for the test target. An already-running or unmarked cluster is not adopted. PostgreSQL 18 binaries are required at the script's declared local path; adjust that path deliberately for another workstation. This test user has trust access only to the disposable loopback cluster, not team credentials.

The database suite requires both an explicit system-property opt-in and the test-cluster marker. The old empty context-load scaffold is disabled so an ordinary Maven test run cannot accidentally inherit a developer datasource; actual context/migration/transaction behavior is tested by the isolated suite. Other unit tests remain database-free. The opt-in database suite starts a loopback-only embedded Spring HTTP test server on a random port. It does not start an application against shared settings, Docker, or a real RabbitMQ service. Its two HTTP UI cases additionally require Node/npm and installed dependencies in the sibling Frontend repository.

Frontend: the delivery screens/client are now typed and reconciled with team main b03b2c4's role-route/shared-component structure. Use `.env.example` as the local API-base template; Vite proxies `/api` to the local backend. No backend/DB secrets belong in frontend variables. `npm test` isolates its API base and mocks requests; lint/typecheck/build pass. The delivery client attaches an existing bearer token when present and includes cookie credentials, but the auth owner must finalize transport. Missing API configuration returns unavailable without any mock fee or success. See the frontend's `docs/member2-reconciliation.md` and [migration/API review](neon-migration-review.md).

Verified paths include real PostgreSQL fresh/legacy migrations, explicit baseline adoption, immutable history, exact accepted fees, owner filtering, expiry/replay, concurrent transactions, rollback after parcel/outbox failure, uniqueness-conflict retry, and outbox retry bookkeeping with a mocked broker. Frontend tests cover connected review/acceptance, changed-price reacceptance, uncertain-response retry, double-click protection, stale responses, expiry and field mapping. The opt-in suite also drives actual React DOM components and the delivery client over loopback HTTP into Spring and isolated PostgreSQL, covering quote/confirm/cancel and explicit unavailable outcomes without mocked requests. These use only test identity/pricing fixtures. A real browser session with real Member 1/8 providers or a broker remains unverified. Page-local retry state does not yet survive a browser refresh; authenticated receipt recovery UX and stable cross-session request recovery remain product/auth integration work.
