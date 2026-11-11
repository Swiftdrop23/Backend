# Delivery Request and Fee implementation plan

Status: proposal for team review. The customer flow below is supplied by the frontend agreement; all architecture, API contracts, persistence choices, pricing policies, and future statuses below are proposals until approved. No production rates are defined here.

## Agreed flow

A logged-in customer enters pickup, drop-off, and parcel details, receives an estimate based on configured zones and weight, reviews and confirms the fee, and receives a saved delivery with tracking and an initial status. A creation event is published.

## Existing code and gaps

Inspected on branch `feature/delivery-request`.

| Area | Exists | Needs to be built or agreed |
| --- | --- | --- |
| Parcel | `Parcel` stores sender/receiver names, receiver address, tracking, status, and creation time. `ParcelRepository` supports CRUD and tracking lookup. | Pickup details, weight/unit, customer ownership, zone references, accepted fee/currency, and quote linkage. |
| Creation API | `ParcelController` exposes immediate creation, listing, and tracking. `ParcelService.create()` generates tracking, saves, and publishes. | Input/output DTOs, validation, quote/review/confirmation, authorization, and duplicate protection. |
| Initial status | `Parcel.onCreate()` defaults to `PENDING` only when status is absent. | Proposal: enforce the team-approved initial status on the server; using `PENDING` for confirmed deliveries is not yet agreed. |
| Pricing | Validation starter is present, but no request constraints, pricing service, rates, or zone configuration exist. | Zone resolution, supported routes, weight rules, configuration validation, and quote calculation. |
| Authentication | No Spring Security dependency, authenticated principal integration, or ownership checks. CORS exists. | Integrate the authentication owner's mechanism before exposing customer operations. CORS is not authentication. |
| Events | `ParcelEventPublisher` sends `ParcelCreatedEvent` through the configured topic exchange, durable queue, and JSON converter. The worker listener only logs. | Agree event semantics, compatibility, reliability, and deduplication. |
| Project/configuration | Maven, Java 21, Spring Boot parent 4.1.2, JPA/PostgreSQL, AMQP, and API/worker profiles. Hibernate uses `ddl-auto=update`. | Pricing configuration and a team-approved migration approach. Only a context-loading test exists. |

Source references: `src/main/java/swiftdrop/backend/parcel/`, `parcel/event/`, `shared/config/`, `notification/`, `src/main/resources/application*.properties`, and `pom.xml`.

## Proposed responsibilities and integration

| Responsibility | Proposed boundary |
| --- | --- |
| Delivery | A `deliveryrequest` package orchestrates validated input, quotes, ownership, confirmation, and the creation result. It does not define production prices or duplicate fulfillment logic. |
| Pricing | A pricing service resolves approved zones and calculates from approved weight/rate configuration. Return amount, currency, breakdown, and pricing version; use explicit decimal precision and rounding. Missing rules produce an explicit unavailable/unsupported result, never a fabricated fallback fee. |
| Parcel creation | Reuse a parcel-owner-approved service boundary and repository for confirmed deliveries. Construct entities on the server; customers cannot set IDs, tracking, ownership, accepted amount, or status. |
| Authentication | Derive customer identity from the authenticated principal and check quote/delivery ownership. Never trust a body-supplied customer ID as authorization. Keep customer endpoints unavailable until security integration is complete. |
| Events | Preserve or version `ParcelCreatedEvent` with its consumers. Emit for confirmed creation, not estimation. Keep API orchestration outside the worker profile. |

**Proposed model choice:** persist a customer-owned quote and create/link one parcel only on confirmation. Extend the confirmed parcel with agreed delivery/fee fields, or use a linked booking record if the parcel owner prefers separation. A separate full `DeliveryRequest` lifecycle is optional: useful for saved drafts/history, but adds states, tables, and duplicated-data risks. Extending only `Parcel` is smaller, but mixes booking/pricing with fulfillment; avoid using fulfillment statuses to represent unconfirmed quotes. The team must select the model before schema work.

## Proposed quote and confirmation contract

Endpoint names and exact payloads remain open; the proposed operations are:

