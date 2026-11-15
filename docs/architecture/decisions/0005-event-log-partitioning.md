# 0005: One partitioned event log for feed and audit

**Status:** accepted

## Context
Admins want a live feed of what reps do, and a production CRM needs an audit trail (who changed what, and the old value). Both are append-only, keyed by time, and the fastest-growing data in the system.

## Decision
- One `events` table serves both needs, written in the **same transaction** as the change. An event exists if and only if the change committed.
- **`PARTITION BY RANGE (created_at)`, one partition per month.**
  - `ensure_event_partitions(n)` creates upcoming months on startup and nightly.
  - `drop_old_event_partitions(k)` enforces retention (`APP_EVENT_RETENTION_MONTHS`).
  - Both are idempotent and serialised with an advisory lock, so every instance can run them.
- A `DEFAULT` partition catches rows outside the prepared range instead of failing writes. It should stay empty, and monitoring should alert if it doesn't.

## Consequences
- "Recent activity" queries touch only the newest partition or two (partition pruning).
- Retention is a metadata operation (`DROP TABLE` on a partition), with no bulk `DELETE`, table bloat or long vacuum.
- The primary key must include `created_at`: `(created_at, id)`.
- If the audit trail must be kept longer than the feed, archive old partitions to cheap storage (e.g. `COPY` to S3) before dropping them.
