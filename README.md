# Pipewise CRM

A CRM for a company's marketing team. Reps move leads through a pipeline (Lead → Prospect → Client, or Lost), log calls, meetings and emails, and follow up. Managers and admins see progress live.

- **Stack:** Java 17 + Spring Boot 4, PostgreSQL 18, React.
- **Design and decisions:** [docs/architecture](docs/architecture/README.md).

## Status

v2 is being built in phases on the `v2-foundation` branch. The v1 prototype is preserved at the git tag `v1-prototype`.

| Phase | Scope | State |
|---|---|---|
| 1. Foundation | Schema, multi-tenancy, login sessions, roles and permissions, audit/event log, Docker, CI | **Done** (backend) |
| 2. Core CRM | Accounts, contacts, deals and pipeline, activities, follow-ups, search, import/export, handover | **Done** (backend) |
| 3. Live and async | Live feed (WebSocket), overdue-follow-up emails, dashboard, targets | **Done** (backend) |
| 4. Web app | React + TypeScript rebuild with Zustand and TanStack Query | Next |
| 5. Production | Observability dashboards, load test, deployment runbook | |

Until phase 4, the `frontend/` folder still holds the v1 web app, which does not work with the v2 API.

## Run locally (without Docker)

Needs Java 17+, Node 24 and PostgreSQL 18.

```bash
# Once: create the databases
psql -U postgres -c "CREATE DATABASE crm" -c "CREATE DATABASE crm_test"

# Backend on :8080. Put spring.datasource.password=... in backend/local.properties (git-ignored).
cd backend
./mvnw spring-boot:run        # Windows: mvnw.cmd spring-boot:run
```

On first start, a demo company is created in workspace `demo`, with companies, contacts, deals at every stage, logged calls and meetings, and follow-ups (one of them overdue):

| Who | Email | Password |
|---|---|---|
| Admin | admin@pipewise.local | Admin@12345 |
| Managers | meera@pipewise.local, vikram@pipewise.local | Sales@12345 |
| Reps | priya@ / rahul@ / ananya@pipewise.local | Sales@12345 |

- **API explorer:** http://localhost:8080/swagger-ui.html
- **Health and metrics** (private port): http://localhost:8081/actuator/health and `/actuator/prometheus`
- **Email:** without `MAIL_HOST`, overdue-follow-up emails are written to the log instead of sent. To send real email, set `MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_PASSWORD` and `MAIL_FROM` (any SMTP server; see `.env.example`).

## Run everything in containers

```bash
cp .env.example .env     # fill in the secrets
docker compose up -d --build
```

Open http://localhost:8088. For anything public, put HTTPS in front of the `web` service.

## Tests

```bash
cd backend && ./mvnw test     # 79 tests against a real PostgreSQL (crm_test database)
```

CI (`.github/workflows/ci.yml`) runs:
- the backend tests against PostgreSQL;
- frontend lint, tests and build;
- both Docker image builds.

## Repository layout

```
backend/    Spring Boot API: identity/, sales/, activity/, handover/, live/, reporting/, shared/
frontend/   Web app (v1 until phase 4), Dockerfile + nginx.conf
docs/       architecture/ (design + decision records), v1-prototype/
.github/    CI
```
