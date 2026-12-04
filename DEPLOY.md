# SwiftDrop — cloud deployment (Render)

Two services, one managed database. RabbitMQ is **not** required: the only
`@RabbitListener` is `@Profile("worker")`, so the web service starts without a broker.

| Piece | Where | Notes |
|---|---|---|
| PostgreSQL | Neon (`ap-southeast-1`) | already migrated to **V21** |
| Backend | Render web service, Docker, `main` branch | `/actuator/health` |
| Frontend | Render static site, `main` branch | Vite build |

## 1. Backend

New → Blueprint → this repo → branch `main` (uses `render.yaml`).

Set these in the dashboard (they are `sync: false`, so Render asks for them):

| Variable | Value |
|---|---|
| `SWIFTDROP_DB_URL` | `jdbc:postgresql://<neon-host>/neondb?sslmode=require` |
| `SWIFTDROP_DB_USER` | `neondb_owner` |
| `SWIFTDROP_DB_PASSWORD` | Neon password |
| `SWIFTDROP_JWT_SECRET` | 48+ random characters |
| `SWIFTDROP_CORS_ORIGINS` | the frontend URL, e.g. `https://swiftdrop-frontend.onrender.com` |
| `GEMINI_API_KEY` | required for the AI assistant |
| `SWIFTDROP_ADMIN_EMAIL` / `_PASSWORD` | admin sign-in |

`SWIFTDROP_MIGRATIONS_ENABLED` stays `false` — the schema already exists and
`ddl-auto=validate` will fail fast if it ever drifts.

First build takes 6–10 minutes (Maven downloads the whole dependency tree).

## 2. Frontend

New → Blueprint → this repo → branch `main`.

| Variable | Value |
|---|---|
| `VITE_API_URL` | `https://<backend>.onrender.com/api` |
| `VITE_COURIER_API_URL` | `https://<backend>.onrender.com/api/v1/courier/deliveries` |

Vite inlines these at **build** time, so changing either one needs a redeploy,
not a restart. `public/_redirects` keeps React Router working on refresh.

## 3. After the first deploy

1. Put the real frontend URL into `SWIFTDROP_CORS_ORIGINS` and redeploy the backend.
2. Open `https://<backend>.onrender.com/swagger-ui.html` to confirm the API is up.
3. Register a customer, create a delivery, open Live Tracking end to end.

## Free-tier limits worth knowing

- The service sleeps after 15 minutes idle; the next request takes ~50 s to wake it.
  **Open the site a few minutes before any demo.**
- 512 MB RAM. `JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=70` keeps the heap inside it.
- SSE live tracking works, but a sleeping service drops open streams; the
  `useLiveTracking` hook falls back to 15-second polling.

## Rotate before handing the URL to anyone

Neon password, `SWIFTDROP_JWT_SECRET`, the Gemini key, the demo-shop API key and
the Gmail app password.
