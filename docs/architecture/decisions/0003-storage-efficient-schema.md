# 0003: Storage-conscious schema

**Status:** accepted

## Context
In v1, enum-like values were repeated as text in every row, and the activity feed stored a rendered sentence per event (about 137 bytes per row). The feed table would grow without limit.

A common belief is that `VARCHAR(500)` reserves 500 bytes. **In PostgreSQL it does not.** `VARCHAR(n)` and `TEXT` store only the actual bytes plus a 1-byte header; `n` is just a validation limit. Measured: `'PROSPECT'` takes 12 bytes as either `VARCHAR(20)` or `TEXT`.

The real costs are:
- repeating values that could be codes;
- storing derived text;
- padding between misaligned columns;
- keeping history forever.

## Decision
1. **Code-defined values are PostgreSQL ENUMs:** `user_role`, `activity_type`, `event_type`, `entity_type`, `stage_kind`. 4 bytes each, readable in SQL, validated by the database. New values are added by migration with `ALTER TYPE ... ADD VALUE`.
2. **Customer-defined values are lookup tables** with `INT` keys: pipeline stages, lead sources, lost reasons. Each company can rename or extend them without a deploy.
3. **Events store facts, not sentences:** type, actor, entity, and a small JSONB payload. Updates store only changed fields as `[old, new]`. Text is rendered when read, so it always shows current names.
4. **Columns are ordered widest-first:** 8-byte, then 4-, 2-, 1-byte, then variable-length. This avoids alignment padding on every row.
5. **Money is `BIGINT` minor units** (paise or cents) plus a `CHAR(3)` currency. 8 bytes, exact, no rounding.
6. **Indexes are partial where possible:** `WHERE deleted_at IS NULL`, and the overdue-task queue index covers only open, un-notified tasks. Smaller indexes, fewer writes.
7. **The event log is partitioned by month** (ADR 0005), so history can be trimmed.

## Consequences
- A login event row is under 100 bytes (`EventLogTest` asserts this).
- ENUM values can't easily be removed or renamed. That's acceptable for values defined by code.
