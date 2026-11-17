# 0008: Live feed, overdue emails and dashboards

**Status:** accepted

## Overdue follow-up emails: a transactional outbox

**Problem:**
- If an email is sent inside a business transaction and the transaction then fails, the email has gone out about something that never happened.
- If it is sent after the commit and the app crashes, or the mail server is down, the email is lost.

**Decision:**
- An `OverdueFollowUps` job runs every minute across all companies. It reads a partial index holding only open follow-ups that haven't been announced yet; with 200,000 follow-ups this takes **0.2 ms**.
- In one transaction per batch, the job:
  - stamps the task `overdue_notified_at`;
  - writes the email into `email_outbox`;
  - writes a `TASK_OVERDUE` event for the live feed.
- A worker delivers queued emails every 15 s. It claims rows with `FOR UPDATE SKIP LOCKED`, so several app instances never send the same email.
- On failure, the worker retries after 1, 2, 4, … up to 60 minutes. After 8 attempts it marks the email `FAILED`.

**Rules (each covered by a test):**

| Rule | Why |
|---|---|
| One email per deadline | A unique `dedupe_key` (task + due time) makes repeated job runs harmless. |
| Moving the due time re-arms the alert | Otherwise a rescheduled task that becomes overdue again would never be announced. |
| Completed or deleted tasks are never announced | They no longer need doing. |
| No email if the task was already more than 7 days late when first seen | Avoids a flood after an import or downtime. The task is still marked. |
| No email to deactivated users or suspended companies | Nobody should be emailed about a CRM they can't use. |
| Line breaks are stripped from subjects | Stops email header injection, e.g. a hidden `Bcc:`. |

**Provider:** any SMTP server (Microsoft 365, Google Workspace, SES SMTP, the company's own), set through `MAIL_*` environment variables, with connection, read and write timeouts. Without `MAIL_HOST`, emails are only logged.

**Health:** the mail health check is off, because an SMTP outage is handled by retries and shouldn't mark the app as down. Monitor the metrics instead:
- `pipewise_email_outbox{status="pending"|"failed"}`;
- `pipewise_email_sent_total` and `pipewise_email_failed_total`.

**Delivery guarantee:** at least once. If the process dies after the SMTP server has accepted a message but before the row is marked sent, that one email can go out twice.

## Live feed: STOMP over WebSocket

**Why WebSocket instead of polling:** the admin watches activity as it happens. Polling every few seconds from every open screen costs a request per screen per interval even when nothing changes. A WebSocket stays open and the server pushes only when something happens.

**How it works:**
- **Authentication:** browsers can't set headers on a WebSocket handshake, so the access token goes in the STOMP `CONNECT` frame. It's validated exactly like an API request.
- **Subscriptions:** clients may subscribe only to their own `/user/queue/feed` and cannot send. The server decides per user what to push, using the same scope as records (admin: all; manager: team; rep: self). Nobody can listen to another team's activity.
- **When an item is pushed:**
  - only after the transaction commits, so a rolled-back change never appears;
  - from a small background pool, so a slow client never slows the request that caused the event.
- **Long-lived connections:** a connection outlives its 15-minute token, so every push re-checks that the user is still active and hasn't been logged out everywhere.
- **What's in the feed:** sales work only. Logins and settings changes stay in the audit trail.
- **Missed items:** the feed is best-effort. After a reconnect the client calls `GET /api/v1/feed` to fill any gap.
- **Keep-alive:** heartbeats every 25 s keep connections alive through proxies. nginx keeps idle WebSockets open for an hour.
- **Several instances:** replace the in-memory broker with a RabbitMQ relay (ADR 0006). The client API doesn't change.

## Dashboards: aggregate queries now, rollup tables only when measured to be needed

Phase 1 planned rollup tables. They add moving parts:
- a job to keep them current;
- staleness;
- rebuilds when old data is edited, e.g. an activity backdated to last week.

So we measured first. Test data (deliberately pessimistic):
- one company with 50 reps;
- 1,000,000 activities, 200,000 deals and 200,000 follow-ups over two years.

| Dashboard query | Time |
|---|---|
| Activities by type, this month, 50 reps | 75 ms |
| Deals won this month | 6 ms |
| Overdue follow-ups now (61,000 overdue) | 57 ms |
| Open pipeline per rep (realistic: 5% of deals open, team of 8) | 100 ms without an index → **5.5 ms** with `idx_deals_open_pipeline` (V4) |

**Decision:** compute dashboards with aggregate queries over narrow, tenant-first indexes. They are always exact and current, with nothing to keep in sync.
- Switch to rollups when the dashboard's p95 latency (from Prometheus) exceeds about 300 ms.
- The `/api/v1/dashboard` response wouldn't change.

**Rules:**
- A month runs from the 1st to the 1st in the company's time zone. A deal won at 00:30 IST on 1 November counts for November, although it is still 31 October in UTC.
- A win counts for whoever closed it, even after the deal is reassigned.
- The weighted pipeline is amount × the stage's win probability.
- Targets are per person per month. Managers set them for their team, admins for anyone, and only an admin can set their own.
