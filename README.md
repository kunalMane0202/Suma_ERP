# SUMA Tracking Tool

Enterprise ITSM platform: tickets and SLA management for client projects, workforce attendance and break monitoring with
in-app inactivity prompts, automated monthly attendance reports to Project Leads, on-demand and scheduled operational
report emails, and login security / IP activity monitoring.

| Layer | Technology |
|---|---|
| Frontend | React 18, Vite, TypeScript, React Router, Tailwind CSS, shadcn/ui-style components (Radix), Motion, Recharts, React Hook Form + Zod, Axios |
| Backend | Java 21, Spring Boot 3.4, Spring Security, Spring Data JPA / Hibernate, Bean Validation, springdoc OpenAPI, ShedLock |
| Database | PostgreSQL 16, Flyway migrations |
| Tests | JUnit 5, Mockito, Spring Boot Test + MockMvc, GreenMail, Vitest + React Testing Library, Playwright |
| Delivery | Docker, Docker Compose, GitHub Actions |

## Quick start (local development)

Prerequisites: Java 21, Maven 3.9, Node 22, PostgreSQL 16.

```bash
# 1. database (local PostgreSQL listens on port 5432; replace postgres if your admin role differs)
createuser -U postgres -h localhost -p 5432 -P suma   # role password: suma (dev only)
createdb -U postgres -h localhost -p 5432 -O suma suma
createdb -U postgres -h localhost -p 5432 -O suma suma_test    # for integration tests

# 2. backend (http://localhost:8080, Swagger at /swagger-ui.html)
cd backend
SUMA_DEMO_DATA=true mvn spring-boot:run      # demo data is optional

# 3. frontend (http://localhost:5173, proxies /api to the backend)
cd frontend && npm install && npm run dev
```

Sign in as `admin` / `Admin@12345` (development default — set `SUMA_ADMIN_PASSWORD` everywhere else).
With demo data, other accounts use password `Password@123`: `manager`, `tl.arjun`, `tl.sara`, `lead.kiran` (Project Lead), `l1.neha`, `l2.vikram`, `l3.omar`.

Workforce planning is available inside the ERP at **Workforce → Roster planning**; it uses the portal's JWT session, project permissions, employee directory, project memberships and attendance records. Create a draft for a selected project and date range to prepopulate active assigned employees, edit the date grid with version-checked autosaves, bulk-assign shifts, duplicate a previous roster, or use the rule-based generator. Existing CSV/Excel imports remain available. Configure staffing requirements from the **Shift types** section and scheduling limits/approval policy under **Settings → Roster Builder**. Approval is configurable; by default existing direct publication is preserved. The default reporting timezone is Asia/Kolkata.

The backend validates active employee/project membership, shift codes, duplicate days, overlapping assignments, rest periods, consecutive days and weekly hours before publication. Published rosters are snapshotted and later edits must be made as a new draft revision. Attendance reconciliation reads ERP attendance sessions and does not change attendance.

### Workforce planner limitations

Employee self-service includes published-shift viewing and correction requests. The current portal does not yet include a self-service shift-swap/availability UI, an administrator request inbox, drag-and-drop/clipboard/fill/undo editing, full-screen mode, a template authoring/import wizard, PDF/XLSX exports, or automatic email delivery. Recurring schedules and per-employee skills/availability/leave entry screens are also not exposed yet. The API accepts swap and availability requests for authorized clients. The rule-based generator uses configured project coverage, existing employee skills/availability/leaves where populated, weekly offs, leader designation, fairness, consecutive-day, weekly-hours and rest limits; it is not an optimization solver and reports staffing shortfalls for manual resolution. Configure schedules only after reviewing the generated draft.

## Docker Compose

```bash
cp .env.example .env    # then replace every secret
docker compose up --build
```

App on http://localhost:8081, captured emails (Mailpit) on http://localhost:8025. See `docs/deployment/DEPLOYMENT.md`.
The backend is also available on `127.0.0.1:18080` for the Vite development server's `/api` proxy.

## Tests

```bash
cd backend && mvn verify                 # unit + integration tests (needs the suma_test database)
cd frontend && npm test && npm run build
cd e2e && npm install && npx playwright test --trace off   # needs backend (demo data, SUMA_LOGIN_RATE_MAX=1000) + vite dev server running
```

## Documentation

| Document | Contents |
|---|---|
| [PROJECT_PLAN.md](PROJECT_PLAN.md) | Architecture, the 14 modules, assumptions, open business rules, roadmap |
| [DATABASE_SCHEMA.md](DATABASE_SCHEMA.md) | Tables, keys, indexes, duplicate-prevention rules, retention |
| [API_DOCUMENTATION.md](API_DOCUMENTATION.md) | Every REST endpoint with the permission it requires |
| [ROLE_PERMISSION_MATRIX.md](ROLE_PERMISSION_MATRIX.md) | Roles, permissions, Project Lead designation, data isolation |
| [SKILLS_AND_MCP.md](SKILLS_AND_MCP.md) | Tools, skills and MCP servers used to build this |
| [PROJECT_PROGRESS.md](PROJECT_PROGRESS.md) | Task-level status and test status |
| [OVERNIGHT_DEVELOPMENT_REPORT.md](OVERNIGHT_DEVELOPMENT_REPORT.md) | Handover: what was built and verified, limitations, next steps |
| [docs/deployment/DEPLOYMENT.md](docs/deployment/DEPLOYMENT.md) | Configuration reference and production checklist |
