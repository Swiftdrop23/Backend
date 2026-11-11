# Member 2 shared Neon handoff

Deployment update: shared Neon is migrated and verified under the user's later
explicit authorization, after backup and exact restore/rehearsal. Legacy API and
status compatibility were narrowed safely; authentication/pricing remain team
dependencies. [Current deployment report](neon-deployment-report.md) supersedes
pending-migration/unchanged-database statements in the historical handoff below.

Update: the agent has now completed the shared read-only inspection. See
[actual findings and proposed rollout](neon-inspection-results.md). Historical
pre-inspection notes below are superseded where they say inspection is pending.
The frontend has also now been reconciled with fetched team main b03b2c4 through
source changes on the feature working tree. Current validation is 93 frontend
tests, clean lint/typecheck/build, and 227 isolated backend tests including the
migrated React HTTP flow. See [migration/API review](neon-migration-review.md).
Historical pending-reconciliation instructions below are superseded.

## What was inspected

Both feature branches and their uncommitted work were preserved. No secrets were
printed, staged, or committed. The standalone inspector reads only its separate
ignored credential file. The personal `local.properties` was not
changed. No backend application was launched against that file's database.
Nothing was pushed or merged. Remote refs were fetched for comparison.

Backend `origin/main` is `778484e`, already the feature branch's base. Frontend
`origin/main` is now `b03b2c4`; the feature branch is based on the earlier
`e9b6f10` with four delivery commits and additional uncommitted feature work.
The new team frontend uses TypeScript, shared UI components, account screens,
and separate role route files. The existing frontend still builds/tests, but
has not been reconciled with that newer structure. Do not overwrite the current
working tree with files from main or merge over uncommitted changes.

The only information about the actual shared database so far is the user's
DBeaver observation that `public.parcels` exists. Its columns, constraints,
history, and compatibility remain unverified until the inspection results arrive.

## Preferred next action: agent-run read-only inspection

The user requested that the agent perform inspection directly. Fill in only the
ignored `local.neon.properties`: `db.host` is the hostname (no prefix/port/path),
`db.name` the shared database, `db.user` the shared role, and `db.password` the
password. Enter literal values after `=` with no quotes; this standalone reader
does not interpret backslash escapes or environment substitutions. Do not print
the file. The personal Spring `local.properties` remains untouched and the
application does not automatically import this separate inspection file.

Reply Ready after saving. The agent runs `scripts/inspect-neon.ps1`, which uses
the already installed PostgreSQL JDBC driver, verified TLS with the JVM trust
store, connection-level read-only defaults and the reviewed read-only SQL script.
It never starts Spring/Flyway. Connection errors expose only SQLSTATE, and the
metadata report in ignored `target/neon-inspection.txt` redacts the configured
password, username and hostname. No shared migration is authorized by inspection.
Network sandbox approval may be required for the connection.

## Alternative: read-only DBeaver inspection

Open `scripts/inspect-shared-database.sql` in an SQL editor attached to the
intended shared Neon connection. Use Execute SQL Script, not just execute the
current statement. It opens a read-only repeatable-read transaction, limits
statement/lock waits, reads schema metadata and aggregate counts, and ends with
ROLLBACK. It does not request connection URLs, passwords, names, addresses, or
tracking numbers. If it fails, execute ROLLBACK and send the SQL error text after
checking it contains no connection details.

Send the result grids and the Flyway notices from DBeaver's Output panel. A
missing history table is a result to investigate, not permission to baseline.
The script looks for the standard Flyway history name in all visible schemas;
if the team uses a custom history name, ask the migration owner for its exact
name/location and configuration. DBeaver's public table tree alone is not proof
that migration history is absent. Aggregate counts may time out on large tables;
do not remove the timeout without reviewing database load.

## Credentials stay local

No shared password is needed for the DBeaver inspection route. Keep the current
personal settings until schema review and rollout approval are complete.

When an application connection is needed, use `local.properties.example` as a
reference. Copy the existing `local.properties` to `local.personal.properties`
locally, then edit only `local.properties` in your editor with the leader's
shared host, database, role, and password. Both files are ignored. Run
`git check-ignore local.properties local.personal.properties` to verify that;
`git ls-files local.properties local.personal.properties` must return nothing.
Never paste these files into chat, a PR, or a screenshot. In Java properties,
literal backslashes in passwords need escaping as `\\`; a local secret manager
or process environment is an alternative. Avoid passwords in terminal commands.

The URL uses JDBC syntax and TLS hostname/certificate verification. Use the
exact Neon hostname and the team's trusted Java certificate setup. Put the
password in its separate property, not a URL query. Do not weaken TLS to fix
certificate errors. A runtime role with only necessary application privileges
is preferable to using `neondb_owner` for daily execution; the leader must
provision/approve that role. DBeaver's connection is not automatically used by
Spring Boot. Frontend VITE variables must contain only the HTTP API base, never
database credentials. Spring Boot does not automatically load `.env`.

Keep explicit Flyway=false, baseline-on-migrate=false, ddl-auto=validate,
delivery persistence=false, and outbox=false until their separate rollout steps.
Environment/IDE arguments can override local settings, so review launch settings
too. Do not use a normal application startup as a read-only database probe.

## Exact proposed database changes and teammate impact

These are the existing prepared migrations, not an approved shared deployment:

