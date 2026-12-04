# Member 7 validation — 2026-11-12

* Backend compiled using the repository's unchanged Maven configuration.
* 15 backend tests passed, zero failures/errors/skips with local PostgreSQL
  enabled: controller (2), repository scoping (2), service (9), PostgreSQL (2).
* A disposable local PostgreSQL 18 cluster verified SQL, ownership, progression,
  proof storage/retrieval, history, event handoff and transactional rollback.
* 5 frontend rule tests passed, including the status transition matrix.
* Isolated Vite production build passed.
* Headless Edge verified desktop (1440 px), mobile (390 px), status progression,
  failure and recipient validation, successful outcomes, completed list and
  persistence after reload. No mobile horizontal overflow or runtime exceptions.
* Shared tracked files in both repositories were unchanged.

Subsequent connection verification on 2026-11-12: Neon SSL login succeeded,
nine public table names were inspected read-only, and the courier-profile backend
started against Neon with automatic schema changes disabled. No shared tables
or data were changed. Password supplied through the runtime prompt only.

Not verified: compatibility of all shared table columns, real JWT, dispatcher assignments, shared tracking history,
RabbitMQ notifications/webhooks and deployment. Demo photo files are previewed
only; the real API provides persistent uploads.

## Live courier activation (subsequent user request)

Applied the four courier tables in one transaction on Neon after verifying
parcels.id is BIGINT and the required recipient/tracking columns exist. Added
one member7-local profile. No existing parcels or other members' tables were
modified and no demo deliveries were inserted.

The ignored frontend .env.local now selects the live API. The backend runs with
courier,courier-local and binds to loopback. GET deliveries returned HTTP 200,
body [], X-Courier-Access: local-development, and the expected localhost CORS
origin. This verifies the live repository query against the shared schema.

Four added tests verify local identity scoping, remote/foreign-origin rejection,
preserving real authentication, and leaving other routes unaffected. All 17
targeted unit tests passed and the live frontend build passed. The earlier two
local PostgreSQL integration tests were not rerun for this access-filter change.

Neon connections intermittently timed out at TLS negotiation; increasing driver
connection timeouts allowed startup and the live list query to succeed. The
backend does not silently replace database failures with demo data. Passwords
remain runtime-only. Actual team JWT login is still pending.
