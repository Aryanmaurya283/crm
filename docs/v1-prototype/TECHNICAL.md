# CRM: Technical Design & Decisions

This document explains **how the system works and why it is built this way**: each choice, the alternatives considered, and the trade-offs. It also lists the honest limitations and what to do about them at larger scale.

---

## 1. What the system does

- **Marketing persons** own clients and move each one through a 3-stage pipeline: **Lead → Prospect → Client**. They log calls, meetings, emails and notes, schedule follow-ups, and track deal value (expected value, then the closed value once won).
- **Admins** watch everything **live**: a real-time activity feed, per-person dashboards (pipeline, conversion, revenue, activity charts), a leaderboard, user management and client reassignment.

## 2. Architecture

```mermaid
flowchart LR
    subgraph Browser
        UI[React SPA<br/>Vite build]
    end
    subgraph "Spring Boot (Java 17)"
        F[JWT filter<br/>+ rate limiter] --> C[REST controllers]
        C --> S[Services<br/>business rules, @Transactional]
        S --> R[JPA repositories]
        S --> Q[StatsQueries<br/>SQL aggregates]
        S --> E[EventService]
        E -- after commit --> B[STOMP broker<br/>/topic/...]
    end
    DB[(PostgreSQL)]
    UI -- "HTTPS /api (JSON)" --> F
    UI <-- "WebSocket /ws (STOMP)" --> B
    R --> DB
    Q --> DB
    E --> DB
```

**Layering:** controller (HTTP and validation) → service (business rules, transactions, access checks) → repository (data). Controllers never touch entities directly; responses are DTO records, so internal fields such as `passwordHash` can never leak, and the API shape stays stable when entities change.

**One deployable backend + one static frontend.** This is a modular monolith, which is the right size for one team and one database. Microservices would add network calls, distributed transactions and operational overhead without solving any problem this system has.

## 3. Technology choices

| Area | Chosen | Why | Alternatives and why not |
|---|---|---|---|
| Backend language/framework | **Java 17 + Spring Boot 4.1** | Requested stack. Mature and strongly typed; Spring Security, Data JPA, Validation and WebSocket are first-party and integrate cleanly. Java 17 is an LTS release. | **Node/Express**: fewer built-in guarantees for transactions and security, and more assembly required. **Quarkus/Micronaut**: faster startup, but a smaller ecosystem and less familiar to most teams. |
| Database | **PostgreSQL** | Relational data with real relationships (user → clients → activities). ACID transactions, `NUMERIC` for money, `TIMESTAMPTZ`, partial indexes, and the `FILTER` and `date_trunc` functions used by reports. | **MySQL**: workable, but lacks `FILTER` and is weaker on timezone types. **MongoDB**: the data is relational and reports need joins and aggregates, so a document store adds work with no benefit. |
| Schema management | **Flyway** SQL migrations, `ddl-auto=validate` | The schema is versioned in Git (`V1__init.sql`, `V2__…`) and applied identically in every environment. Hibernate only *validates* that entities match. | `ddl-auto=update` is unsafe in production: it can't rename or drop columns and isn't reviewable. **Liquibase**: equivalent, but uses XML/YAML instead of plain SQL. |
| ORM + reporting | **JPA/Hibernate** for writes, **plain SQL** (`NamedParameterJdbcTemplate`) for dashboards | JPA suits entity CRUD with rules (dirty checking, `@Version`). Aggregation is a SQL job: the database counts and sums, and only small result sets return. This is a light form of CQRS. | Doing everything in JPA forces loading rows into Java to aggregate (the first version did this; it was replaced). **jOOQ**: excellent, but one more library and a code-generation step. |
| Auth | **Stateless JWT (HS256)** bearer tokens, **BCrypt** passwords | No server-side session store. The same token authenticates REST calls *and* the WebSocket CONNECT, and the backend scales horizontally without sticky sessions. | **Server sessions + cookie**: simpler revocation but needs CSRF protection and shared session storage when scaled. **OAuth2/Keycloak**: right for single sign-on across apps, overkill for one internal tool. |
| Real-time | **WebSocket + STOMP** (Spring simple broker) | Server push with zero polling. STOMP adds topics and per-subscription authorisation on top of raw WebSocket. | **Polling**: wasteful and delayed. **Server-Sent Events**: fine for one-way updates, but per-topic auth is more manual. **Socket.IO**: a Node ecosystem; no first-class Spring support. |
| Frontend | **React 19 + Vite** (JavaScript) | Requested stack. Vite gives instant dev reloads and an optimised, code-split production build. | **Next.js**: server-side rendering and SEO aren't needed for an internal app behind a login. **Angular**: heavier, with more boilerplate. **CRA**: deprecated. |
| Styling | **Tailwind CSS 4** | A consistent design system through utility classes, no CSS file sprawl, and only the classes in use are shipped. | **MUI/Ant Design**: faster for stock widgets, but a heavy bundle and harder to make the app look like its own product. |
| Charts | **Recharts** | Declarative React charts with tooltips built in. Lazy-loaded, so it only downloads when a chart is shown. | **Chart.js**: canvas-based and imperative. **D3**: maximum control at much higher effort. |
| Live client | **@stomp/stompjs** | Standard STOMP client with automatic reconnect. | SockJS fallback: unnecessary, since every modern browser supports WebSocket. |
| API docs | **springdoc-openapi** (Swagger UI at `/swagger-ui.html`) | Docs are generated from the code, so they can't drift from it. Endpoints can be tried in the browser after clicking *Authorize*. | A hand-written Postman collection goes stale. |
| Tests | **JUnit 5 + MockMvc + real PostgreSQL**, **Vitest** | See §11. | — |

