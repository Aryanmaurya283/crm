# CRM

A CRM for a marketing team. Marketing persons move their clients through **Lead → Prospect → Client**, log calls, meetings, emails and notes, and schedule follow-ups. An **admin panel** shows everything the team does live, along with per-person dashboards and deal/revenue tracking (in ₹).

| Part | Tech |
|---|---|
| Backend | Java 17, Spring Boot 4.1, Spring Security (JWT), Spring Data JPA, Flyway, WebSocket (STOMP) |
| Frontend | React 19 + Vite, React Router, Tailwind CSS 4, Recharts, @stomp/stompjs |
| Database | PostgreSQL (tested on 18) |

**See [docs/TECHNICAL.md](docs/TECHNICAL.md)** for the architecture, every technology choice (and why not the alternatives), the security model, real-time design, testing strategy, limitations, and likely questions with answers.

## Running it

Prerequisites: Java 17+, Node 20+, and PostgreSQL with a database named `crm`.

```bash
# 1. Backend (http://localhost:8080). The first start creates the tables and seed data.
cd backend
./mvnw spring-boot:run          # Windows cmd: mvnw.cmd spring-boot:run

# 2. Frontend (http://localhost:5173), in a second terminal
cd frontend
npm install
npm run dev
```

Open http://localhost:5173.

| Useful URL | What |
|---|---|
| http://localhost:5173 | The app |
| http://localhost:8080/swagger-ui.html | Interactive API docs (log in via `/api/auth/login`, then *Authorize* with the token) |
| http://localhost:8080/actuator/health | Health check |

## Tests

```bash
cd backend && ./mvnw test     # 46 tests: auth, access control, pipeline, stats, live WebSocket, CSV, targets, notifications, search
cd frontend && npm test       # 7 tests: formatting and date-range helpers
```

Backend tests run against a separate PostgreSQL database named **`crm_test`**, which is wiped before every test, so they never touch real data. Create it once with `createdb -U postgres crm_test`.

### Database settings

Machine-specific secrets live in `backend/local.properties`, which is git-ignored:

```properties
spring.datasource.password=<your postgres password>
app.jwt.secret=<random string of at least 32 characters>
```

You can also set the `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` and `JWT_SECRET` environment variables. The other defaults are in `backend/src/main/resources/application.properties`.

### Logins

When the database is empty, the first start creates:

| Role | Email | Password |
|---|---|---|
| Admin | `admin@crm.local` | `admin123` |
| Marketing | `priya@crm.local`, `rahul@crm.local`, `ananya@crm.local` | `password123` |

The marketing accounts come with demo clients, activities and follow-ups. To start with only the admin, set `app.demo-data=false` before the first run. **Change the admin password** after logging in, using the *Password* link at the bottom of the sidebar.

To wipe everything and re-seed:

```sql
DROP SCHEMA public CASCADE; CREATE SCHEMA public;
```

## Features

**Marketing person**
- Dashboard: pipeline value, revenue won, conversion rate, today's activities, follow-ups due or overdue, and charts.
- Pipeline board: drag cards between Lead / Prospect / Client. Converting a deal asks for the closed value.
- Client page: contact details, expected and closed deal value, activity log (call / meeting / email / note), follow-ups, and full history.
- Sees **only their own clients**.

**Admin**
- Overview: team totals, a leaderboard (revenue, pipeline, L/P/C counts, conversion, activities, last active), monthly revenue, daily team activity, and a **live activity feed**.
- Live activity page: the full real-time feed, filterable by person and action type.
- Team page: add marketing persons or admins, edit them, reset passwords, deactivate accounts. Deactivated users can't log in, but their history is kept.
- Per-person page: one person's stats, charts, clients, open follow-ups and live activity log.
- Sees all clients and can reassign or delete them.

**Everyone**
- **Ctrl+K quick search**: jump to any client (admins: any person) or page with the keyboard.
- **Notifications** (bell, live): a client assigned to you, a client moved away from you, someone else changing your client, a deal won (admins), a follow-up becoming overdue.
- **Lead source** on every client (Website, Referral, Walk-in, …), with a report on which sources bring the best leads.
- **Date-range filter** on every dashboard (this month, last month, last 7/30 days, this quarter, this year, custom). It's kept in the URL, so filtered views can be bookmarked.
- **CSV export** of clients (with the current filters) and **CSV import** of leads, with duplicate detection and a row-by-row error report.
- **Monthly targets** with progress bars (admins set them on the Team page; everyone sees their own).
- Change your own password; this signs you out on your other devices.
- Too many wrong passwords from the same place → login is paused for 15 minutes.
- If two people edit the same client at once, the second save is refused with a "reload" message instead of overwriting.

### How "live" works

Every action is written to the `events` table. Once the database transaction commits, the action is pushed over WebSocket:
- `/topic/admin/events` carries every action and is open to admins only.
- `/topic/users/{id}/events` tells a marketing person when someone else (for example, an admin) changes one of their clients.

Admin dashboards refresh on each event, and new feed items are highlighted as they arrive.

## Project layout

```
backend/src/main/java/com/crm
  domain/    JPA entities and enums (User, Client, Activity, FollowUp, Event)
  repo/      Spring Data repositories
  service/   Business logic (clients, activities, follow-ups, stats)
  live/      WebSocket config + EventService (record and broadcast)
  security/  JWT auth
  web/       REST controllers
  config/    Admin and demo-data seeder
backend/src/main/resources/db/migration   Flyway SQL migrations

frontend/src
  lib/         API client, auth, live (STOMP) connection, data hooks, formatting
  components/  Layout, UI kit, charts, feeds, forms
  pages/       Marketing pages, plus admin/ pages
```

## Production build

```bash
cd frontend && npm run build        # static files in frontend/dist
cd backend && ./mvnw package        # target/crm-backend-0.0.1-SNAPSHOT.jar
```

Serve `frontend/dist` behind a reverse proxy (nginx etc.) that forwards `/api` and `/ws` (with WebSocket upgrade) to the backend. Set `app.cors.allowed-origins` if the frontend is served from a different origin.
