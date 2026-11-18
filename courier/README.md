# Member 7 — Courier backend

The module is additive and opt-in (`courier.enabled=true`). No shared parcel,
authentication, assignment, event or platform source files have been edited.
No live database tables are created automatically. No credentials are tracked.

## Database connection status

Neon connectivity was subsequently verified on 2026-11-12 using SSL and the
supplied credentials. The exact working hostname is the default in run-local.ps1.
The database is neondb and the user is neondb_owner. Passwords remain runtime-only.
The initial read-only inspection found nine public tables, including parcels and
flyway_schema_history. At the user's subsequent request, courier/schema.sql was
applied in a transaction: four courier tables and the fixed member7-local profile
were created. Existing shared tables and parcel rows were unchanged. No sample
deliveries were inserted. Coordinate future migrations with the Flyway owner.

## SQL review and deployment

The applied schema source is `src/main/resources/courier/schema.sql`.
It creates only courier_profiles, courier_deliveries, courier_proofs and
courier_status_history, and requires the existing parcels table. It never
alters shared tables. Apply it with a migration or psql after reviewing the
actual database. Do not run the shared default Hibernate `update` profile
against the group database as part of this module's setup.

The repository joins existing `parcels` for recipient/address/tracking fields.
There is no duplicate parcel entity or independent parcel creation endpoint.
Assignments must be provisioned by Member 6: map authenticated principal name
to courier_profiles.user_subject, and link courier_deliveries.parcel_id to the
existing parcel. The unique parcel_id currently allows one assignment per
parcel; reassignment must update the existing row, reset policy explicitly and
increment its version in the same locking discipline. Do not build a separate
assignment table without agreeing this bridge.

## Local launch after database and authentication integration

From `Backend`:

```powershell
.\courier\run-local.ps1
```

The script prompts for the password without echoing it and uses session
environment variables. It does not write credentials to files, initialize
tables or seed data. The courier profile disables
automatic SQL and Hibernate schema writes. SSL mode is require.

For current workstation development, run:

```powershell
.\courier\run-local.ps1 -LocalDevelopmentAccess
```

This opts into courier-local, binds the server to 127.0.0.1, rejects remote clients
and foreign browser origins, and supplies the fixed member7-local principal on
courier routes only. The database is real; this identity is NOT real JWT login.
The UI labels this explicitly. Never enable courier-local on deployed services.
An existing authenticated principal remains authoritative; browser-supplied
courier IDs cannot select another account.

Without courier-local or Member 1's authentication, courier endpoints return
401. A JWT filter must populate request.getUserPrincipal() and the COURIER
role; user_subject must equal principal.getName(). A client-supplied courier
ID/header is never accepted as identity. Member 10 must retain CORS support for
the frontend origin; use localhost:5173 as configured in the shared CORS file.

## API

Base: `/api/v1/courier/deliveries`.

* GET `?date=YYYY-MM-DD`: this courier's scheduled deliveries plus outcomes
  completed on that Sri Lanka calendar date.
* GET `/{id}`: this courier's delivery details.
* POST `/{id}/proof`: multipart `file`; returns `{ "id": "uuid" }` (201).
* PATCH `/{id}/status`: JSON `{ "status": "DELIVERED", "version": 3,
  "recipientName": "Recipient", "note": "Handed over", "proofId": null,
  "failureReason": null }`. Returns updated delivery.
* GET `/{id}/proof/{proofId}`: private image attachment; ownership enforced.

Status updates lock the delivery row, check version, validate transitions,
write outcome and module history atomically, and publish a Spring StatusChanged
integration event in the transaction. The module does not update the shared
ParcelStatus enum (it currently has no FAILED value), shared parcel status or
Member 3's history. Those shared integration changes remain required.

Members 3 and 9 should consume the event with AFTER_COMMIT semantics. For
reliable asynchronous notifications/webhooks, add the team's durable outbox /
broker adapter; the current in-process event alone does not guarantee broker
delivery or trigger existing parcel-created consumers.

Images are server-validated JPEG/PNG, limited to 5 MB / 20 megapixels, stored
privately as BYTEA with generated UUIDs, and never addressed by user filenames.
One draft photo is retained per delivery; replacing a draft does not accumulate
unbounded uploads. The shared platform should add request rate limits and proof
retention/cleanup policy before deployment. Configure upload limits using the
courier profile.

## Tests

```powershell
.\mvnw.cmd '-Dtest=Courier*Test' test
```

Tests cover transition matrix, stale updates, scoped reads/updates/uploads,
recipient/proof and failure validation, actual PNG decoding, invalid/oversized
uploads, principal/role checks, and the status event handoff. Repository scoping
tests inspect generated SQL; service/controller tests mock persistence.

`CourierPostgresTest` additionally verifies actual SQL, ownership, progression,
proof round-trip, history and rollback against local PostgreSQL. Enable it with
COURIER_TEST_DATABASE_URL beginning `jdbc:postgresql://127.0.0.1:<port>/`, plus
COURIER_TEST_DATABASE_USER and COURIER_TEST_DATABASE_PASSWORD as necessary.
It creates and drops a unique temporary schema with a minimal parcels fixture,
refuses cloud URLs and skips when no local test URL is supplied. Use a disposable
test database.

All 15 backend tests passed on 2026-11-12, including both PostgreSQL tests,
using an isolated local PostgreSQL 18 cluster. Real JWT, RabbitMQ and whole-system
integration remain dependent on the corresponding team features.

The unrelated nested `Backend/Backend` checkout was already present and has
been left untouched. Work and run commands target the outer Backend directory.

## Startup troubleshooting

Run these commands from the outer `Backend` directory, not the nested checkout.
Keep the PowerShell window open while using the frontend; closing it stops the
backend. Minimize it when you want it out of the way.

A successful startup includes `HikariPool-1 - Start completed`,
`Tomcat started on port 8080`, and `Started BackendApplication`. Maven's
`BUILD SUCCESS` alone does not prove that the application is running: a DevTools
startup failure can still be followed by that message.

### Database password rejected

If the log reports `password authentication failed for user 'neondb_owner'`,
rerun the startup script and enter the current database role password at the
hidden prompt. Use only the password, not the connection URL or Neon account
password. Confirm the role, endpoint and current credentials with the database
owner if authentication still fails. Do not commit passwords to source files.
The later `Unable to determine Dialect without JDBC metadata` message can be a
consequence of that failed connection; resolve the authentication error first.

### Stale compiled classes

If startup reports `ClassNotFoundException: MessageConverter` even though
`RabbitConfig.java` imports the Spring AMQP converter correctly, rebuild the
compiled classes before retrying:

```powershell
.\mvnw.cmd clean compile
.\courier\run-local.ps1 -LocalDevelopmentAccess
```

### Read-only API check

With the backend running in local development mode, open a second PowerShell
terminal and check the courier list without changing database records:

```powershell
$courierDate = [TimeZoneInfo]::ConvertTimeBySystemTimeZoneId([DateTimeOffset]::UtcNow, 'Sri Lanka Standard Time').ToString('yyyy-MM-dd')
Invoke-WebRequest -UseBasicParsing "http://127.0.0.1:8080/api/v1/courier/deliveries?date=$courierDate"
```

HTTP 200 confirms that the list request succeeded. An empty JSON array `[]`
means no deliveries matched the current courier and date; it is not a login
failure. This read check does not validate uploads or status changes. The
`courier-local` identity remains a workstation development aid, not team JWT
login.
