# Member 2 lecture demo: delivery request and fee

## What this part delivers

Member 2 implements a customer delivery request that gets a server quote before
the customer confirms. The customer reviews and accepts the fee; confirmation
stores the parcel, confirmation receipt, and outbox event in one database
transaction. The API supports safe identical retries, owner-scoped receipt and
current-status lookup, quote expiry and price-change reacceptance, and
pre-pickup cancellation.

The frontend includes public fee estimates, customer delivery details and fee
review, confirmation, cancellation, and saved-receipt recovery. The quote
reference lets a customer check an uncertain confirmation without submitting a
second booking.

The backend now reads active V5 admin zones and destination tariffs through
`JdbcDeliveryPricingConfigurationProvider`. The policy implemented there is
Small [0,2), Medium [2,10), Large [10,30) kg; `baseFee + feePerKg * weight`;
LKR with two decimal places and HALF_UP rounding. Location matching requires a
configured area as a comma/newline-separated address component. Uncovered,
ambiguous, or untariffed requests do not get a price.

## Safe classroom verification

From the Backend root, run the isolated database suite:

```powershell
powershell -NoProfile -File scripts/test-delivery-postgres.ps1
```

It starts a marked PostgreSQL cluster on loopback port 55439, recreates only its
`swiftdrop_member2_test` database, exercises the real database migration and
HTTP integration cases, then stops the cluster. It does not connect to or write
to the shared Neon database. Test identities, routes, and prices are fixtures,
so this demonstrates the flow mechanics rather than production login or
approved tariffs.

From the sibling Frontend directory, run the browser component/API tests:

```powershell
npm test
```

Current verified results: 232 isolated backend checks passed, including all 35
database integration checks; 113 frontend tests passed and 2 opt-in HTTP tests
were skipped by ordinary `npm test` (they run through the isolated backend
runner).

## Suggested five-minute explanation

1. Show the customer quote and fee review screens. Explain that seeing a fee
   estimate is not the same as placing a delivery.
2. Walk through quote issuance, fee acceptance and idempotent confirmation.
   Point out that the server rechecks the quote and saves the delivery,
   confirmation, and outbox event atomically.
3. Show the receipt recovery path and separate current-status lookup. Explain
   that a historical `CREATED` receipt is not treated as proof of current
   fulfillment status.
4. Show cancellation before pickup and mention ownership checks, expiry,
   price-change reacceptance, and retry handling.
5. Run the isolated suite and show the passing database/API checks. State that
   these use fixtures and do not create a shared or real customer booking.

## What is still required for a real customer booking

- Member 1's real login/session verification, CUSTOMER authorization, stable
  customer identity, sender profile adapter, and agreed bearer/cookie/CSRF
  behavior. The current unavailable identity provider fails closed; frontend
  demo tokens are not server authentication.
- Team-approved live tariffs and active V5 zones, a positive quote lifetime,
  and coordination of the legacy API cutover and delivery-persistence flag.
- A real-browser run with an approved test customer and route, then separate
  RabbitMQ/outbox consumer verification before publishing is enabled.

Until those inputs exist, present this as the completed Member 2 delivery,
pricing integration adapter, and isolated booking-flow verification. Do not
describe it as a production login or a real shared booking.
