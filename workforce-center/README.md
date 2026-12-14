# Workforce Intelligence Center

Standalone roster planning application: React/Vite, Spring Boot 3.4, Java 21, PostgreSQL 16, Flyway, and Docker Compose.

## Run with Docker Compose

1. Install Docker Desktop with Compose.
2. In this directory, copy `.env.example` to `.env`.
3. Replace both sample passwords with strong, unique values. `ADMIN_PASSWORD` must contain at least 12 characters.
4. From CMD or PowerShell, run:

   ```text
   docker compose up --build
   ```

5. Open <http://localhost:5175>. The browser's HTTP Basic prompt uses username `admin` and the `ADMIN_PASSWORD` value.

Compose exposes the web app only on `127.0.0.1:5175`; the API and PostgreSQL are internal to the Compose network. `docker compose down` stops the services but preserves the PostgreSQL volume. `docker compose down -v` deletes that database volume.

For an existing database, Flyway baselines the original schema at V1 and applies V2. The bootstrap runner creates the configured admin only if that username does not already exist; it does not reset an existing password. Set `ADMIN_USER` to use a different first admin username.

## Local development

Start PostgreSQL with `docker compose up -d db`, then from `backend` run:

```text
mvn test
mvn spring-boot:run
```

Set `DB_URL`, `DB_USER`, `DB_PASSWORD`, `ADMIN_USER`, and `ADMIN_PASSWORD` for a local backend process. The default JDBC URL is `jdbc:postgresql://localhost:5433/workforce`; Compose does not publish PostgreSQL's port, so either publish one for local development or change `DB_URL`. The Vite app can be started from `frontend` with `npm ci` and `npm run dev`; configure the Vite proxy to target the local API if using the dev server.

## Login and access

Authentication uses HTTP Basic and database-backed BCrypt password hashes. The bootstrap account has the `ADMIN` role. Administrators can create `PLANNER`, `APPROVER`, `EMPLOYEE`, or additional `ADMIN` accounts under **Settings → Account access**. Link planners/approvers to an employee record and allocate that employee to the project(s) they manage. Employee accounts can view their own published roster and submit leave, availability, shift-swap, and correction requests.

Unsafe API requests require the CSRF token returned by `GET /api/csrf`, sent in the header named in that response (`X-XSRF-TOKEN` by default). The frontend handles this token. On first startup, provide the configured bootstrap username/password when prompted; `Authentication required` generally means the browser credentials do not match an active `app_users` account. Existing database credentials are not overwritten by changing `.env`.

## Roster workflow

- Create a project and employee records, then allocate employees with optional allocation dates. Creating a roster automatically adds empty cells for active project employees allocated during the selected date range.
- Create manual/blank drafts, duplicate an earlier roster, apply a saved template, import CSV/Excel, or run the rule-based generator. Duplicate/recurring creation copies assignments by date offset; it does not evaluate a separate recurrence language.
- The grid supports daily, weekly, monthly, and annual date views; employee search; frozen employee columns; sticky dates; mouse drag selection; drag/drop shift copying; bulk assignment; shift swaps; clear; copy/paste; undo/redo; full-screen mode; and immediate server-side saving.
- Configure shift codes and per-project minimum staffing, required skills, and team-leader coverage. The generator assigns only against those requirements, and validation reports unsatisfied coverage rather than concealing it.
- Drafts can be validated and submitted. Approvers can approve/reject; authorized users can publish. Published versions are snapshotted, superseded versions archived, and revisions are created from published rosters. Changes to a published roster must be made through a revision or an approved employee request.
- Imports accept `.csv`, `.xlsx`, and `.xls` with `employee_id,date,shift` columns. Dates must be ISO `YYYY-MM-DD`; unknown employees and invalid shift codes are retained for validation rather than silently discarded.
- Reports can be downloaded as CSV, Excel (`.xlsx`), or PDF. The audit log records roster, configuration, employee, shift, approval, publication, and override activity.

## REST API

All endpoints are under `/api` and require HTTP Basic authentication except `GET /api/csrf`.

