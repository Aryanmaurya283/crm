# 0004: Short access tokens, rotating refresh cookie

**Status:** accepted

## Context
In v1, a 12-hour JWT lived in `localStorage`. Any injected script could read it, and the user's status was read from the database on every request.

## Decision
- **Access token:** a 15-minute HS256 JWT with user id, tenant id and token version. It is returned in the response body and kept **in memory** by the web app, then sent as `Authorization: Bearer`. Because it isn't a cookie, CSRF doesn't apply to API calls.
- **Refresh token:** 256 random bits in a cookie that is `HttpOnly`, `Secure`, `SameSite=Strict`, and limited to `Path=/api/v1/auth`. JavaScript can't read it, and it is only sent to the auth endpoints. The database stores only its SHA-256 hash.
- **Rotation with reuse detection:** every refresh swaps the token for a new one in the same family (one family per login). If an already-swapped token is presented, it was copied, so the whole family is revoked.
- **Concurrent-tab grace:** within 10 seconds of a swap, the old token works once more while the session is still alive. Two tabs refreshing together would otherwise log the user out.
- **Instant revocation:** `users.token_version` is in every access token. Deactivation, password change and "log out everywhere" bump it. The user's status is cached in memory for 30 s (`UserStatusCache`), so the database isn't hit on every request; changes evict the cache entry immediately on the same instance.
- **Origin check:** cookie endpoints also reject a foreign `Origin` header, as defence in depth on top of SameSite.
- **Password hashes** are stored with an algorithm prefix (`{bcrypt}...`), so a stronger algorithm can be adopted later and old hashes upgrade on next login.

## Consequences
- On page load, the web app calls `/auth/refresh` to get an access token.
- With several instances, a deactivated user can keep working for up to 30 s on an instance that cached their status. Use a shared cache or a pub/sub eviction if that is unacceptable.

## Alternatives considered
- **Server sessions (`JSESSIONID`).** Simple, but needs sticky sessions or a shared session store to scale out, and CSRF protection on every endpoint.
- **SSO (Microsoft or Google OIDC).** Likely wanted by the client. It plugs in as another way to start a session; everything after login stays the same.
