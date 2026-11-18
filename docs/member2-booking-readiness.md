# Member 2 current booking readiness

Configuration snapshot below was recorded on 2026-11-10. Current code and test
status was rechecked on 2026-11-14. No Git merge, push, commit, or shared database
write was performed during this update.

## Current team integrations

The backend now wires `JdbcDeliveryPricingConfigurationProvider` to the V5 admin
zone/tariff tables. It reads active zones and rules, resolves whole comma/newline
address components case-insensitively, applies the documented kg bands and LKR
rounding policy, and fingerprints the loaded snapshot into the quote revision.
No rates or zones are seeded. A read-only shared-Neon inspection on 2026-11-14
confirmed Flyway V5 and both pricing tables; both tables have zero rows. The
provider therefore returns unavailable until administrators add approved zones
and tariffs.

Member 1's real customer login/session/role adapter and sender-profile adapter
remain unavailable. The existing identity provider fails closed; a frontend demo
token/localStorage role is not server authentication. Database role authentication
does not identify a customer making a booking.

## Actual local configuration, verified without printing credentials

| Part | Current state |
| --- | --- |
| Backend local.properties | Now targets the shared Neon database. The effective runtime credentials authenticated successfully in a verified-TLS, read-only probe and can read Flyway V5 and the empty pricing tables. Required quote-storage privileges were verified without writes. This file was not changed by this task. |
| API port | Backend is configured for 8080, matching the existing Vite proxy. |
| Schema management | Flyway remains disabled for ordinary startup, baseline-on-migrate is false, and Hibernate uses validate. The V5 pricing tables exist in shared Neon; no pricing rows are configured yet. |
| Delivery readiness | Persistence is disabled and no quote lifetime is supplied. These remain off/unset pending real integrations and the agreed API cutover. |
| Frontend local environment | Previously absent; now ignored .env.local contains only VITE_API_URL=/api. It contains no database settings or secrets. |
| Development request path | Browser /api -> Vite proxy -> local backend at 127.0.0.1:8080 -> Neon. The frontend never connects to PostgreSQL directly. |

Both processes still need to be running for interactive development: start the
backend from Backend and `npm run dev` from Frontend. For a normal backend start,
`./mvnw.cmd spring-boot:run` uses the root local.properties and the normal RabbitMQ
settings. Do not use arbitrary legacy create requests as a connectivity test:
legacy creation can write data. The safe repeatable diagnostic is
`powershell -NoProfile -File scripts/check-local-delivery-configuration.ps1`,
which only prints configuration classifications and performs a read-only query.
It uses the already prepared runtime libraries in target/migration-libs.

With the frontend API configured, login calls the backend auth API rather than
fabricating a demo session. The real customer auth/provider integration is not
available in the backend. Existing demo sessions can show a screen but cannot
authorize a booking. Production hosting will need a matching /api
reverse proxy or its own approved public HTTP API base; the Vite proxy is for dev.

## Completed independent feature work

Added an owner-protected confirmation lookup at /customer/recover-delivery, using
the existing GET /api/v1/customer/deliveries/by-quote/{quoteId}. No new backend
endpoint or database change was required. The customer explicitly enters the
quote reference or opens the prefilled link from an uncertain confirmation.

The receipt client validates the reference, string ID, tracking number, accepted
fee/currency, historical CREATED receipt status and timestamp. It uses GET only,
includes existing auth transport, and never submits a new booking. A separate
owned status lookup shows the actual current state, including CANCELLED. Failure
to read current status leaves it visibly unverified rather than treating the
historical CREATED receipt as current fulfillment state.

CreateDelivery now displays the quote reference for the customer to retain and
offers confirmation lookup in a new tab while an uncertain attempt stays frozen
on the original page. The lookup stores no recipient data or confirmation command
in localStorage/sessionStorage. Missing/foreign 404 results do not prove an earlier
submission failed; the UI offers another lookup or the original identical retry,
not an automatic replacement booking. Old responses are discarded after editing
the reference or leaving the page. Cancellation options appear only after the
current state is verified as CREATED/PENDING.

This provides receipt recovery when the customer retains the quote reference.
Automatic restoration of an unknown request after refresh remains a limitation:
if the original page/reference is lost, this screen cannot reconstruct the exact
recipient command or discover the unknown quote. Persistent account-scoped retry
storage and logout/session handling still require Member 1's real session contract.

The previous frontend source is backed up in ignored
`.local-backups/frontend-before-receipt-recovery/`. The application's test
configuration now clears VITE_API_URL **before module imports** as well, so auth
and shared HTTP modules cannot capture a developer's real API base from .env.local.

## Verification

- 113 frontend tests pass, covering strict receipt validation, customer routing,
  no automatic POST, missing/foreign outcomes, current cancellation state,
  unavailable auth, stale response handling and existing delivery behavior.
- Lint, strict TypeScript checking and the frontend production build pass.
- A clean backend test run passes 233 tests (36 opt-in/context tests skipped).
  The isolated runner passes 232 focused checks, including all 35 database integration tests.
  The real React HTTP case now creates and cancels one local fixture delivery,
  then looks up its historical receipt and verifies the current CANCELLED state.
  Backend row-count checks confirm recovery creates no extra delivery.
- Neon was inspected read-only; Flyway 1-4 remains successful, and the existing
  parcel is still PENDING. The normal runtime credential probe itself is read-only.
  No new tariff, demo identity, shared quote or booking was inserted.

The two HTTP cases skipped by ordinary frontend npm test are exercised separately
by the backend's disposable PostgreSQL runner, with test identities and prices.
These fixtures are not proof of real production authentication or approved fees.

## Exact requirements for a real booking

1. Member 1 supplies actual backend login/token/session verification, customer-role
   enforcement, a stable canonical customer key, CustomerIdentityProvider and
   CustomerSenderProfile. The sender name must come from the authenticated
   customer's real profile. Agree cookie/bearer and CSRF behavior with the frontend.
2. Member 8 supplies DeliveryPricingConfigurationProvider with an immutable
   revision, address/city-to-zone resolver and approved PricingRules, including
   tariff, supported coverage/weights, currency and rounding policy. **Update:**
   the local backend now has `JdbcDeliveryPricingConfigurationProvider` wired to
   the V5 admin tables and covered by unit/database tests. V5 is present in shared
   Neon, but active zones and tariffs are not configured. Remaining are team
   approval of the policy and admin setup of active zones plus the needed rates.
   No production rates are seeded.
3. The team approves a positive ISO-8601 quote lifetime, then supplies
   SWIFTDROP_QUOTE_VALIDITY. The existing test lifetime is only a fixture.
4. Coordinate the legacy API cutover and enable
   SWIFTDROP_DELIVERY_PERSISTENCE_ENABLED=true for the intended backend. This
   disables direct legacy POST /api/parcels and makes its reads customer-owned;
   fleet-wide staff and anonymous tracking consumers need their agreed routes.
   Do not toggle it merely to make an unavailable screen appear ready.
5. Sign in through real authentication, request a server quote, review/accept its
   fee, and confirm the same quote reference with recipient details. Verify the
   returned tracking/receipt and owned current status. No shared test booking was
   made in this task; use a separately approved test customer/route for that check.

The transactional outbox can queue an event while broker publishing is disabled;
a successful database booking does not establish notification/dispatch delivery.
Broker credentials, consumer deduplication and outbox publishing must be verified
separately before enabling SWIFTDROP_OUTBOX_ENABLED. Real browser cookie/CORS/CSRF
behavior and the operational cancellation/payment/audit policies remain team work.
