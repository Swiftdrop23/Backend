# Quote confirmation decision: provisional contract

This milestone adds `QuoteConfirmationService.evaluate(quoteId)`, an internal read/recalculate/compare decision only. All policies below remain provisional pending team agreement. Existing plan, pricing, and quote application documents are preserved.

## Trusted inputs and boundaries

- The decision accepts only an opaque quote reference. It accepts no client amount, currency, customer ID, or replacement delivery details as evidence of an issued quote.
- Mandatory `IssuedQuoteLookup` supplies the server-issued details and previously presented amount/currency. A future persistence adapter must retrieve authoritative immutable snapshots, scoped to the real authenticated caller. Missing and inaccessible quotes both return `NotFound`; retrieval unavailable is a separate outcome. No database implementation, authentication shortcut, or permissive production lookup is installed. Unit-test lookups are fixtures only.
- Details come from that server snapshot and are passed through the existing `DeliveryQuoteService` on each successful lookup, repeating address/parcel validation, zone resolution, and current pricing. Changes to addresses, dimensions, or weight require a newly issued quote; this operation cannot substitute client details. Even invalid historical/stored details are rejected by domain validation before pricing.

## Decision policies

- Missing/blank quote references return structured `quoteId` validation errors. Missing/inaccessible issued quotes, unavailable retrieval, invalid delivery details, unavailable zones/pricing, and unsupported locations/routes/weights have explicit non-success outcomes. Unexpected provider/configuration errors continue to propagate instead of being mislabeled as a changed price or unsupported coverage.
- Compare the final server-calculated BigDecimal amounts numerically (`compareTo`), ignoring representational scale differences; compare currency exactly. Any amount increase, decrease, or currency change returns `PriceChanged` with the revised transient quote for renewed customer review. No conversion or tolerance is assumed.
- Matching amount and currency returns `MayProceed` with validated server-issued details and current quote. This only establishes pricing eligibility at evaluation time: it is not authentication, authorization, customer acceptance proof, a reservation, or permission to skip final creation safeguards.
- A revised quote is not automatically saved, accepted, or substituted for the old quote. A future issuance workflow must persist/bind the revised quote to its owner and details before renewed confirmation. The current quote service has no issued-quote storage; persistence integration is deliberately pending.

## Remaining work before parcel creation

Agree and implement real authenticated ownership, quote IDs/storage and issuance, immutable input and pricing-version snapshots, expiry/consumption rules, stale-configuration policies (including unchanged amounts after a revision), and renewed-review acceptance. Coordinate consistent zone/rule revisions with Member 8.

Integrate this decision with atomic quote consumption, idempotency/duplicate confirmation, and concurrent pricing/creation checks. A rate can change immediately after evaluation; `MayProceed` is not a durable guarantee. Repeated evaluation currently repeats the decision and does not consume a quote. No expiry duration, lock policy, production status, rates, or currency are invented.

The later creation step must use the approved parcel-owner boundary, enforce ownership and server-controlled tracking/status, and coordinate reliable events. Existing `ParcelService.create()` still saves and publishes before transaction commit, accepts a directly bound entity through its controller, and lacks quote/idempotency integration; this milestone does not connect to or alter that flow. No public endpoints, Spring wiring, database access, parcel changes, shared configuration changes, or event publication are added.
