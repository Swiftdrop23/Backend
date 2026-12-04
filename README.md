# SwiftDrop — Backend

Spring Boot backend for **SwiftDrop, a Parcel Delivery & Courier Management System** (Enterprise Application Development group assignment, 10 members).

- Backend repository: <https://github.com/Swiftdrop23/Backend>
- Frontend repository: <https://github.com/Swiftdrop23/Frontend>

| | |
|---|---|
| Language | Java 21 |
| Framework | Spring Boot 4.1 (Web MVC, Data JPA, Validation, Mail, AMQP, Actuator) |
| Database | PostgreSQL on Neon (shared team database), schema managed by Flyway |
| Messaging | RabbitMQ (optional; the app runs without it) |
| Build | Maven wrapper (`mvnw`) |
| CI | GitHub Actions — tests on every push and pull request |

## What the system does

A customer, an online shop or a staff member books a parcel; a dispatcher assigns a courier; the courier picks it up and delivers it; everyone involved is kept informed.

| Area | What it covers |
|---|---|
| Auth & users | Registration, login (JWT + refresh), password reset, roles, admin user management |
| Delivery requests | Price quote by zone and weight, confirmation, cancellation, delivery history |
| Tracking | Public tracking page, status history, live tracking over SSE, receipt PDF |
| Dispatch | Unassigned parcels, courier workloads, courier assignment |
| Courier | Daily deliveries, pickups and drop-offs, status updates, proof of delivery, live location |
| Merchant | Registration and admin approval, business profile, API keys, orders, "Book delivery", webhooks |
| Notifications | Customer notifications, status emails to shoppers and recipients, merchant webhooks with retries |
| Admin | Zones and pricing, delivery reports, users, merchant approvals, failed webhooks |
| AI assistant | In-app assistant that answers questions about fees, service areas and tracking numbers |

## Modules

| Package | Area |
|---|---|
| `auth` | Users, JWT, roles, RBAC filter, admin user management |
| `parcel` | Parcel creation and the core parcel API |
| `deliveryrequest` | Delivery quotes, confirmation, cancellation, customer queries |
| `pricing` | Zone and weight based pricing |
| `dispatcher` | Courier assignment and workloads |
| `courier` | Courier deliveries and proof of delivery |
| `livelocation` | Pickup trips, live courier location, map pins, recipient email updates |
| `tracking` | Public tracking, status history, live tracking (SSE), receipt PDF |
| `notification` | Customer notifications and merchant webhooks |
| `merchant` | Merchant API keys, tokens, orders, dashboard, shopper status emails |
| `merchant.registration` | Merchant sign-up and admin approval |
| `admin` | Zones, pricing rules and reports |
| `common.error` | Shared JSON error responses for all `/api/**` endpoints |

## Prerequisites

- JDK 21 (Temurin recommended)
- IntelliJ IDEA (recommended)
- Docker Desktop — only if you want RabbitMQ or a local Postgres in containers

## Configuration

All secrets come from environment variables. **Never commit passwords or API keys.**

Create `local.properties` in the project root (git-ignored, loaded automatically):

```properties
SWIFTDROP_DB_URL=jdbc:postgresql://<host>/<database>?sslmode=require
SWIFTDROP_DB_USER=<user>
SWIFTDROP_DB_PASSWORD=<password>
SWIFTDROP_ADMIN_EMAIL=<admin email>
SWIFTDROP_ADMIN_PASSWORD=<admin password>

# AI assistant
GEMINI_API_KEY=<key>

# Status emails (Gmail SMTP). Leave empty to only log emails instead of sending them.
MAIL_USERNAME=<gmail address>
MAIL_PASSWORD=<16-character Google app password>
```

Ask the team lead for the shared Neon values. For Docker, copy `.env.example` to `.env` and fill in the same keys.

### Email setup

Status emails use Gmail SMTP. On the sending account, turn on 2-Step Verification, create an **App password** at <https://myaccount.google.com/apppasswords> and put it in `MAIL_PASSWORD` (no spaces). Without these two values the app still runs — each email is written to the log with result `LOGGED` instead of being sent.

## Run

From IntelliJ: open `BackendApplication` and click **Run**. The API starts on <http://localhost:8080>.

From a terminal:

