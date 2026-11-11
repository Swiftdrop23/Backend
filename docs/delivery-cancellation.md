# Customer delivery cancellation

Deployment update: V4 is deployed on shared Neon and is scoped to parcels with a
Member 2 confirmation link. Legacy parcel status writers retain their earlier
behavior. See [deployment/recovery report](neon-deployment-report.md); older
statements below describing a global guard or unapplied migration are historical.

## Implemented behavior

The customer menu now exposes `/customer/cancel-delivery`, also linked from the
delivery-success state with the tracking reference prefilled. The customer looks
up the delivery through `GET /api/v1/customer/deliveries/track/{trackingNumber}`,
reviews its current status and explicitly confirms cancellation. Lookup results
are advisory: the server rechecks status while holding the parcel row lock.
The lookup returns only tracking number/current status and uses the existing
owner-scoped parcel repository query. Member 2 no longer calls the shared legacy
parcel APIs; their staff/public compatibility remains a separate team decision.

`POST /api/v1/customer/deliveries/cancel` accepts only
`{"trackingNumber":"<delivery reference>"}` and returns HTTP 200 with
`{"trackingNumber":"<same reference>","status":"CANCELLED"}` after commit.
Only `CustomerIdentityProvider` supplies identity. The endpoint also uses the
existing delivery-persistence readiness switch. No body owner, local frontend
role, bearer string alone, sender name or tracking number proves ownership.
Missing auth integration returns 503; unauthenticated customers receive 401.

The query joins parcel -> immutable confirmation -> immutable owned quote and
locks `FOR UPDATE OF p`. Missing, foreign and ownerless legacy deliveries all
return 404. Blank references return 422, post-pickup states return 409
`DELIVERY_NOT_CANCELLABLE`. Repeated cancellation by the owner returns the same
200 result without changing the accepted quote/fee, confirmation, tracking number,
parcel count or creation outbox. Cancellation does not require pricing availability.

One local database transaction owns the status check and conditional update.
The store refuses an ambient caller transaction and returns only after its own
commit. Duplicate requests serialize on the parcel row; a cancellation waiting
for pickup sees the committed pickup state and refuses. Storage failures return
503 `OUTCOME_UNKNOWN`, without SQL details. The UI freezes the original reference
after an uncertain write and offers an identical retry. This state remains local
to the page; cross-refresh recovery still needs authenticated recovery UX.

## Provisional lifecycle choices requiring team agreement

- Parcel/dispatch owners: `CREATED` and `PENDING` are the only pre-pickup states;
  `PICKED_UP`, `IN_TRANSIT`, `OUT_FOR_DELIVERY` and `DELIVERED` cannot be cancelled.
  No enum-order inference or client status is used. `CANCELLED` is terminal.
- Migration `V4__guard_delivery_cancellation.sql` enforces no cancellation after
  pickup, no reopening CANCELLED, and no regression from pickup/later statuses
  to CREATED/PENDING. It adds a trigger without rewriting historical rows.
  Other parcel status writers must handle rejected transitions, use conditional
  transitions against their expected status, and clear stale JPA state after a
  failed transaction. Review this shared lifecycle restriction with those owners.
- Apply V4 with the existing reviewed migration procedure before enabling the
  feature. V1-V3 are unchanged. Existing baseline/backup requirements still apply;
  the shared database was inspected read-only and remains unchanged. See
  [migration review](neon-migration-review.md). Roll back application code deliberately;
  dropping the guard would remove concurrency protection against pickup writers.
- Cancellation preserves accepted fee/currency as historical facts. There is no
  payment implementation, refund, waiver, cancellation charge or invented policy.
  Pricing/payment owners must agree any future financial effect.
- A creation confirmation replay remains the original historical CREATED receipt;
  it cannot recreate or reopen a cancelled parcel. Current state is read from the
  owned parcel lookup. A future receipt/history contract should distinguish initial
  creation state from current fulfillment state explicitly.
- No cancellation event/notification contract was agreed or added. The existing
  creation outbox event remains valid creation history and may be delivered after
  cancellation. The current worker only logs it. Before real notification or
  dispatch side effects, coordinate cancellation events/current-state checks,
  consumer deduplication and event ordering with the worker/parcel owners.
- This milestone persists current cancellation state without a separate reason,
  actor/time audit table or cancellation history. Agree audit/retention needs
  before adding required reason fields or claiming a complete audit trail.

## Validation

The focused Maven suite includes domain validation/auth gating and isolated real
PostgreSQL tests for CREATED/PENDING cancellation, replay, foreign/missing/legacy
rows, every post-pickup state, concurrent duplicate requests, pickup winning the
row-lock race, terminal-state guards, and preserved creation/fee/outbox history.
Existing fresh and synthetic-legacy migration tests also apply V4.

Frontend tests exercise explicit acceptance, route protection, status restrictions,
unavailable/foreign lookups, stale lookup responses, pickup conflict, duplicate
clicks, uncertain identical retries and API response validation. They use mocks;
the backend uses test-only identity/pricing fixtures. Real Member 1 authentication,
live browser/server behavior and real broker delivery remain integration work.
