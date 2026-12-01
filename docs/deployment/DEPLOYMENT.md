# Deployment guide

## Free-tier preview (Neon + Render + Vercel)

This setup is intended for a demo or evaluation, not production. Render's free
web service sleeps after 15 minutes without traffic, can take about a minute to
wake, and has ephemeral storage. Uploaded files can be lost when it restarts.
Email delivery also needs an SMTP provider; without one, queued messages are
not delivered. Vercel's Hobby plan and Render's free services have usage and
eligibility limits, so check the provider terms for your intended use.

1. Create a Neon Postgres project on the free plan in Singapore
   (`aws-ap-southeast-1`), and use its default branch.
2. In Render, create a Blueprint from this repository's `render.yaml`. Choose
   the free plan. Use Neon's pooled connection for `SUMA_DB_URL` and its
   direct connection for `SUMA_DB_MIGRATION_URL`; convert each URL to
   `jdbc:postgresql://...` and include `?sslmode=require`. Set
   `SUMA_DB_USER` and `SUMA_DB_PASSWORD` from the same Neon connection details.
   Choose a strong `SUMA_ADMIN_PASSWORD`.
3. In Vercel, import the repository with `frontend` as the root directory.
   Its `vercel.json` sends `/api/*` through Render so the refresh cookie stays
   same-site. If Render assigns a different service URL, update the API rewrite
   in `frontend/vercel.json` to that URL and redeploy Vercel.
4. Set Render's `SUMA_CORS_ORIGINS` and `SUMA_PUBLIC_URL` to the exact Vercel
   production URL, then redeploy the backend.
5. After the Render health check passes, open the Vercel URL and sign in with
   `admin` and the `SUMA_ADMIN_PASSWORD` set for Render. Change that password
   after first sign-in.

The Render Blueprint generates the JWT and encryption secrets. Keep the
database password and administrator password in provider secret settings only;
do not commit them or paste them into chat.

## Configuration reference (environment variables)

| Variable | Purpose | Default (dev) |
|---|---|---|
| `SUMA_DB_URL` / `SUMA_DB_USER` / `SUMA_DB_PASSWORD` | PostgreSQL application connection | `jdbc:postgresql://localhost:5432/suma`, `suma`, `suma` |
| `SUMA_DB_MIGRATION_URL` | Direct PostgreSQL URL used by Flyway; use Neon `DATABASE_URL_UNPOOLED` here | Falls back to `SUMA_DB_URL` |
| `SUMA_JWT_SECRET` | HMAC key for access tokens, **≥ 32 bytes, required in production** | insecure dev value |
| `SUMA_ACCESS_TTL_MINUTES` / `SUMA_REFRESH_TTL_HOURS` | Access token and session lifetime | 15 / 14 |
| `SUMA_ENCRYPTION_KEY` | Key for integration credentials (AES-256-GCM). Rotating it makes stored credentials unreadable. | dev value |
| `SUMA_ADMIN_USERNAME` / `SUMA_ADMIN_EMAIL` / `SUMA_ADMIN_PASSWORD` | Bootstrap administrator, created only when missing | `admin` / `admin@suma.local` / `Admin@12345` |
| `SUMA_TRUSTED_PROXIES` | Comma-separated CIDRs whose `X-Forwarded-For` is honoured. Leave empty when clients connect directly. | empty |
| `SUMA_CORS_ORIGINS` | Allowed browser origins | `http://localhost:5173,http://localhost:4173` |
| `SUMA_COOKIE_SECURE` | Mark the refresh cookie `Secure` (set `true` behind HTTPS) | `false` |
| `SUMA_SMTP_HOST` / `PORT` / `USER` / `PASSWORD` / `AUTH` / `STARTTLS`, `SUMA_MAIL_FROM` | Outgoing email | `localhost:1025` (Mailpit) |
| `SUMA_PUBLIC_URL` | Public frontend URL used in account setup and password reset links | `http://localhost:5173` (Compose: `http://localhost:8081`) |
| `SUMA_SCHEDULING_ENABLED` | Run background jobs on this node | `true` |
| `SUMA_LOGIN_RATE_MAX` / `SUMA_LOGIN_RATE_WINDOW` | Login attempts per IP per window (seconds) | 20 / 300 |
| `SUMA_UPLOADS_DIR` | Attachment storage path (persistent volume) | `./uploads` |
| `SUMA_API_DOCS_ENABLED` | Serve Swagger UI and OpenAPI JSON (set `false` in production) | `true` |
| `SUMA_DEMO_DATA` | Seed demonstration data — **never in production** | `false` |

## Production checklist

1. Generate fresh `SUMA_JWT_SECRET` and `SUMA_ENCRYPTION_KEY`; keep them in a secret manager, not in the image.
   For Neon, use its pooled connection as `SUMA_DB_URL` and its direct/unpooled connection as `SUMA_DB_MIGRATION_URL`. Convert each to JDBC form (`jdbc:postgresql://...`) and set the matching `SUMA_DB_USER` and `SUMA_DB_PASSWORD`.
2. Set `SUMA_ADMIN_PASSWORD`, sign in, change it again from Profile.
3. Serve over HTTPS and set `SUMA_COOKIE_SECURE=true`.
4. Configure `SUMA_TRUSTED_PROXIES` to exactly your load balancer / ingress ranges. The bundled nginx overwrites `X-Forwarded-For` with the client address; if another proxy sits in front of it, switch nginx to `$proxy_add_x_forwarded_for` and trust both hops.
5. Point SMTP at your relay and verify each project's Project Lead email in the UI before the 1st of the month.
6. Set `SUMA_PUBLIC_URL` to the externally reachable frontend origin so account setup and password reset emails link to the right site.
7. Set the attendance reporting timezone and policy thresholds (Configuration → Attendance). Break limits are intentionally empty until your organisation defines them.
8. Back up the PostgreSQL volume and the uploads volume.
9. Set `SUMA_API_DOCS_ENABLED=false`. With `SUMA_COOKIE_SECURE=true` the backend refuses to start if the JWT secret or encryption key are still the development defaults.
10. Running several backend instances is supported: ShedLock makes each scheduled job run on one node at a time. The session-validation cache is per node (20 s), so a terminated session can survive up to 20 s on other nodes.

## Scheduled jobs

| Job | Schedule | Purpose |
|---|---|---|
| attendance-reconciliation | every 5 min | close expired sessions; close sessions without heartbeat (missing logout, closed at last heartbeat) |
| idle-processing | every 2 min | server-side idle detection from heartbeats |
| break-reminders | every minute | reminders, limit-exceeded alerts, follow-ups (once per sequence) |
| daily-attendance-summary | hourly :20 | persist yesterday's summaries, notify exceptions; month summary at month end |
| monthly-attendance-report | hourly :05 | on/after the 1st at the configured hour, generate last month's report per project (idempotent) |
| email-delivery | every minute | deliver queued email with exponential backoff |
| sla-breach-detection | every minute | response/resolution breaches, percentage escalations |
| ticket-pending-reminders | hourly :40 | pending-ticket reminders, auto-close resolved tickets |
| integration-sync | every minute | run enabled integrations whose interval elapsed |
| retention-cleanup | daily 03:15 UTC | apply retention settings |

Execution history: Configuration → Scheduled jobs (`job_execution_log`).
