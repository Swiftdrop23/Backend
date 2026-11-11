# Confirmed delivery creation: safe milestone and integration gaps

## Implemented internal workflow

`ConfirmedDeliveryService.create(quoteId)` obtains identity from mandatory `CustomerIdentityProvider`, checks authoritative quote ownership, then enters `ConfirmedDeliveryStore.executeOnce`. The caller supplies no customer ID, amount, status, tracking, or replacement delivery details. There are no production authentication/ownership/store implementations or permissive defaults. A real adapter must authenticate a customer role and derive identity from the principal; test identities live only in tests.

Within the store boundary, an existing successful confirmation is replayed for its owner before quote lookup/repricing. Otherwise the existing `QuoteConfirmationService` revalidates the server-issued details and current quote. Only `MayProceed` invokes `ConfirmedParcelCreation.createConfirmed`. All invalid/missing/unavailable/unsupported/price-changed decisions return without invoking parcel creation. Missing and foreign quotes share the not-found outcome. Authentication, ownership, store, and parcel unavailability remain distinct outcomes.

The command preserves owner, quote reference, validated addresses/measurements, accepted BigDecimal amount/currency, and the report's intended initial `CREATED` state. Successful results retain that full command and the parcel receipt for replay. `CREATED` here is an internal creation contract, not a new JPA status or an assertion that a real parcel was saved. Recipient/contact validation and accepted-request fingerprinting are future work before extending the request beyond a quote reference.

## Exact existing-model gap and safe adaptation

`ParcelService` now implements the internal `ConfirmedParcelCreation` boundary. Its new method explicitly returns `UnsupportedModel` without generating tracking, saving, or publishing. Its existing `create(Parcel)` method and sole tracking-number generator are retained; no second generator is introduced.

The shared model cannot yet satisfy the report:

- `ParcelStatus` has `PENDING`, `PICKED_UP`, `IN_TRANSIT`, `OUT_FOR_DELIVERY`, `DELIVERED`, and `CANCELLED`, but no `CREATED`. `Parcel.onCreate()` falls back to `PENDING`. Substituting that value would misrepresent the intended state.
- `Parcel` has no authenticated-customer/quote link or accepted fee/currency fields.
- It has only the receiver address, not pickup address, parcel weight, or dimensions.
- Its required sender/receiver names are not available from the quote snapshot. The frontend draft collects recipient name/phone at creation; the current identity boundary supplies only a trusted customer identifier, not a sender profile. No fabricated names are used.

These gaps require coordinated parcel-owner model/schema and participant-input decisions. This milestone intentionally does not change `Parcel`, `ParcelStatus`, shared configuration, or event contracts. No actual confirmed parcel is currently created through the real adapter. Successful creation tests exercise the coordinator with a capable test-double creation boundary, while an actual `ParcelService` unit test verifies refusal and zero repository/publisher interactions.

## Duplicate prevention: contract and tested scope

The persistence boundary serializes work per quote, returns the original successful owner's receipt, and stores only successful outcomes. Duplicate reference confirmation is the provisional idempotency scope; no client idempotency header or new request payload contract is invented. Ownership is checked before replay to prevent cross-customer disclosure. A synchronized in-memory store exists only inside the tests; it verifies sequential and simultaneous retries invoke creation once. It is not durable and cannot roll back an external write.

A production database guarantee still requires all of the following:

1. Unique one-parcel-per-issued-quote constraint across customers/keys, plus quote-row locking or equivalent conflict handling across processes.
2. One transaction covering authoritative owner/eligibility checks, quote consumption, `CREATED` parcel and accepted-fee persistence, and saved replay outcome. The same quote must not be reassigned or altered between ownership validation, lookup, and consumption.
3. Consistent quote/rule versions, expiry/price acceptance, and protection against configuration changes between revalidation and commit. The earlier `MayProceed` result alone is not a durable authorization or price reservation.
4. Atomic failure handling: rejection/model gaps/unavailability do not consume the quote; partial writes and uncertain commit results require recovery rather than blindly retrying creation. Replaying an already completed confirmation should precede expiry/repricing. Define retention and request fingerprints if recipient or other mutable creation fields are added.
5. Tracking uniqueness and collision recovery using the existing parcel-owned generation boundary. Real authentication/ownership and migration/integration tests must be completed before enabling any endpoint.

No durable idempotency or reliable publication is claimed. Existing legacy parcel creation still sends its event before database commit and is not gated by this new coordinator. It remains a separate integration risk; protect/adapt the existing endpoint before making confirmed creation available. Event reliability/outbox changes are not part of this milestone.

## Provisional decisions and remaining work

The identity identifier type, ownership adapter, store API/transaction design, and quote-reference idempotency scope are provisional. `CREATED` and accepted fee preservation reflect the supplied report requirements, but their persistence schema and event compatibility need parcel-owner agreement. Add real participants/identity-profile fields only after agreeing the creation contract. Member 8's mapping/rule providers, authenticated quote storage/issuance, expiry/consumption, renewed review, and production creation integration remain outstanding. Existing plan and earlier assumptions documents are preserved.