| Method and path | Purpose |
|---|---|
| `GET /projects`, `POST /projects` | List accessible projects; admin project creation |
| `GET /employees?projectId=…`, `POST /employees` | Project employee directory and employee upsert |
| `POST /projects/{id}/employees/{employeeId}` | Assign an employee to a project |
| `GET /shifts`, `POST /shifts` | List/configure shift codes |
| `GET /rosters?projectId=…`, `POST /rosters` | List/create project rosters |
| `GET /rosters/{id}`, `GET /rosters/{id}/entries` | Retrieve roster metadata and cells |
| `PUT /rosters/{id}/cells`, `/cells/bulk`, `/cells/swap` | Optimistic-version cell edit, bulk edit, and swap |
| `POST /rosters/{id}/generate`, `GET /rosters/{id}/validate` | Generate proposed assignments and validate |
| `POST /import` | Multipart CSV/Excel import (`projectId`, `name`, `startDate`, `endDate`, `timezone`, `file`) |
| `POST /rosters/{id}/submit`, `/approve`, `/reject`, `/publish`, `/archive`, `/revision` | Approval and publication workflow |
| `GET /rosters/{id}/history`, `/report`, `/export?format=csv\|xlsx\|pdf` | Historical snapshots and reports |
| `GET /templates?projectId=…`, `POST /rosters/{id}/template` | List and save templates |
| `GET/POST /projects/{id}/requirements` | Coverage minimums, skills, and team-leader rules |
| `GET/PUT /settings/roster`, `POST /users` | Admin scheduling configuration and account access |
| `GET /my/roster`, `GET/POST /requests`, `POST /rosters/{id}/requests` | Employee schedules and roster requests |
| `POST /requests/{id}/approve\|reject`, `GET/POST /leaves` | Request decisions and leave management |
| `PUT /employees/{id}/availability` | Recurring weekday availability and preferred shift |
| `POST /attendance`, `GET /rosters/{id}/attendance`, `POST /presence` | Verified attendance and separate application-presence events |
| `GET /audit?projectId=…` | Authorized audit history |

Cell writes require each cell's current `version`; stale writes return HTTP 409 instead of overwriting concurrent edits. Bulk updates are transactional. Roster creation, import, approval, publication, request decisions, and revisions also run transactionally.

## Validation and known limitations

- The automatic scheduler is a deterministic greedy planner, not Timefold or a globally optimal constraint solver. It uses configured staffing/skills/team-leader coverage, recurring weekday availability, approved leave, consecutive-day limits, weekly-hour limits, minimum rest, shift preferences, night rotation, and published cross-project assignments. Fairness is based on generated/assigned hours and night shifts; complex fairness objectives and employee-specific preferences beyond the stored shift preference are not optimized.
- If no coverage rules exist, automatic generation assigns no shifts and validation reports that no rules are configured. Schedules remain editable proposals until approved/published.
- `RECURRING` currently behaves like date-offset duplication. Advanced recurring-pattern authoring, solver optimization, shift preferences by date, and multi-week pattern generation are not implemented.
- Notifications are in-app database records only; there is no email, SMS, push, or external notification provider.
- Application-presence events use `POST /presence` and are stored separately from verified attendance. The app does not automatically infer physical attendance or integrate a biometric/time-clock provider. Existing attendance timestamps are local timestamps; reporting timezone is applied to presence-event reconciliation.
- Employee requests and leave approvals are supported, but no payroll, biometric, workforce forecasting, or external ERP integration is included. Role policies are intentionally coarse (`ADMIN`, `PLANNER`, `APPROVER`, `EMPLOYEE`), with project scope based on allocations.
- The frontend currently saves each edit immediately rather than staging offline drafts. Notifications are not real-time push; users reload to see other planners' changes. Database optimistic locking detects stale edits.
- PDF and Excel exports are basic tabular reports. Reporting layouts, localized formats, and large-roster export streaming are not configurable.
- Unit tests cover overnight shift duration and CSV escaping/formula neutralization. Database-backed workflow/concurrency tests and browser end-to-end tests still need to be run against a provisioned PostgreSQL instance.

## Verification

From `backend`, run `mvn test`. From `frontend`, run `npm ci`, `npm run build`, and `npm audit --omit=dev`. Validate Compose with `docker compose --env-file .env.example config --quiet`; build images with `docker compose --env-file .env.example build`.
