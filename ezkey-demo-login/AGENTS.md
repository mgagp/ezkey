# Ezkey Demo Login — agent notes

## Purpose

Reference integration for evaluating Ezkey (#1430): a web app whose back end signs users in through
the **Integration API** with the **TypeScript SDK** (`EzkeyIntegrationClient`). It replaced the Demo
App Acme; there is no compatibility with Acme (no `/t/{code}` links, no pasted API keys, no
business-approval / context mode — deferred).

## Layout

| Path | What |
|------|------|
| `src/server/main.ts` | Entry: config, database, SDK client, HTTP server |
| `src/server/login-flow.ts` | Sign-in flow: app user check → create attempt → long-poll wait (25 s slices) → cancel; maps SDK errors to `LoginErrorCode` |
| `src/server/http.ts` | Routes (`/api/info`, `/api/login`, `/api/login/:id/wait`, `/api/login/:id/cancel`, `/api/me`, `/api/browsers/forget-all`, `/api/logout`, `/healthz`), session cookie, security headers, static files |
| `src/server/db.ts` | `node:sqlite`: `users`, `sessions` (token hash only), `known_browsers` (cookie-value hash, username), `login_generations` (revocation per account lifetime) |
| `src/server/known-browser-store.ts` | The SDK's `KnownBrowserStore` on the SQLite table (cookie rules live in the SDK, `ezkey-sdk/javascript/src/known-browser.ts`) |
| `src/server/cli.ts` | `user list | add | remove | disable | enable` |
| `src/web/` | React app: `login-page.tsx` (form, waiting with countdown, results), `home-page.tsx`, `i18n.ts` (EN/FR) |
| `test/server/` | Back-end tests with a fake Ezkey client (`npm test`) |
| `e2e/` | Playwright matrix against a clean start; results in `docs/e2e/` |

## Rules

- No new runtime dependency: the server bundle is Node built-ins plus the SDK (esbuild bundles it).
- Pending sign-ins live in memory (one container). Sessions and users live in SQLite.
- [QR and browser contract](../docs/QR_SIGN_IN.md) (#1906). Check the flow nonce on wait and cancel. Consume once, check trust and issue the session in one transaction serialized with revocation.
- Never log the secret key, the session token, the challenge code, the QR payload or SVG, or the known-browser cookie value (a test captures the logs).
- User-facing errors stay generic per family; the reason goes to the log. Unknown and disabled app
  users share one message (no account enumeration).
- The image builds from the repository root (`docker build -f ezkey-demo-login/Dockerfile .`) because
  it links `ezkey-sdk/javascript`. When the SDK changes, rebuild its `dist/` (`npm run build` there).
- Changing a screen: rerun `npx playwright test` and refresh `docs/e2e/` screenshots.

## Known

- Case 06 cancels with no pause on purpose: it guards #1433 (concurrent calls on one API key got 401).
