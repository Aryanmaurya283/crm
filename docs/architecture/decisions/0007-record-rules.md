# 0007: Rules for real-world sales data

**Status:** accepted

## Context
The v1 prototype assumed clean input and one user at a time. Real teams:
- type the same company and phone number in different ways;
- edit the same record at the same moment;
- delete things by mistake;
- leave the company;
- import messy spreadsheets;
- scroll lists while colleagues add rows.

## Decisions

| Situation | Rule |
|---|---|
| Same company added twice | The domain is normalised (`https://www.Acme.co.in/about` → `acme.co.in`) and unique among live accounts. The conflict response includes the existing account's id only if the caller may see it. |
| Same person added twice | Email is unique (case-insensitive) among live contacts. Phones are stored as typed and also as E.164 (`+919876543210`). Phone isn't unique, because colleagues share office numbers, but it can be searched however it was written. |
| Two people edit at once | Every record has a `version`. An edit made from a stale copy gets `409 STALE_VERSION` instead of silently overwriting the other person's change. |
| Mistaken delete | Records are soft-deleted into a recycle bin and can be restored. Deleting a record also cancels its open follow-ups, and restoring it brings back exactly those (matched on the same `deleted_at`). |
| Deleting something still in use | Refused: an account with open deals, or a contact who is the only party to an open deal. |
| Who is a client | An account is a client from its first won deal (`customer_since`). This is recomputed when a deal is won, reopened, deleted or restored, so it is never stale. |
| Lost deals | A reason is required, chosen from the company's list, so "why do we lose" can be reported on. |
| Revenue credit | `closed_by` is fixed when a deal is won. Reassigning the deal later doesn't move the credit. |
| A rep leaves | One handover moves their accounts, contacts, open deals and open follow-ups to a colleague in one transaction. Their won and lost deals stay credited to them. |
| Who can give records away | Only roles with `REASSIGN_RECORDS` (managers, admins), only to active users within their own scope. |
| "Today" and "overdue" | Calculated in the company's time zone, not the server's (UTC). |
| Logged activity in the future | Rejected: future work is a follow-up. There is a 5-minute allowance for clocks that run fast. |
| Moving a follow-up's due time | Clears `overdue_notified_at`, so the new deadline gets its own overdue email. |
| Long lists | Keyset pagination (`?cursor=`): the cost is the same on every page, and rows added while someone scrolls cause no duplicates or gaps. |
| Spreadsheet import | Preview with `dryRun=true` first. Header names are matched loosely. Duplicates are skipped, valid rows imported, and each bad row reported with its line number. Limit: 5,000 rows / 5 MB. |
| Export | Needs `EXPORT_DATA`; reps don't have it. Only the caller's scope is exported, and every export is audited. Cells that Excel would run as formulas (`=`, `+`, `-`, `@`) are neutralised. |
| Settings in use | Stages, lead sources and lost reasons are never deleted, only turned off. A stage with open deals can't be turned off, and the pipeline always keeps an open, a won and a lost stage. |

## Consequences
- Every rule above has an integration test against real PostgreSQL (`backend/src/test`).
- Phone matching depends on the company's default country, taken from the tenant's locale (`en-IN` → India). Numbers typed without a country code are read as local to it.
