# Member 2: Delivery Request & Fee handover

Current implementation: server-issued quotes, explicit fee acceptance, atomic
parcel/confirmation/outbox storage, price-change reacceptance, expiry, owner-scoped
receipt/status lookup, identical confirmation retries and pre-pickup cancellation.
The TypeScript frontend also recovers a saved confirmation by quote reference and
checks its current status separately from the historical creation receipt.

## Current integration boundary (checked 2026-11-14)

The backend now wires `JdbcDeliveryPricingConfigurationProvider` to the V5 admin
zone and tariff tables. The adapter, quote flow and isolated database/API booking
flow pass their automated checks. It uses configured active zones/rates only; no
production fee is seeded. The latest read-only shared-Neon inspection (2026-11-14)
confirms Flyway V5 and both pricing tables are present. `delivery_zones` and
`delivery_pricing_rules` currently contain zero rows, so the provider correctly
returns pricing unavailable. The runtime role can read both pricing tables.
No zone or fee data was written during inspection. The updated read-only config
check passes, and `scripts/smoke-neon.ps1` starts the backend against Neon in
read-only mode: health is UP, legacy list/tracking work, and customer quote gates
return the expected safe 503s for missing auth/pricing. No booking was submitted.

Customer authentication and the sender-profile adapter remain fail-closed
integration points for Member 1. The later connection should implement
`CustomerIdentityProvider` from the verified customer principal and
`CustomerSenderProfile` from that same account; it should not change delivery
ownership or accept a client-supplied customer ID. No real login or shared booking
was verified.

The UI can be demonstrated with isolated fixtures. A real customer quote and
confirmation require the backend, real customer authentication, V5 and approved
active tariffs, a team-approved quote lifetime, and the coordinated persistence
cutover. For the current pricing rules, 12 kg is in Large [10,30); 30 kg and above
are unsupported. The configured area must appear as a whole comma/newline-delimited
address component (for example `Colombo`, not `colo`).

## Run locally

Use Java 21 and the sibling Frontend repository. Put datasource settings in
ignored `local.properties` using `local.properties.example`, or supply the
SWIFTDROP_DB_URL/USER/PASSWORD environment variables with no local override. Never
commit filled credentials. Start from the Backend root:

```powershell
.\mvnw.cmd spring-boot:run
```

The API listens on 8080. Frontend uses VITE_API_URL=/api and its Vite proxy. Keep
Hibernate at validate, Flyway off for ordinary startup, delivery persistence off,
and outbox publishing off until their rollout decisions are ready. Legacy parcel
creation retains the team's existing RabbitMQ dependency; approved Member 2
confirmation instead queues an outbox event in its database transaction.

## Neon and compatibility

Shared Neon was explicitly baselined at 1 and migrated through V2-V4 after a real
backup restore and exact local rehearsal. Original parcel data and identity were
preserved. New tables are delivery_quotes, parcel_confirmations and delivery_outbox;
parcel name/address fields are TEXT and CREATED is an allowed status. V4 protects
confirmed Member 2 parcels only, retaining legacy status flows. **Do not edit
V1-V5, rebaseline the shared database, or use Hibernate update.** V5 adds
delivery_zones and delivery_pricing_rules; read-only inspection confirms V5 is
applied, but both pricing tables are empty. Future schema changes require new
reviewed migrations. Operator backups/state remain local.

With delivery persistence off, legacy parcel creation/list/tracking work for
legacy records only; confirmed customer rows are excluded. Enabling persistence
switches creation to quote confirmation (legacy POST returns 410) and legacy reads
to customer ownership. Coordinate that cutover with staff/public API consumers.

## Verification

```powershell
.\mvnw.cmd test
powershell -NoProfile -File scripts/test-delivery-postgres.ps1
.\mvnw.cmd -DskipTests package
```

The isolated suite requires local PostgreSQL 18 binaries (the script's default
Windows installation path), Node/npm and installed sibling Frontend dependencies.
It uses a marked loopback cluster and recreates only its fixed disposable test
database, never Neon. It also drives real React HTTP requests into Spring/local
PostgreSQL. Ordinary Maven tests intentionally skip that opt-in suite and the old
empty context scaffold. Identity/pricing fixtures exist only in test code.

Latest local verification on 2026-11-14: clean `mvnw.cmd test` passed 233 tests
(36 opt-in/context tests skipped); `scripts/test-delivery-postgres.ps1` passed
232 focused checks, including all 35 PostgreSQL integration tests; sibling
`npm test` passed 113 frontend tests (2 opt-in HTTP tests run through the isolated
backend runner).

After packaging, operator scripts prepare their own runtime library cache from
the JAR. `scripts/check-local-delivery-configuration.ps1` checks local config and
database permissions read-only; `scripts/smoke-neon.ps1` starts/stops temporary
loopback servers with read-only database connections. These require separately
provided ignored local settings and never print credentials. Do not use ordinary
legacy POST creation as a shared connectivity test.

## Remaining work before a real booking

1. Member 1: real login/token/session validation, CUSTOMER role enforcement, stable
   customer key, CustomerIdentityProvider and CustomerSenderProfile adapters;
   agree bearer/cookie and CSRF transport. Database login/demo sessions are not
   customer authentication.
2. Pricing integration: V5 is applied and Member 8's admin zone/rule tables are
   now adapted by
   `JdbcDeliveryPricingConfigurationProvider`. The documented policy is active pickup
   coverage plus destination-zone tariff, using weight bands Small [0,2), Medium [2,10)
   and Large [10,30) kg and `baseFee + feePerKg * actualWeight`, LKR rounded HALF_UP
   to two decimal places. A configured area must be an exact comma/newline-delimited
   address component; ambiguous/uncovered locations and missing tariffs are rejected.
   The server fingerprints each pricing snapshot into the issued quote revision. Admins
   must create active zones and all required tariffs; no production rates are seeded.
3. Team: approve a positive ISO-8601 quote lifetime and supply
   SWIFTDROP_QUOTE_VALIDITY; coordinate the legacy API cutover, then enable
   SWIFTDROP_DELIVERY_PERSISTENCE_ENABLED for the intended server.
4. Run a real-browser end-to-end booking with an approved test customer/route:
   login -> quote -> review/accept -> confirm -> receipt/current status -> cancel
   before pickup. Check ownership, pricing changes, expiry and uncertain retries.
   No shared booking was inserted by the automated checks so far.
5. Verify RabbitMQ, consumer deduplication and outbox publishing before enabling
   SWIFTDROP_OUTBOX_ENABLED. Notification/dispatch delivery, cancellation financial/
   notification/audit policy and automatic cross-refresh retry recovery remain
   team integrations; receipt lookup currently requires a retained quote reference.

See [booking readiness](member2-booking-readiness.md) for details and
[deployment/recovery evidence](neon-deployment-report.md) for the applied migration.