## 4. Data model

```mermaid
erDiagram
    users ||--o{ clients : owns
    users ||--o{ activities : logs
    users ||--o{ follow_ups : "is due to"
    users ||--o{ events : "performed"
    clients ||--o{ activities : has
    clients ||--o{ follow_ups : has
    clients |o--o{ events : "about (nullable)"

    users {
        bigserial id PK
        varchar email UK
        varchar password_hash
        varchar role
        bool active
        int token_version
    }
    clients {
        bigserial id PK
        varchar name
        varchar stage
        numeric expected_value
        numeric closed_value
        bigint owner_id FK
        timestamptz converted_at
        bigint version
    }
    activities {
        bigserial id PK
        bigint client_id FK
        bigint user_id FK
        varchar type
        text description
        timestamptz occurred_at
    }
    follow_ups {
        bigserial id PK
        bigint client_id FK
        bigint user_id FK
        varchar title
        timestamptz due_at
        bool done
    }
    events {
        bigserial id PK
        bigint actor_id FK
        bigint client_id FK
        varchar client_name
        varchar type
        varchar message
        timestamptz created_at
    }
```

Design decisions:

- **Money is `NUMERIC(14,2)` ↔ `BigDecimal`**, never `float`/`double`, because binary floating point can't represent 0.1 exactly, and rounding errors in revenue totals are unacceptable.
- **All timestamps are `TIMESTAMPTZ` (stored in UTC) ↔ `Instant`.** "Today" and "this month" are computed in a configurable **business time zone** (`app.timezone=Asia/Kolkata`), not the server's OS zone, so moving the server to a UTC cloud machine doesn't shift the dashboards.
- **Enums are stored as `VARCHAR` with a `CHECK` constraint** (`@Enumerated(STRING)`), not ordinals: reordering the Java enum can't corrupt data, and the values are readable in SQL.
- **Stage history and the activity feed share one append-only `events` table.** It records who did what, when, and to which client, and it powers both the admin live feed and each client's history. `client_name` is copied in so the feed still reads correctly after a client is deleted (`client_id` becomes NULL via `ON DELETE SET NULL`).
- **Activities and follow-ups cascade-delete with their client**; events don't (it's an audit trail).
- **Indexes** match the actual queries: `(owner_id)`, `(stage)`, `(user_id, occurred_at)`, `(user_id, done, due_at)`, `(created_at DESC)`, `(actor_id, created_at DESC)`, and a partial index on converted clients.

## 5. Security model

