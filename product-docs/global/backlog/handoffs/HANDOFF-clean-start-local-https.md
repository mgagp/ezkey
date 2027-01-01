# Handoff · H1 browser HTTPS for Docker Clean Start

**Status:** open · updated 2026-12-31 · next session H1 ·
[Lab A / F4, #2005](https://github.com/mgagp/ezkey/issues/2005)

**Decided.** Marc selected [H1 then H2, mkcert and one Caddy](../TB-2026-12-28-central-browser-proof.md#trusted-local-https).
Keep the dedicated lab CA and its signing key on the workstation outside
Docker. One Caddy serves the Admin UI and proxies all four lab origins.
Keep ordinary Clean Start unchanged. H3 stays independent.

## Start a fresh session with this prompt

Work in French with Marc and write repository material in English. Start
in Plan mode with a read-only preflight. Follow AGENTS.md, the product
[compass](../../design-principles.md#where-to-stop) and
[methodology](../../../methodology/README.md). Read the
[review summary](../../hygiene/critical-review/2026-12-28-issue2005-browser-proof.md#review-summary)
and [remaining decisions](../TB-2026-12-28-central-browser-proof.md#remaining-review).
F1–F10 are settled. G1 and B2 implementation remain open.

Check remote main, #2005, related PRs, worktrees and local changes. If these
documents have not reached main, read them from `docs/lab-a-browser-proof`
with `git show`. Use a dedicated branch from current remote main for H1.
Preserve the documentation branch, local overrides and private material.

- **Objective.** Prepare the smallest repeatable opt-in H1 stack for the
  existing Admin and Demo logins, Demo Device and Auth QR URL.
- **Quality.** Verified TLS 1.3 at the four browser origins, correct routing,
  cookie isolation, no direct host login alternatives, explicit internal HTTP
  inventory and reversible setup. Keep the ordinary baseline available separately.
- **Done.** After agreeing the frame, implement the H1 slice, document setup,
  preflight and removal, and report measured results and any missing evidence.
  Marc decides merge. Keep H2, H3, browser pairing and B2 outside this slice.
- **Constraints.** One fixed-port test stack. Before editing, agree scope
  and the host plan. Identify the account, root store, exact names, port,
  permissions and rollback. Get explicit approval before installing tools,
  generating or trusting keys, changing name resolution or replacing stack
  state. Clean Start destroys volumes. No tunnel or public deployment.

**First response.** Report the read-only findings and propose the four-line
frame. Ask only about outstanding host actions and scope. Reopen the CA
choice only if new evidence prevents using it safely.

## Proposed H1 topology

The following names, port, resolver and image are candidates to validate
on the workstation. The CA tool and single proxy are settled.

| Browser target on TCP 8443 | Single Caddy destination in H1 |
|---|---|
| `https://admin.ezkey.test:8443` | Admin SPA files and `/api/*` → `admin-api:9080` |
| `https://login.ezkey.test:8443` | Demo Login UI and API → `demo-login:8082` |
| `https://device.ezkey.test:8443` | Demo Device → `demo-device:8083` |
| `https://auth.ezkey.test:8443` | Public Auth identity in QR codes → `auth-api:8080` |

1. Check port availability and name collisions. Propose one reversible
   hosts entry mapping the four names to `127.0.0.1`. Prefer an isolated
   test account. A separate browser profile does not isolate OS root trust.
2. Use a dedicated [mkcert](https://github.com/FiloSottile/mkcert) `CAROOT`
   outside the repository with restricted permissions. Keep it separate
   from the leaf output directory. Verify the public root fingerprint against
   the operator's independent record before scoped import. Issue one Caddy
   leaf with the four exact DNS SANs. Mount only its certificate chain and
   key read-only. Check access as the container user. No CA key in Docker.
3. Evaluate the [Admin UI image](../../../../ezkey-admin-ui/docker/Dockerfile)
   with a lab Caddyfile in place of the current API proxy. Preserve static
   caching, CSP and the API exclusions below. Bind only the loopback HTTPS
   business port. Remove inherited direct and proxy publications from the
   effective [Compose model](https://docs.docker.com/reference/compose-file/merge/).
   Check the rendered ports and actual reachability. Do not print secrets.
   Explicitly restrict [Caddy TLS](https://caddyserver.com/docs/caddyfile/directives/tls)
   to 1.3. Refuse invalid names and direct alternatives.
4. Use a relative Admin API base and verify the cookie build flag
   `VITE_ADMIN_AUTH_USE_HTTP_ONLY_SESSION_COOKIE=true` at build time.
   Check Secure cookies, session HttpOnly, CSRF and the exact public origin,
   including scheme and port. Demo Login currently compares host and accepts
   missing Origin. Review the browser path separately from machine clients.
   Rebuild forwarded headers from the trusted peer. Verify the 95 s timeout.
5. Set the public QR URL consistently across the three APIs and Demo Device.
   Review overrides without revealing values. Demo Device can translate the
   matching public identity to its configured Docker target. Keep that
   distinction visible in evidence. Supply disposable integration credentials
   to Demo Login after provisioning and confirm its sign-in path is active.

## H1 exit checks

Record client version, endpoint, protocol, issuer fingerprint, elapsed
operator time and result. Keep raw credentials, cookies, QR images, traces
and rendered configuration out of evidence.

- Exercise the four names with Chrome and Edge where installed and a
  command-line client. Verify name, chain, TLS 1.3 and cookies. Prove
  refusal of a wrong name, unknown issuer, expired leaf and TLS 1.2 with
  a capable client. No certificate exceptions or skipped verification.
- Walk existing Admin and Demo sign-in, QR handling, wait, cancellation
  and identity. Confirm direct ports and excluded paths are unavailable.
  Distinguish permissive test profiles from a rate-limited run.
- Verify the same CA across two authorized empty-stack starts and a leaf
  replacement. Confirm failure after scoped trust removal against a still
  reachable test endpoint. Restore the ordinary baseline separately.
- List internal HTTP links explicitly. Defer extension signing and B2
  outcomes to the [extension walk](../ideas/browser-proof-lab/extension-runbook.md).
  Mark any unexecuted check pending. Report affected configuration, scripts,
  test clients and docs. Retarget this handoff to H2 after H1. Apply the
  [handoff lifecycle](README.md) when the queued work is complete.

## Later milestones

**H2.** Cover the four Caddy upstreams plus Demo Login → Integration
(`integration-api:7080`), Demo Device → Auth, and bootstrap → Auth and
Crypto (`crypto-api:9090`). The [bootstrap script](../../../../docker/bootstrap-init/bootstrap-init.sh)
prints an Admin URL but calls Auth and Crypto. Plan distinct server leaves
for the six Docker service names. Verify TLS 1.3, service identity and trust
from each actual client, including [Caddy upstream transport](https://caddyserver.com/docs/caddyfile/directives/reverse_proxy).
Include both Demo Device WebClient paths, Node HTTPS and its health check,
bootstrap curl, any helper carrying credentials and [F8](../TB-2026-12-28-central-browser-proof.md#logging-and-bootstrap).
A missing hop blocks H2. H1 alone cannot establish the B2 result.

**H3.** Keep the general migration separate. Consider suites, HA, management,
OpenAPI generation, CI, remote clients and non-HTTP transports only after
measuring repeatability, support effort and benefits beyond Lab A.

## Repository starting points

- [Existing Admin UI HTTPS guidance](../../../../docs/admin-ui-security.md#https-hsts-and-mkcert)
  already suggests mkcert and Caddy. Trace commit `244947217`. Compare the
  [Admin UI Caddyfile](../../../../ezkey-admin-ui/docker/Caddyfile) with
  the distinct [API proxy](../../../../docker/caddy/Caddyfile) and
  [proxy override](../../../../docker/docker-compose.with-proxy.yml).
  The current proxy maps HTTP ports. Keep the host CA independent of Caddy
  replacement. Preserve API path exclusions, 95 s proxy timeout,
  trusted proxy rules and header rewriting. Prove forwarded host, scheme and
  real client IP behavior on the chosen topology.
- Map [Compose](../../../../docker/docker-compose.yml), [Clean Start](../../../../ezkey-tests/clean-start.sh),
  [fixed ports](../../../../docs/LOCAL_STACK_PORTS.md) and
  [Docker bootstrap](../../../../docker/bootstrap-init/bootstrap-init.sh).
  Account for the single local test stack and the Admin UI launch path.
  Demo Login is in the base Compose file. Keep the optional Maven login
  out of the protected walk. Inspect the actual selected
  Compose configuration without printing secrets. Default test profiles can
  disable rate limits. Separate functional evidence from a rate-limited walk.
- For [Demo Device](../../../../ezkey-demo-device/CONFIGURATION.md) distinguish
  `EZKEY_QR_AUTH_BASE_URL`, the outbound `EZKEY_AUTH_API_URL` and allowed
  hosts. For [Demo Login](../../../../ezkey-demo-login/CONFIGURATION.md)
  check `EZKEY_INTEGRATION_API_URL`, `DEMO_LOGIN_COOKIE_SECURE`, proxy trust,
  Origin checks and cookie scope. Verify the actual request from inside each
  container. Host loopback is not a container's service address.
- [Build CA setup](../../../../docker/build-ca.sh) installs temporary trust
  during image builds. Runtime clients need their own trust configuration.
  Keep the two purposes separate.

## Trust distribution and removal

Use a dedicated lab authority per workstation or disposable runner. Treat adding
a trusted root as a privileged trust decision with effects beyond a single tab.
Compare user, isolated test environment and per-process scope. No root signing
key in Git, images, test artifacts, client containers or logs. Distribute only
the public CA certificate to clients. Verify its fingerprint through a trusted
local path before import. Do not let a website or Ezkey extension install trust.

Specify separate operator actions for initial setup, repeatable preflight,
leaf renewal, intentional CA rotation, compromise response and removal.
Preserve the approved CA identity across destructive stack resets or stop on
unexpected changes. Remove only the exact lab trust entries installed. Document
how to verify removal without affecting unrelated trust anchors.

The following reference covers several milestones. Only the H1 exit checks apply to this slice.

| Client to exercise | What to establish |
|---|---|
| Windows Chrome and Edge, Firefox if available | Identify the effective user or browser trust store. Use dedicated profiles. Show no certificate interstitial, the correct origin and secure cookies. Confirm Firefox separately. |
| [Playwright](https://playwright.dev/docs/chrome-extensions) | Check [the project config](../../../../ezkey-admin-ui/playwright.config.ts) and `EZKEY_ADMIN_UI_URL`. Use bundled Chromium with a persistent test context for extension loading. Keep [HTTPS error checking](https://playwright.dev/docs/api/class-browser#browser-new-context) enabled. Separate page navigation, Node requests and manual branded-browser installation. Keep raw proofs out of traces. |
| [curl](https://curl.se/docs/sslcerts.html) | Record the TLS backend. Compare native trust with `--cacert` on the host and in a container. Check that the backend can actually enforce TLS 1.3. |
| [Bruno GUI](https://docs.usebruno.com/v2/auth/add-and-manage-certs) and [CLI](https://docs.usebruno.com/v2/bru-cli/commandOptions) | Test the custom CA preference and `bru run --cacert` separately. Verify options against the installed version. Distinguish server trust from presenting a client certificate. |
| Node, JVM, Maven, Bruno runners, Python and Docker services | Identify each runtime's actual trust store. Evaluate [NODE_EXTRA_CA_CERTS](https://nodejs.org/api/cli.html#node_extra_ca_certsfile) at process startup, a scoped JVM truststore and appropriate CA bundles in containers. Keep unrelated required trust intact. |
| Physical phone, later | Independent trust and DNS path. Check the app's actual network trust policy on test devices. Never weaken a release build to make a local certificate pass. |
