# Delivery quote application: provisional contract

This milestone adds an internal, transient estimate application service only. It does not expose an API, authenticate users, persist quotes/parcels, confirm fees, allocate tracking, or publish events. The original plan and pricing assumptions remain unchanged.

## Frontend evidence and input choices

Read-only inspection of sibling `Frontend/src/pages/customer/CreateDelivery.tsx` and `Frontend/docs/customer-delivery-request-api-contract-draft.md` found:

- The form collects pickup/drop-off addresses, positive weight in kg, and positive length/width/height in cm. Size therefore has a usable dimensions representation; no size category or free-text size is introduced.
- The draft quote payload is `pickupAddress`, `dropoffAddress`, `parcel.weightKg`, and `parcel.dimensionsCm.{length,width,height}`. `DeliveryQuoteRequest` follows those names using BigDecimal quantities. Recipient name/phone are reserved for delivery creation in the draft and are not required for this quote.
- The frontend contract is a proposal, not team approval. Units, schemas, decimal serialization, and any later size/weight limits still need agreement. No limits, volumetric weight, or size surcharges are invented. Dimensions are required and validated but do not affect the existing zone/weight formula.

## Application behavior

- `DeliveryQuoteService.quote()` first aggregates domain validation errors with field paths, `REQUIRED`/`MUST_BE_POSITIVE` codes, and readable messages. Null request, absent parcel/dimensions, blank addresses, and missing/nonpositive quantities are invalid. No resolver or strategy is called for invalid input. Typed BigDecimal inputs cannot represent NaN/infinity; malformed decimal text belongs to a future transport adapter.
- `LocationZoneResolver` resolves both supplied addresses in one call and must distinguish unavailable mapping configuration from an unsupported pickup or drop-off. It defines no real mappings or normalization. Addresses are passed unchanged after nonblank validation so a future authoritative resolver controls canonicalization and ambiguity handling.
- Resolved zone IDs and weight are passed to the existing `PricingStrategy`. Member 8's provider must supply rates per kg for this adapter; the strategy itself remains unit-agnostic. Existing formula, band, and supplied monetary-policy assumptions are retained.
- Results distinguish `Invalid`, `Unavailable` (zone or pricing configuration), `Unsupported` (pickup, drop-off, zone pair, or weight), and `Quoted` (existing BigDecimal/currency priced result). No non-success outcome contains a fabricated amount. Default construction has no configured mapping and returns unavailable for valid input.
- Invalid configuration/provider failures propagate instead of being misrepresented as unsupported coverage. Providers must return non-null outcomes. No real provider, Spring wiring, sample production configuration, or authentication bypass is installed.

## Remaining integration decisions

Member 8 must implement mapping and pricing providers and coordinate a consistent configuration revision across both boundaries; the current independent interfaces do not enforce cross-provider revision consistency. Agree ambiguous-address outcomes and data normalization, kg/cm compatibility, pricing/rounding policy, and dimensional eligibility. Backend/frontend/auth owners must agree final DTOs/error mapping, authenticated ownership, immutable quote inputs/version/expiry, confirmation/idempotency, parcel creation, and event reliability before exposing a customer API. This estimate has no quote ID or price-lock promise.