| Concern | How it's handled |
|---|---|
| Password storage | BCrypt (salted, deliberately slow). Hashes never leave the server, because DTOs exclude them. |
| Authentication | `POST /api/auth/login` returns a signed JWT (12-hour expiry) containing user id, role and **token version**. The HMAC secret lives in git-ignored `local.properties` or an environment variable. |
| Revocation | On **every** request the filter reloads the user and rejects the token if the account is **deactivated** or the token's version is out of date. Changing a password increments `token_version`, which **logs out every other session instantly**, with no blacklist table needed. The tab that made the change gets a fresh token. |
| Brute force | `LoginAttemptLimiter`: after 5 failures for the same **email + IP** within 15 minutes, logins return **429**. Keying on IP as well means an attacker can't lock a real user out from elsewhere. |
| User enumeration | Unknown emails still run a BCrypt comparison (against a dummy hash) and get the same message as a wrong password, so neither the response nor its timing reveals which emails exist. |
| Authorisation | URL rules (`/api/admin/**` and `/api/users/**` are admin-only) **plus** row-level checks in the service layer: a marketing person's queries are always forced to their own `owner_id`. |
| 404 vs 403 | Another person's client returns **404**, not 403, so a marketing person can't probe which client ids exist. |
| Mass assignment | Request bodies are dedicated records (`Requests.SaveClient`, …), not entities. A marketing person sending `ownerId` is ignored; they can't create clients for someone else. |
| WebSocket | The token is checked on STOMP **CONNECT**. Every **SUBSCRIBE** is authorised: `/topic/admin/**` is admins only, and `/topic/users/{id}/events` is only that user. Anything else is refused and the connection closed. |
| CSRF | Not applicable: the API authenticates with an `Authorization` header that browsers never attach automatically (unlike cookies), so CSRF protection is disabled on purpose. |
| CORS | Only the configured frontend origin (`app.cors.allowed-origins`). |
| Input validation | Bean Validation on every request record (lengths, non-negative money, valid enums). Invalid input gets a 400 with a readable reason. |
| Error leakage | `ApiExceptionHandler` maps known errors to clean JSON. Unexpected exceptions are logged server-side and return a generic 500 with no stack trace. |
| Headers | Spring Security defaults: `X-Content-Type-Options`, `X-Frame-Options: DENY`, and no-cache headers on API responses. |

**Known trade-off:** the browser keeps the JWT in `localStorage`. That is simple and works for WebSocket auth, but a successful XSS attack could read it. Mitigations: React escapes all output, there's no `dangerouslySetInnerHTML`, and tokens expire and are revocable. A stricter alternative is an `HttpOnly` cookie, which brings back CSRF handling; see §13.

## 6. Real-time design

1. A service performs a change (for example, a stage move) inside a database transaction and calls `EventService.record(...)`.
2. `record` inserts a row into `events` and publishes an in-memory Spring event.
3. A `@TransactionalEventListener` runs **only after the transaction commits** and pushes the event to:
   - `/topic/admin/events`, which every admin dashboard listens to;
   - `/topic/users/{ownerId}/events`, if someone *else* (such as an admin) changed that person's client.
4. The browser holds **one shared STOMP connection** (`lib/live.js`) with auto-reconnect. Pages subscribe through the `useLiveTopic` hook. The admin feed prepends new items with a highlight, and dashboards refetch their numbers, debounced so a burst of events triggers a single refresh.

**Why after commit?** If the transaction rolls back (for example, a validation error later in the method), the admin never sees an action that didn't happen.

**Why the database table plus a push, rather than push only?** The table is the source of truth: a page load fetches history over REST, and the socket only delivers what's new. Nothing is lost if a browser was offline. Reconnecting and reloading always gives the correct state.

## 7. Concurrency: optimistic locking

Two people editing the same client must not silently overwrite each other.

- `clients.version` is mapped with JPA **`@Version`**: every update runs `UPDATE … WHERE id=? AND version=?` and increments it.
- The edit form sends the `version` it loaded. If the stored version has changed since, the API returns **409 Conflict** ("Someone else changed this client…") instead of overwriting.
- Two transactions racing at the exact same moment are caught by Hibernate's version check, which also produces a 409.
- Responses are built **after flushing**, so the client always gets the new version back. (A test caught a bug here: without the flush, the old version was returned and the next legitimate save was wrongly rejected.)

**Why optimistic rather than pessimistic locking (`SELECT … FOR UPDATE`)?** Conflicts are rare in a CRM, so it's better not to hold database locks while a person is typing.

## 8. Reporting & performance