```powershell
.\mvnw.cmd spring-boot:run
```

Health check: <http://localhost:8080/actuator/health>

## Test

```powershell
.\mvnw.cmd clean test
```

Tests that need the real database skip themselves when no database credentials are set, so the suite also runs in CI without secrets.

## Demo accounts

Seeded by migration `V11`. Password for all of them: `SwiftDrop@2026`

| Role | Email |
|---|---|
| Customer | `customer@swiftdrop.test` |
| Courier | `courier@swiftdrop.test` |
| Dispatcher | `dispatcher@swiftdrop.test` |
| Admin | `admin@swiftdrop.test` |
| Merchant ("Demo Mart") | `merchant@swiftdrop.test` |

## Database migrations

Migrations live in `src/main/resources/db/migration` (`V1` … `V21`). Hibernate only **validates** the schema (`ddl-auto=validate`) and Flyway is disabled at start-up, so the shared Neon database is never changed by accident.

To check or apply pending migrations on purpose:

```powershell
.\mvnw.cmd -DskipTests package
powershell -ExecutionPolicy Bypass -File scripts\apply-pending-migrations.ps1 info
powershell -ExecutionPolicy Bypass -File scripts\apply-pending-migrations.ps1 migrate <current> <target>
```

`migrate 20 21` only runs if the database is exactly at V20, so it cannot skip or repeat a version. Rules for the team:

- Never edit a migration that is already applied — add a new `V<next>__name.sql` instead.
- `status_history` rows cannot be deleted while their parcel exists (`ON DELETE RESTRICT`), so do not delete parcels.

## Merchant API (for online shops)

A shop signs in with its API key and creates deliveries from its own server.

```http
POST /api/v1/merchant/auth/token      { "clientId": "...", "clientSecret": "..." }
POST /api/v1/merchant/orders          Authorization: Bearer <token>
     { "externalReference": "DM-1234", "recipientName": "...", "dropoffAddress": "...",
       "weightKg": 1.2, "recipientEmail": "...", "recipientPhone": "..." }
```

The order waits in the merchant's **Orders** page until the merchant presses **Book delivery**; only then is a parcel created for the dispatcher. SwiftDrop then calls the shop's webhook endpoint at every status change, with automatic retries and a dead-letter queue the admin can review.

## Docker

```powershell
docker compose up -d rabbitmq                 # only RabbitMQ
docker compose --profile app up --build       # RabbitMQ + the backend app
```

The app container reads its settings from `.env`. The `postgres` service is an optional local database; the shared Neon database is used by default.

## Error responses

Every `/api/**` error is returned as JSON:

```json
{ "code": "FORBIDDEN", "message": "Merchant account is not approved yet" }
```

Validation errors also include `fieldErrors`. Modules with their own `*ApiErrors` advice keep their format; everything else uses this shared format. Unexpected errors are logged on the server and the client only receives a generic message.

## Git workflow

- Work on a feature branch created from **`dev`**, then open a pull request into **`dev`**.
- CI must be green before merging.
- `main` is the final, submitted version and is updated from `dev` by the team lead.
- Merge pull requests with **Create a merge commit**, so every member's commits stay in the history.

## Team

| Member | Name | Area |
|---|---|---|
| 1 | Ranadheera D.O. | Auth, users and security |
| 2 | Methmini S.W.P. | Delivery requests, quotes and confirmation |
| 3 | Piyasooriya S.P.T. | Tracking, status history and receipts |
| 4 | Abeywardhana L.K.I.N. | Merchant registration and approval |
| 5 | Herath H.M.I.U. | Merchant dashboard, orders and API keys |
| 6 | Wickramasinghe W.A.S.W. | Admin zones, pricing and reports |
| 7 | Shanali A.L.A.A. | Courier deliveries and proof of delivery |
| 8 | Jagoda G.C.G. | Dispatcher assignment and workloads |
| 9 | Naranpanawa H.M.R.R. | Notifications, webhooks and events |
| 10 | Dilshari P.D.M. | Platform, DevOps, migrations, integration and the AI assistant |

## Use of AI tools

AI assistants were used during development for code review, boilerplate, test scaffolding and documentation. Every suggestion was read, adapted and tested by the team before being committed, and all design decisions, database schema and business rules are the team's own.
