# Request budget (one response-time limit for the three APIs)

Owner of the fact: **how long an HTTP request to an Ezkey API may take**, and how that limit lines up
with Cloudflare, the reverse proxy and the clients. Decision: #784 (umbrella #789), 2026-12-11.

## The rule

One property, shared by the Admin API, the Authentication API and the Integration API:

| Property | Env variable | Default | Range |
|---|---|---|---|
| `ezkey.http.request-budget-seconds` | `EZKEY_HTTP_REQUEST_BUDGET_SECONDS` | **90** | 20 to 3600 |

Code: `org.ezkey.config.HttpRequestBudgetProperties` (ezkey-core). The effective value is logged once
at startup. There is no per-API value: the three APIs sit behind the same proxy and the same clients,
so a second knob would be accidental complexity.

No request is allowed to outlive the budget:

- **Long waits are served in slices.** A wait endpoint holds the request for at most
  `budget - 10 s` (80 s by default), then answers "still pending, ask again". The Integration API
  `GET /auth-attempts/{id}/wait` caps `timeout` at the slice (`timeoutReached=true`, status still
  `PENDING`: call again). The Admin API `passwordless-wait` ends a slice with HTTP 408
  (`auth-timeout`); the Admin UI login asks again until the attempt expires.
- **Heavy actions are never blocking requests.** They return 202 and run as a polled job with a
  server-side cap and a single database slot (`product-intent.md` § *Heavy actions are asynchronous
  and exclusive*). Integrity verification is the worked example (#784).
- **Outbound calls keep their own timeouts** (for example the SMTP connector read timeout, 20 s):
  they are not requests to an Ezkey API.

## The invariant along the path

```text
wait slice (80)  <  request budget (90)  <  proxy response header timeout (95)  <  Cloudflare Free (100)
```

| Hop | Value | Where it is set |
|---|---|---|
| Wait slice | budget − 10 s | code: `HttpRequestBudgetProperties.maxWaitSeconds()` |
| Request budget | 90 s | `ezkey.http.request-budget-seconds` |
| Caddy → API | `response_header_timeout 95s` | `experimental-hybrid/lightsail/Caddyfile.ezkey-online`, `docker/caddy/Caddyfile` (checked by `scripts/ops/check-caddyfiles.sh`) |
| Cloudflare Free → origin | 100 s, not raisable (HTTP 524) | Cloudflare plan |

Caddy answers **504** at 95 s, before Cloudflare's opaque 524 at 100 s, so a stuck request is
distinguishable. The Spring Boot/Tomcat side sets no request timeout of its own: the budget is enforced
by what the code is allowed to wait for, not by killing threads.

## Adopters without Cloudflare

Raise the budget only together with the proxy in front of the APIs: set the proxy's response header
timeout above the budget (Caddy: `reverse_proxy { transport http { response_header_timeout <n>s } }`;
nginx: `proxy_read_timeout`), then set `EZKEY_HTTP_REQUEST_BUDGET_SECONDS`. At or above 95 s the
Admin API logs a startup warning because the reference proxy value no longer covers it.

## Known limits

- The experimental PAM module (P3) already waits in chunks and continues on a pending
  `timeoutReached`, so the 80 s slice needs no change there.
- Tomcat keep-alive and connection timeouts are left at the Spring Boot defaults; Caddy holds the
  upstream connection pool, so they do not interact with the budget.

## Proof

`./scripts/ops/check-request-budget-proxy.sh` (#793, about one minute, Docker + python3) proves the
ordering without Cloudflare, at 1/5 scale (slice 16 < proxy 19 < emulated edge cut 20): a slice-length wait
answers 200 through the pinned Caddy image, a stuck upstream is cut with **504 before the edge cut** (not
Cloudflare's 524), and a negative control with the proxy timeout above the cut shows the harness fails when
the ordering breaks. It also checks that the three Caddyfiles still carry `response_header_timeout 95s`.
It is an elective check, not a CI job: run it when you change a proxy timeout or the budget default. The
stub upstream stands for an API; the real slice length is covered by the tests below. Unit coverage: `AdminAuthAttemptWaitRequestFactoryTest`,
`AdminAuthServiceLoginAntiEnumerationTest` (real and decoy waits end at the same slice),
`IntegrationApiAuthAttemptControllerTest` (cap), `login-wait-slices.test.tsx` (the UI renews a slice).
