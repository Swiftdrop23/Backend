# Member 2: Delivery Request & Fee handover

Current implementation: server-issued quotes, explicit fee acceptance, atomic
parcel/confirmation/outbox storage, price-change reacceptance, expiry, owner-scoped
receipt/status lookup, identical confirmation retries and pre-pickup cancellation.
The TypeScript frontend also recovers a saved confirmation by quote reference and
checks its current status separately from the historical creation receipt.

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
V1-V4, rebaseline the shared database, or use Hibernate update.** Future schema
changes require new reviewed migrations. Operator backups/state remain local.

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
2. Member 8: DeliveryPricingConfigurationProvider snapshots with approved zones,
   rates, coverage/weights, currency/rounding and immutable revision policy.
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