- Every dashboard number is produced by **SQL aggregation** in `StatsQueries`. For example:
  ```sql
  SELECT owner_id,
         count(*) FILTER (WHERE stage = 'LEAD') AS leads, …,
         coalesce(sum(closed_value) FILTER (WHERE stage = 'CLIENT'), 0) AS revenue_won
  FROM clients GROUP BY owner_id
  ```
  Daily, weekly and monthly series use `date_trunc(…, ts AT TIME ZONE :tz)`. The response size doesn't grow with the data: only a few rows per person come back, and Java fills empty days with zeros.
- **Keyset (seek) pagination** for the activity feed: "load older" sends the `(createdAt, id)` of the last row loaded, and the query continues with `WHERE created_at < :t OR (created_at = :t AND id < :id)`. Unlike `OFFSET`, it stays fast deep into history and doesn't skip or repeat rows when new events arrive at the top. This is tested.
- **No N+1 queries:** list queries use `JOIN FETCH` for owners and users, and `open-in-view` is disabled so lazy loading can't hide queries in the view layer.
- **Frontend:** routes are **lazy-loaded** (one chunk per page). The first load is ~94 KB gzipped, and the chart library (~107 KB gzipped) downloads only when a chart is shown. Live refreshes are debounced, and the pipeline board updates **optimistically**: the card moves instantly and reverts if the server refuses.

## 9. Sales-team features: how they're built and why

| Feature | How it works | Design decision |
|---|---|---|
| **Lead source** | Each client has a `source` (Website, Referral, Walk-in, Cold call, Social media, Event, Advertisement, Other), stored as `VARCHAR` + `CHECK`. | The **source report is a cohort view**: of the leads *added* in the period, how many from each source were won and what they're worth. This answers "which channel brings the best leads?"; counting wins by date alone would credit a source for leads added months earlier. |
| **Date ranges** | Dashboards take `from` and `to` (inclusive, business time zone). Presets: this month, last month, last 7/30 days, this quarter, this year, or custom. | The range lives in the **URL** (`?from=…&to=…`), so a filtered view survives a refresh and can be bookmarked or shared. Charts pick their bucket size automatically (day ≤ 2 months, week ≤ 1 year, month beyond) so they stay readable. Ranges over 5 years are rejected. |
| **Monthly targets** | `monthly_targets (user_id, month, revenue_target, conversions_target)` with `UNIQUE (user_id, month)`. Progress is computed live from actual wins. | Saving uses PostgreSQL's **upsert** (`INSERT … ON CONFLICT DO UPDATE`), so "set target" is one idempotent statement. Achievement is never stored, only derived, so it can't drift out of sync with real deals. |
| **CSV export** | Clients (with the same filters as the list) and, for admins, every activity in a period. | UTF-8 **with a byte-order mark** so Excel shows ₹ and Indian names correctly. Every cell is guarded against **CSV/formula injection**: a value starting with `=`, `@` or a non-numeric `+`/`-` is prefixed with `'`, so `=HYPERLINK(…)` in a client name can't run when an admin opens the file. Phone numbers like `+91 98…` are left alone. Exports follow the same visibility rules as the screens. |
| **CSV import** | Up to 5,000 rows / 2 MB. Headers can be in any order or case and accept common aliases ("Mobile", "Deal value", "Lead source"…). | Parsed with **Apache Commons CSV** (quoted fields, commas and line breaks inside cells), not `split(",")`. Each row is validated on its own: **good rows are imported, bad rows are reported with their line number and reason**. That's what users expect from spreadsheet imports; an all-or-nothing import fails a 2,000-row file over one typo. **Duplicates** are skipped by email (case-insensitive) or phone (last 10 digits, so `+91 98765-43210` = `9876543210`), against existing clients and earlier rows in the same file. Marketing persons always import into their own name; admins pick owners per row (`Owner email`) or a default. One summary event ("imported 42 clients") goes to the live feed, rather than 42 separate events. |
| **Notifications** | Stored in `notifications` and pushed live to `/topic/users/{id}/notifications`. Sent when: a client is assigned to you (create, reassign, import); your client is moved away from you; someone else changes your client's stage; a deal is won (to admins); a follow-up becomes overdue. | **Stored and pushed**, like the activity feed: nothing is lost while someone is offline, and the bell catches up on load. They're sent after commit, so a failed action never notifies anyone. Nobody is notified about their own actions. Read state is per user, and marking someone else's notification returns 404. |
| **Overdue follow-up job** | A `@Scheduled` job runs every minute. | It claims and reads in **one statement**: `WITH claimed AS (UPDATE follow_ups SET overdue_notified = TRUE WHERE … RETURNING …)`. Each follow-up is announced **exactly once**, even if two backend instances run the job at the same moment, with no distributed lock needed. The migration marks already-overdue follow-ups as notified, so turning the feature on doesn't flood everyone. |
| **Quick search (Ctrl+K)** | `/api/search` returns at most 8 clients and (admins only) 5 people. A command palette with keyboard navigation, also listing pages to jump to. | Input is **debounced** (180 ms), and stale responses are ignored. LIKE wildcards typed by the user are **escaped** (`escape '!'`), so searching "50%" finds "50% Discount Store" instead of matching everything. Marketing persons only ever search their own clients. |

