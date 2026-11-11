# Issued quote and atomic confirmation contracts

This document describes the current internal contract improvement. Schema, real authentication, configuration policy, recipient formatting, and deployment still require team agreement. Earlier plan/assumptions documents are preserved as milestone history; the method signatures and ownership/replay flow here supersede their earlier preflight-only contracts.

## Issued quote retrieval and ownership

- `IssuedQuoteSnapshot` carries a server quote reference, owner customer identifier, immutable delivery-input record, and previously presented BigDecimal price/currency. It must come from authoritative server storage, never a confirmation request body. Missing or invalid historical delivery details are still rejected by the existing quote validator before calculation.
- `IssuedQuoteLookup.findForConfirmation(authenticatedCustomer, quoteId)` explicitly receives trusted customer context. A real adapter must query by owner/reference. `QuoteConfirmationService.evaluate(customer, quoteId)` independently checks the returned snapshot's owner and reference, returning the same not-found result for mismatches. There is no ownerless evaluation overload or fabricated default customer.
- `CustomerIdentityProvider` remains the mandatory integration boundary for authenticated customer identity/role. No production implementation is supplied. Constructing an internal Authenticated value is not authentication; the future Member 1 adapter must derive it from the actual principal, never request-body identity.

## Atomic confirmation decision

`ConfirmedDeliveryStore.confirmAtomically(authenticatedCustomer, quoteId, decision)` must query/lock by the owner/reference, serialize one quote globally, and supply a consistent `State` containing its lookup outcome and optional completed creation. The callback independently checks ownership and request identity and decides what to do. The store must preserve a new successful result in the same transaction as parcel creation and quote consumption, or roll all of them back. Other outcomes must not consume the quote. No production store implementation is added.

`ConfirmedDeliveryService.create(quoteId, creationDetails)` now:

1. Obtains real customer context through its injected identity boundary and validates the reference and creation fields.
2. Enters the atomic store operation; verifies the authoritative snapshot owner/reference inside that operation. The separate `QuoteOwnershipChecker` interface is retained for existing work, but is no longer a security precondition used by this coordinator. An independently successful preflight check is insufficient.
3. If a completed result exists, verifies its owner/reference too. It compares the supplied canonical creation details against that saved result: equal means replay the original receipt; different means `DeliveryCreationResult.Conflict`. A foreign owner gets not-found, not conflict or receipt information. Replay happens before current-price calculation.
4. Otherwise revalidates the exact store-provided quote snapshot using the existing confirmation service without a second lookup. Only `MayProceed` can invoke the existing parcel creation boundary, carrying the accepted fee, immutable quoted details, owner, reference, and canonical creation details.
5. Returns invalid/missing/unavailable/unsupported/price-changed/model-blocked outcomes without recording successful consumption.

There is no concurrent check-then-insert operation outside the store boundary. The callback cannot itself guarantee that an adapter uses a database transaction or that arbitrary manual parcel writes respect it.

## Provisional creation-detail comparison

The sibling frontend draft reserves recipient name/phone for creation. `DeliveryCreationDetails` uses those two fields as the smallest concrete creation payload to compare; both are required nonblank strings. Validation reports `recipient`, `recipient.name`, or `recipient.phone` field errors. This internal shape is not a published API contract.

Provisional canonicalization strips outer whitespace only. Case, internal whitespace, and phone formatting remain significant; changing either canonical field after success produces conflict. No country-specific phone pattern, international conversion, or guessed recipient is introduced. The canonical values themselves are stored in the successful creation command, so an opaque client fingerprint is neither accepted nor trusted. The eventual persistence adapter may compute a stable server fingerprint, but must retain enough canonical request data for safe replay/conflict handling and migration of fingerprint versions.

Quoted pickup/drop-off, weight, dimensions, price, and currency cannot be replaced by these creation fields. Changed quoted inputs require a newly issued quote. Rejected attempts do not establish a successful request identity, so a later valid attempt may supply different recipient details. If more creation fields are added, extend the canonical comparison and persisted result together; never silently omit a field from duplicate detection.

`ConfirmedParcelCreation.Command` now carries creation details as well as accepted quoted data. This internal interface change does not enable its real implementation: `ParcelService.createConfirmed()` still returns model gaps. Real creation still needs shared model/schema changes, sender-profile integration, and preservation of recipient/contact data. No second tracking generator, public endpoint, or event-contract change is added.

## Guarantees requiring database integration

Before claiming durable at-most-once creation, a production adapter needs:

- One real transaction spanning authoritative quote-owner/eligibility reads, global quote-row locking or equivalent serialization, parcel insert, quote-consumption/link insert, canonical request/replay-result persistence, and any agreed outbox row. Return success only after commit. Independent transactions or a callback around a remote write do not satisfy this contract.
- A database UNIQUE constraint on the quote's confirmation linkage across all customers, client keys, processes, and service instances. The proposal's `parcel_confirmations.quote_id` uniqueness is one option; the schema remains unimplemented. Preserve owner immutability and quote/parcel foreign keys, and store canonical recipient data or an agreed versioned fingerprint with the durable result.
- Failure recovery for tracking collisions, constraint conflicts, rollbacks after parcel insertion, process crashes, and unknown commit outcomes. Existing successful replay must be recovered before repricing/expiry checks. The database uniqueness constraint cannot by itself undo a parcel inserted in a separate transaction.
- Authoritative quote persistence/issuance, expiry/consumption policies, unchanged-price configuration-revision checks, and consistent Member 8 mapping/pricing snapshots. This milestone adds no invented expiry, revision values, rates, or currency defaults.
- Real Member 1 authentication and owner-scoped adapters. The legacy parcel endpoint still bypasses this workflow and must be protected/adapted before enabling customer creation. Event reliability/outbox integration remains separate unfinished work.

Tests use a synchronized store double supplying authoritative fixture snapshots and completed results. They cover matching and conflicting requests, owner/reference mismatch, replay without repricing, and concurrent same/different requests (including two service instances sharing the double). These tests verify domain behavior under the contract; they do not prove database locking, uniqueness, durability, isolation, rollback, multi-process safety, or reliable event delivery. No database, migration, production authentication, or configuration provider is introduced.
