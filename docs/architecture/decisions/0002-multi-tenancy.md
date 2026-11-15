# 0002: Shared database, `tenant_id` on every row

**Status:** accepted

## Context
The CRM is built for one client company, but the same product may be offered to other companies later. Retrofitting multi-tenancy later is one of the most expensive changes there is: every table, query and test has to change.

## Decision
- One database and one schema.
- Every business table has `tenant_id`. Entities extend `TenantScoped`, whose `@TenantId` field makes Hibernate add `tenant_id = :current` to every query and set it on every insert.
- The current tenant comes from the access token, never from request parameters.
- With no tenant bound, the filter uses tenant `0`, so queries return nothing and inserts fail on the foreign key. Forgetting to set the tenant can never leak data. `TenancyTest` proves this.
- Plain-SQL reporting queries pass `tenant_id` explicitly.

## Consequences
- Costs 4 bytes per row (`INT`), plus a leading `tenant_id` column in composite indexes.
- Users' emails are unique per company, so the same person can belong to two companies. Login takes an optional workspace name and defaults to the configured one.

## Alternatives considered
- **Schema or database per tenant.** Stronger isolation, but migrations run N times and connection pools multiply. Worth it only for very large or regulated tenants.
- **PostgreSQL row-level security.** A good extra layer: a policy on `tenant_id = current_setting('app.tenant')`. It can be added on top later, but needs the setting applied on every pooled connection.