| Step | Change | Existing data / teammate impact |
| --- | --- | --- |
| V1 fresh only | Creates legacy parcels table, identity key, tracking uniqueness, status check. | Never run over an existing parcels table. |
| Explicit baseline if required | Creates Flyway history recording verified existing schema at version 1. | This itself writes shared metadata and requires approval. Only valid if the actual schema matches the expected starting point. |
| V2 | Widens sender_name, receiver_name, receiver_address to TEXT; replaces parcels_status_check to also permit CREATED. Creates delivery_quotes, parcel_confirmations, delivery_outbox, their indexes, FKs, checks, and quote/confirmation immutability functions/triggers. | Retains old parcel values/IDs/timestamps. No owner/price backfill or rate seeds. Parcel DDL takes locks. Exact old constraint name/definition must be checked. Other status readers must accept CREATED. No customer-table FK is invented; opaque TEXT owner identity still needs Member 1 agreement. |
| V3 | Rejects deleting completed confirmation history; adds pending-outbox index. | Ordinary SQL cannot delete a completed link to create a second delivery for the same quote. Admin cleanup/retention tooling must account for this. |
| V4 | Adds parcels_cancellation_guard function and update trigger. | No immediate row rewrite. All writers are affected: cannot reopen CANCELLED, cancel after pickup, or regress pickup/delivery to CREATED/PENDING. Parcel/dispatch owners must approve this lifecycle policy before rollout. |

The confirmation fee has a composite FK to its quote amount/currency, and one
unique quote link prevents duplicate confirmed parcels. Quote and confirmation
history is immutable; outbox attempts/publication state remains mutable.
Legacy parcels stay stored with no invented owner, quote, or fee. They are hidden
from customer-owned reads because their ownership has not been established.

Existing API changes also require agreement: POST /api/parcels returns 410;
legacy parcel reads now require authenticated customer ownership. Dispatch,
admin, and public tracking need their own agreed authorized contracts. The new
team frontend's sample parcels API still assumes the old routes; a successful
Member 2 test does not establish compatibility for those consumers.

After inspection: compare every column/type/default/nullability, identity/sequence,
tracking uniqueness and status constraint to V1; compare existing history and
checksums to the proposed versions; check for team version-number collisions.
Do not edit or repair already-applied migrations blindly. If unmanaged and
equivalent, propose the explicit baseline; otherwise prepare a reviewed drift
plan. A designated migration owner must first establish a recoverable backup
and rehearse the actual schema upgrade on a disposable copy/Neon branch.
Only then request approval for the concrete target and exact pending migrations.
Pause shared writers for the reviewed lock window if needed. Keep older binaries
with ddl-auto=update away from the migrated schema. Code rollback should retain
the additive tables; old status-unaware binaries are unsafe after CREATED rows.

Flyway's baseline operation records an existing starting point; it does not
prove schema equivalence. See the official
[Flyway baseline documentation](https://documentation.red-gate.com/fd/baselines-273973441.html).

## Verified behavior and remaining integration

The original frontend passes 86 tests (two local-HTTP tests are intentionally
skipped in its ordinary run), and its production build passes. Lint reports an
existing unused `confirm` variable in Register.jsx. The backend ordinary run
passes 193 tests, skipping the intentionally disabled empty context scaffold
and the then-existing 32 opt-in integration tests. After adding an inspection-script
regression test, the latest separate isolated PostgreSQL run passes 226 tests
including all 33 database tests. The new test executes the actual DBeaver script,
verifies its read-only transaction and rollback, and compares parcel data before
and after. The runner starts and stops only
the marked loopback test cluster; test datasource and Flyway URLs are pinned
there independently of workstation credentials.

That suite runs actual React DOM/client HTTP requests into Spring/PostgreSQL
for quote, review, confirmation, owned status lookup and cancellation. It checks
persisted rows, accepted fees, replay/concurrency, rollback on failed writes,
expiry, owner filtering, price-change acceptance, fresh migrations and synthetic
legacy upgrades. All successful identities, sender profiles, zone mappings and
prices are test fixtures. Browser CORS/cookies/CSRF and live broker delivery are
not established by these tests. Refresh recovery of uncertain submissions is
still unfinished; keep the page open to retry the identical request.

Member 1 must supply CustomerIdentityProvider and CustomerSenderProfile adapters,
stable customer keys, real role enforcement and HTTP auth transport. Member 8
must supply DeliveryPricingConfigurationProvider with approved mappings, rates,
currency/rounding and consistent revision snapshots; quote lifetime also needs
approval. The current production fallback deliberately reports unavailable.
Database credentials alone cannot enable a valid customer booking.

To reconcile frontend later, first obtain authorization: the user's latest
instruction prohibits merging. Preserve the feature work in a commit/private
backup before any separately authorized reconciliation. Carry customer screens into the team customer page structure,
wire create/cancel through customerRoutes.tsx, retain the public quote route via
an agreed public-route integration, and preserve the delivery client decimal,
error and retry contracts. Resolve navigation additions with the leader. Retain
all existing tests and rerun build plus TypeScript checks after reconciliation.
No frontend source reconciliation was performed during the database inspection.
Specific current team-main incompatibilities include the missing CREATED member
in `ParcelStatus`/`StatusBadge`, customer create-delivery still routing to a
placeholder, and `api/parcels.ts` still posting directly to the retired creation
route. Keep delivery creation on the quote/confirmation client; do not enable
its mock parcel-creation fallback as evidence of persistence.

The separate credential file is now populated and the read-only inspection is
complete. Follow the actual findings document for the pending team decisions.