1. **Quote:** authenticate; validate pickup, drop-off, parcel fields, and weight; resolve zones on the server; obtain an approved pricing result. Persist an immutable quote snapshot containing customer identity, normalized inputs, amount/currency, pricing version, and proposed expiry. Return a quote identifier and review details. Do not create a parcel or publish a creation event.
2. **Review/change:** editing delivery details requires a new quote. Proposal: revalidate expiry and pricing applicability at confirmation. If the accepted amount or relevant terms would change, return a replacement quote for explicit review without saving a delivery. Quote validity duration, price-lock policy, and whether rate changes invalidate existing quotes require pricing approval.
3. **Confirm:** authenticate and verify ownership; accept the quote reference and an agreed idempotency key, not a client-selected fee. Resolve a previously successful confirmation before expiry/repricing checks so a network retry returns the original result.
4. **Save atomically:** proposal: use a transaction and database uniqueness/locking so concurrent confirmations consume one quote once and create one parcel. Save accepted amount, currency, inputs, pricing version, customer link, server-generated tracking, and the approved initial status. Reusing an idempotency key with different input returns a defined conflict; a repeat confirmation returns the same delivery/tracking without another logical creation event.
5. **Publish reliably:** proposal: write an outbox entry in the same transaction, then publish after commit through the existing messaging boundary. Use a stable event ID, broker delivery confirmation/retry handling, and idempotent consumers. An outbox supports retryable delivery, not exactly-once broker delivery. Agree operational ownership and any delay between confirmation and publication.

Proposal: define consistent validation, unauthorized/forbidden, quote-expired/repriced, unsupported-route, and conflict responses with the frontend. Exact HTTP codes and error schema are not agreed. Payment collection is outside this proposal unless the team adds it explicitly.

## Proposed milestones and meaningful tests

| Milestone | Small deliverable | Tests to add during implementation |
| --- | --- | --- |
| 1. Agree boundaries | Approve DTO fields, ownership, model, pricing interface, quote validity, and event contract. | Review example frontend requests/responses and rejection cases with owners. |
| 2. Validation and pricing | Implement pure validation/calculation using pricing-owner-approved rules; label development fixtures as test-only. | Missing details, invalid/nonpositive weight, unit conversion, exact weight-band boundaries, unsupported zones, missing/invalid rules, and currency rounding. |
| 3. Authenticated quotes | Integrate real principal mapping and quote snapshots. | Unauthenticated access rejected; customer A cannot read/confirm customer B's quote; submitted identity/amount cannot override server values. Use authentication-owner-approved test support, not an application bypass. |
| 4. Confirmation and persistence | Add approved migrations, quote consumption, accepted-price snapshot, parcel creation, and idempotency. | Changed details/rates and expiry require review; successful retry after expiry returns the original delivery; concurrent confirmations produce one parcel; conflicting key reuse rejects; initial status is enforced; tracking collision recovery and transaction rollback work. |
| 5. Events and frontend integration | Implement agreed reliable publication and confirm UI/API behavior. | No creation event for quotes/rejections/rolled-back creation; committed outbox survives broker outage; retry uses the same event ID; consumer handles redelivery; response supports tracking display. |

Proposal: use isolated database/broker test infrastructure for integration and concurrency tests, coordinated with the team. Do not point tests at shared or production services. No tests or services were run to create this document.

## Questions for team owners

- **Parcel owner:** Does a confirmed delivery equal a parcel? Which record owns pickup/drop-off and fee snapshots? Is `PENDING` appropriate initially? What is the approved creation boundary and tracking collision strategy? How will the existing immediate-create endpoint be restricted or adapted so it cannot bypass confirmation? Which list/tracking data may customers access?
- **Pricing member:** How are addresses mapped to zones and zone pairs? What are the weight unit, precision, limits, and band boundaries? Who supplies/version-controls rates? What currency, rounding, taxes, and other adjustments apply? Are quotes binding until expiry, or repriced? What happens when a zone/rate is removed?
- **Authentication owner:** What principal maps to a customer, and which roles may quote/confirm? How are ownership and staff exceptions enforced? What security configuration and test support are planned, and when can protected endpoints be integrated?
- **Joint agreement:** Select the model/migrations, API/error contract, idempotency scope/retention, initial status, event schema/owner, and publication reliability requirements. Do not treat these proposals as settled dependencies.

## Existing creation/publication risks

- Direct entity binding accepts client IDs and statuses; `PENDING` is only a fallback. There is no request validation or authentication, and unrestricted listing/tracking exposes parcel details.
- Tracking uses only eight UUID hexadecimal characters. A unique column catches collisions, but the service has no recovery path.
- Creation has no idempotency or quote ownership/acceptance checks; retries can create additional parcels.
- The RabbitMQ send occurs inside the database transaction before commit. Consumers can observe an event before committed data, and a later commit failure can leave an event for a rolled-back parcel. Database and broker operations are not atomic.
- A durable queue alone does not establish end-to-end delivery guarantees. No explicit outbox, publisher-confirm handling, retry/dead-letter policy, or consumer deduplication is implemented. An after-commit callback alone would still leave a crash/failure window.
- Schema changes currently depend on Hibernate `update`; accepted-price audit data needs an agreed migration and compatibility plan. The existing context-only test does not cover these behaviors.
