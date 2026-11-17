# Pipewise v2: architecture

A CRM for a company's marketing team. Reps work leads through a pipeline (Lead → Prospect → Client, or Lost), log what they do, and follow up. Managers and admins watch progress live. The system is built so that one deployment can serve many companies.

The "why" behind each choice is recorded in [decisions/](decisions/). The full API, with request and response shapes, is in Swagger at `/swagger-ui.html` when the app runs. Read those before changing a foundation.

## Shape

```
 Browser (React + TypeScript)
    │  HTTPS: REST /api/v1, WebSocket /ws
    ▼
 nginx ── serves the built web app, proxies /api and /ws (one origin: no CORS)
    │
    ▼
 Spring Boot (stateless; run N copies behind a load balancer)
 ┌──────────────────────────────────────────────────────────────┐
 │ identity   tenants, users, teams, roles → permissions, login  │
 │ sales      accounts, contacts, deals, pipeline,               │
 │            settings, search, CSV import / export              │
 │ activity   activities, tasks / follow-ups                     │
 │ handover   move a leaving rep's work to a colleague           │
 │ live       WebSocket feed, notifications, email    (phase 3)  │
 │ reporting  dashboards from rollup tables           (phase 3)  │
 │ shared     tenancy, errors, event log, retention              │
 └──────────────────────────────────────────────────────────────┘
    │
    ▼
 PostgreSQL 18 (one database; tenant_id on every business row)
```

It is a **modular monolith**: one deployable, with code split by business area. Modules call each other through services; where a dependency would point the wrong way (sales must not know about follow-ups), the module publishes an in-process event instead, e.g. `RecordLifecycle.Deleted`, which the activity module uses to cancel a deleted deal's follow-ups. See [ADR 0001](decisions/0001-modular-monolith.md).

## Data model

```
tenants ─┬─ users ── teams (manager_id → users)
         ├─ pipelines ── pipeline_stages (kind: OPEN | WON | LOST)
         ├─ lead_sources, lost_reasons            (configurable per company)
         ├─ accounts (companies) ─┬─ contacts (people)
         │                        └─ deals ── deal_stage_changes
         ├─ activities (call, meeting, email, note) → account / contact / deal
         ├─ tasks (follow-ups)                    → account / contact / deal
         ├─ monthly_targets (user, month)
         └─ events (partitioned by month): audit trail + activity feed
```

- **Lead / Prospect / Client** are the default pipeline stages of a deal. An account becomes a client (`customer_since`) when its first deal is won, and can keep buying through new deals.
- A deal belongs to an account, a contact, or both, so the CRM works for both business and individual customers.
- Business records are **soft-deleted** (`deleted_at`): reports and history survive, and a mistaken delete can be undone.
- Revenue is credited to the user who **closed** the deal (`closed_by`), even if the deal is later reassigned.

## Security model

| Concern | How |
|---|---|
| Who you are | Short-lived access token (15 min JWT, kept in memory) + rotating refresh token in an HttpOnly, SameSite=Strict cookie. [ADR 0004](decisions/0004-sessions-and-tokens.md) |
| Which company | `tenant_id` from the token; Hibernate adds it to every query and insert, failing closed. [ADR 0002](decisions/0002-multi-tenancy.md) |
| What you may do | Role → permissions (`MANAGE_USERS`, `EXPORT_DATA`, …), checked with `@PreAuthorize`. |
| Whose records | Access scope: admin = everyone, manager = their team, rep = themselves. Out-of-scope records return 404. |
| Who did what | Every change is written to `events` in the same transaction, with the changed fields' old and new values. |
| Brute force | Per account + IP throttle with Retry-After. Unknown emails take as long as wrong passwords. |

## Scale assumptions (to be confirmed with the client)

| Quantity | Assumed | Headroom in this design |
|---|---|---|
| Users per company | 10–500 | Users are listed without paging; add paging past ~2,000 |
| Events | ~200 per user per day | 500 users ≈ 36 M rows/year ≈ 5–6 GB; monthly partitions keep each one small, and retention drops old months instantly |
| Requests | < 50 per second | One instance handles this; the app is stateless, so add instances behind the load balancer |

What changes when there is more than one instance is listed in [ADR 0006](decisions/0006-scaling-path.md).

## Running

- **Local development:** see the root [README](../../README.md).
- **Everything in containers:** `cp .env.example .env`, fill it in, then `docker compose up -d --build`.
- **CI:** `.github/workflows/ci.yml` runs backend tests against real PostgreSQL, frontend lint, tests and build, and builds both images.
