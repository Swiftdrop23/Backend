# SwiftDrop Backend

Spring Boot backend for **SwiftDrop – Parcel Delivery & Courier Management System** (EAD group assignment, 10 members).

| | |
|---|---|
| Language | Java 21 |
| Framework | Spring Boot 4.1 (Web MVC, Data JPA, Validation, AMQP, Actuator) |
| Database | PostgreSQL (shared Neon database), schema managed by Flyway migrations |
| Messaging | RabbitMQ |
| Build | Maven wrapper (`mvnw`) |
| CI | GitHub Actions – tests + Docker image build on every push to `dev` / `main` |

## Modules

| Package | Area |
|---|---|
| `parcel` | Parcel creation and legacy parcel API |
| `deliveryrequest` | Delivery quotes, confirmation, cancellation, customer queries |
| `pricing` | Zone and weight based pricing |
| `dispatcher` | Courier assignment |
| `courier` | Courier deliveries and proof of delivery |
| `tracking` | Public tracking, status history, live tracking (SSE), receipt PDF |
| `notification` | Notifications and webhooks |
| `merchant` | Merchant API keys, tokens, orders and dashboard |
| `merchant.registration` | Merchant sign-up and admin approval |
| `common.error` | Shared JSON error responses for all `/api/**` endpoints |

## Prerequisites

- JDK 21 (Temurin recommended)
- IntelliJ IDEA (recommended) or any IDE
- Docker Desktop – only if you want to run RabbitMQ / Postgres / the app in containers

## Configuration

All secrets come from environment variables. **Never commit passwords.**

When running from IntelliJ, create `local.properties` in the project root (it is git-ignored and loaded automatically):

```properties
SWIFTDROP_DB_URL=jdbc:postgresql://<host>/<database>?sslmode=require
SWIFTDROP_DB_USER=<user>
SWIFTDROP_DB_PASSWORD=<password>
SWIFTDROP_RABBITMQ_USER=<user>
SWIFTDROP_RABBITMQ_PASSWORD=<password>
SWIFTDROP_ADMIN_EMAIL=<admin email>
SWIFTDROP_ADMIN_PASSWORD=<admin password>
```

Ask the team lead for the shared Neon values. For Docker, copy `.env.example` to `.env` and fill in the same keys.

## Run

From IntelliJ: open `BackendApplication` and click **Run**. The API starts on <http://localhost:8080>.

From a terminal:

```powershell
.\mvnw spring-boot:run
```

Health check: <http://localhost:8080/actuator/health>

## Test

```powershell
.\mvnw clean test
```

Tests that need the real database skip themselves when no database credentials are set, so the suite also runs in CI without secrets.

## Database migrations

Migrations live in `src/main/resources/db/migration` (`V1` … `V9`). Hibernate only **validates** the schema (`ddl-auto=validate`) and Flyway is disabled at start-up, so the shared Neon database is never changed by accident.

To check or apply pending migrations on purpose:

```powershell
.\mvnw.cmd -DskipTests package
powershell -ExecutionPolicy Bypass -File scripts\apply-pending-migrations.ps1 info
powershell -ExecutionPolicy Bypass -File scripts\apply-pending-migrations.ps1 migrate <current> <target>
```

`migrate 8 9` only runs if the database is exactly at V8, so it cannot skip or repeat a version. Rules for the team:

- Never edit a migration that is already applied – add a new `V<next>__name.sql` instead.
- `status_history` rows cannot be deleted while their parcel exists (`ON DELETE RESTRICT`), so do not delete parcels.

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
- Credit teammates in commits with a `Co-authored-by:` line.