## 10. Frontend structure

```
src/lib/api.js         fetch wrapper: adds the token, throws ApiError with the server message, logs out on 401
src/lib/auth.jsx       AuthProvider: login/logout/changePassword, restores the session on reload
src/lib/live.js        one shared STOMP connection + useLiveTopic / useLiveStatus hooks
src/lib/useData.js     load/reload data with race protection (stale responses are ignored)
src/lib/useLiveFeed.js REST history + live prepend + keyset "load older"
src/components/        Layout, UI kit, charts, EventFeed, forms, ErrorBoundary
src/pages/             one file per screen; admin pages under pages/admin
```

- Every page sits behind an **error boundary**, so a bug shows an error card rather than a blank app.
- Stage colours come from a colour-blind-validated palette and are **always paired with a text label**, so meaning never depends on colour alone.

## 11. Testing strategy

**53 automated tests, all passing:** `cd backend && ./mvnw test` (46) and `cd frontend && npm test` (7).

| Suite | What it proves |
|---|---|
| `AuthTest` | Login; identical answers for wrong password and unknown email; 401 without or with a forged token; **429 rate limit**; **deactivation revokes existing tokens**; **password change logs out other sessions** but keeps the current one. |
| `AccessControlTest` | Marketing persons only see their own clients; someone else's client is a **404** on read, update, stage change, activity and timeline; admin endpoints return 403; `ownerId` can't be spoofed; reassignment moves access. |
| `PipelineTest` | Conversion records the closed value, date and exact history text; the expected value is the default; moving back out of Client clears the win; a **stale version gets 409**; deal changes are logged; validation messages; follow-ups go overdue and complete; **keyset pagination has no gaps or repeats**. |
| `StatsTest` | Team and per-person dashboards add up exactly (pipeline, revenue, conversion %, today's activities, by-type counts, day/week/month series); an empty database returns zeros. |
| `LiveUpdatesTest` | Over a **real WebSocket**: the admin receives a marketing action instantly; the owner is notified when an admin changes their client; a marketing person is **disconnected** for subscribing to the admin topic; a forged token can't connect. |
| `FeaturesTest` | The **source report** credits the right channel; date ranges filter correctly and pick sensible chart buckets; invalid ranges are rejected; **targets** upsert and track this month's wins; **CSV export** contains only your clients and neutralises formulas; **CSV import** imports good rows and reports bad ones (missing name, bad email, duplicate email or phone, unknown source) with line numbers, and parses `"₹1,50,000"`; admin import assigns owners and notifies them; **notifications** reach the right people and read state is private; the **overdue job notifies exactly once**; **search** respects visibility and escapes wildcards. |
| `UnitTests` | Indian-format money; the rate limiter's window and expiry, using a controllable clock. |
| `format.test.js` | Frontend money, lakh/crore, relative time, query-string helpers, and date-range presets (including month and year boundaries). |

**Why integration tests against real PostgreSQL rather than H2 or mocks?** The reporting SQL uses PostgreSQL-specific features (`FILTER`, `date_trunc`, `AT TIME ZONE`). H2 would either fail on them or behave subtly differently, so tests would pass while production broke. The tests boot the whole application (security filters, transactions, migrations) against a separate `crm_test` database that is wiped before each test.

These tests found three real bugs before release: Java's `en-IN` formatting printed "₹125,000" instead of "₹1,25,000"; a stale `version` came back after a save; and an admin-created client could end up owned by the admin.

*Next step when Docker is available:* use **Testcontainers**, so the tests start their own throwaway PostgreSQL with no local setup.

## 12. Operations

- **Health:** `GET /actuator/health` (with liveness/readiness groups) for load balancers and Kubernetes probes. Nothing else from Actuator is exposed.
- **API docs:** `/swagger-ui.html` (disable in production with `springdoc.api-docs.enabled=false`).
- **Configuration:** `application.properties` holds the defaults. Secrets come from `local.properties` (git-ignored) or environment variables `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` and `JWT_SECRET`, per 12-factor practice.
- **Migrations** run automatically on startup. A schema change is a new `V3__….sql` file, never an edit to an old one.
- **Deployment:** build the frontend to static files (`npm run build`) and serve them behind nginx, which forwards `/api` and `/ws` (with the WebSocket upgrade) to the Spring Boot jar (`./mvnw package`).

## 13. Limitations & how to scale them

Being honest about these is part of the design:

| Today | Why it's fine now | When and how to change |
|---|---|---|
| STOMP **simple in-memory broker** | One backend instance | With several instances, switch to `enableStompBrokerRelay` (RabbitMQ) or Redis pub/sub so every instance sees every event. |
| Login limiter is **in memory** | One instance | Move it to Redis or to the API gateway or WAF rate limiter. |
| CSV import is **synchronous** (≤ 5,000 rows) | Finishes in about a second | For very large files, run it as a background job with progress reporting. |
| Revenue is credited to a client's **current owner** | Reassignment is rare | Store `won_by_user_id` at conversion time if reassigned wins must stay with the original closer. |
| JWT in `localStorage` | Simple; XSS surface is small (React escaping, no raw HTML) | Move to an `HttpOnly; Secure; SameSite=Strict` cookie with CSRF tokens, plus short-lived access tokens and refresh tokens. |
| No refresh token (12-hour expiry) | Internal users log in once a day | Add refresh-token rotation if sessions need to be longer. |
| Dashboards compute live | Aggregates over indexed tables take milliseconds at CRM scale | At millions of activities, add materialised views or a nightly rollup table refreshed incrementally. |
| No CI pipeline in this repo yet | — | GitHub Actions: `mvn test` (PostgreSQL service container) plus `npm test` and `npm run build` on every PR. |

## 14. Likely questions

**Why Spring Boot and not Node for the backend?** The requested stack was Java. Beyond that: Spring gives declarative transactions, a battle-tested security framework, Bean Validation and JPA out of the box, and the type system catches whole classes of errors at compile time.

**Why PostgreSQL and not MongoDB?** CRM data is relational (users own clients, clients have activities), and the dashboards are aggregate queries. PostgreSQL gives foreign keys, transactions, exact money types and the SQL needed for reporting.

**How is "live" implemented? Is it polling?** No. It uses WebSocket with STOMP topics. Events are pushed only after the database transaction commits, and the database remains the source of truth (see §6).

**How do you stop a marketing person from seeing another person's clients?** Three layers: admin-only URL rules; service-level checks that force `owner_id = current user`; and a 404 for anything else. All three are covered by `AccessControlTest`.

**JWTs can't be revoked. What if you fire someone?** Every request re-checks the account. Deactivation takes effect on the very next request, and a password change bumps `token_version`, which invalidates all of that user's tokens (see §5).

**What happens if two people edit the same client?** Optimistic locking. The second save gets a 409 and is asked to reload, so nothing is silently overwritten (see §7).

**Why `BigDecimal` for money?** `double` can't represent most decimal fractions exactly, so totals drift. `NUMERIC` and `BigDecimal` are exact.

**Why are timestamps stored in UTC?** It's an unambiguous instant, independent of where the server runs. The business time zone is applied only when bucketing for display.

**Why not H2 for tests?** The reporting SQL is PostgreSQL-specific, so tests must run against the real engine to mean anything.

**How would this scale to 10× the users?** The backend is stateless (JWT), so you can add instances behind a load balancer. Then move the broker and rate limiter to RabbitMQ/Redis and add read replicas or rollups for reporting (see §13).

**What would you improve next?** HttpOnly-cookie auth with refresh tokens, CI, Testcontainers, a broker relay for multiple instances, and and lost-deal tracking with reasons.
