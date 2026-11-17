# 0006: What changes at each scale step

**Status:** accepted (living document)

The application keeps no state between requests, except the items listed below. Each has a planned replacement. None of them requires a rewrite.

| Component | One instance (today) | Several instances |
|---|---|---|
| Login throttle | In-memory per instance | Redis counter, or rate limiting at the gateway/WAF |
| User status cache | In-memory, 30 s TTL | Same, plus pub/sub eviction (or accept the 30 s delay) |
| Live WebSocket broker | Spring simple broker | STOMP broker relay to RabbitMQ, so every instance reaches every subscriber |
| Scheduled jobs | Run on every instance (idempotent, advisory-locked) | Same; ShedLock for jobs that must run exactly once |
| Email sending | Outbox table + worker | Same: workers already claim rows with `FOR UPDATE SKIP LOCKED` |

## Database
1. Indexes and query plans first: `pg_stat_statements` shows the slowest queries.
2. A connection pooler (PgBouncer) when instances × pool size approaches `max_connections`.
3. A read replica for dashboards and exports.
4. Rollup tables (`daily_user_stats`) so dashboards read hundreds of rows, not millions, once measured dashboard latency calls for it (ADR 0008 has today's numbers).
5. Only then: sharding by `tenant_id` (for example Citus). The schema already leads every index with `tenant_id`.
