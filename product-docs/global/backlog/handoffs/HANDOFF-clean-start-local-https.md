# Handoff · Trusted local HTTPS for Docker Clean Start

**Status:** open · 2026-12-30 · independent design session ·
[Lab A / F4, #2005](https://github.com/mgagp/ezkey/issues/2005)

**Settled scope, 2026-12-30.** Marc selected [H1 then H2](../TB-2026-12-28-central-browser-proof.md#trusted-local-https)
for Lab A. Keep H3 independent. The implementation, local trust anchor and
any new dependencies remain open for review before G1.

## Start a fresh session with this prompt

Read this file in full. Work in French with Marc and write repository material
in English. Start in Plan mode. Follow the applicable AGENTS.md, the product
compass, [design principles](../../design-principles.md) and
[methodology](../../../methodology/README.md). Treat this as a cross-component
design. Read the [Lab A brief](../TB-2026-12-28-central-browser-proof.md) on
`docs/lab-a-browser-proof` if it has not reached main. Check current main, related
issues, PRs and local changes independently. Leave the Lab A worktree untouched.

- **Objective.** Recommend a repeatable opt-in HTTPS setup for a self-hosted
  evaluator. Minimize manual trust configuration across browser, CLI and
  container clients. Separate what the browser proof experiment needs from a
  possible stack-wide move to TLS.
- **Quality.** TLS 1.3 only for each protected hop, hostname and chain validation
  enabled, exact origins, scoped trust and safe teardown. Prove the ordinary
  functional baseline remains available separately. No silent fallback.
- **Done for this session.** Deliver a topology, option comparison, proposed
  trust lifecycle and runbook, evidence plan, rough effort by milestone and a
  proposed way to meet H1 and H2. Distinguish repository evidence from live
  results. Marc decides scope, dependencies, implementation and merge.
- **Constraints.** Begin with a read-only investigation. Do not change trust
  stores, DNS, host files, policy, key material, containers or test volumes in
  the design pass. No public deployment, tunnel or new dependency assumed.
  Agree the frame before editing and use a dedicated branch from current main
  for a subsequent change. Clean Start destroys test volumes.

## First question · what needs HTTPS?

Map each client → server hop with its actual DNS name, port, TLS terminator,
certificate subject alternative names, trust source and verification owner.
Include a topology diagram. Report three different scopes.

1. **H1 · Browser-facing evidence for Lab A.** Trusted HTTPS for the two real login
   origins, same-origin Admin UI → Admin API routes and Demo Login → its own
   backend. Include Demo Device as a browser surface and the public Auth URL
   in QR codes where exercised. Example names are `admin.ezkey.test`,
   `login.ezkey.test`, `device.ezkey.test` and `auth.ezkey.test`. Pick a
   repeatable name resolution strategy before using them. B2 sends the browser
   proof through each application. The extension needs no CA management or
   direct Auth host permission.
2. **H2 · Verified origin connections.** Inventory Caddy → upstream, Demo Login →
   Integration API, Demo Device → Auth API, bootstrap → APIs, test helpers
   and the service calls carrying authentication material. Show how to trust
   internal names, validate upstream TLS and exclude unintended direct access.
   If any hop remains HTTP, label it explicitly. An edge-only rehearsal can
   test browser behavior but cannot establish the protected B2 result. Apply
   the H2 rule to each hop and mark missing verification as blocking that walk.
3. **H3 · Independent migration.** Price the remaining functional and elective suites,
   HA, health checks, management endpoints, OpenAPI generation, Bruno, CI,
   remote clients and non-HTTP transports separately. Do not make a global
   migration a prerequisite for either lab milestone. State what
   evidence would justify changing the Clean Start default.

## Repository starting points

- [Existing Admin UI HTTPS guidance](../../../../docs/admin-ui-security.md#https-hsts-and-mkcert)
  already suggests mkcert and Caddy. Trace commit `244947217`. Compare the
  [Admin UI Caddyfile](../../../../ezkey-admin-ui/docker/Caddyfile) with
  the distinct [API proxy](../../../../docker/caddy/Caddyfile) and
  [proxy override](../../../../docker/docker-compose.with-proxy.yml).
  The current proxy maps HTTP ports. Check how its data directory survives
  container replacement. Preserve API path exclusions, 95 s proxy timeout,
  trusted proxy rules and header rewriting. Prove forwarded host, scheme and
  real client IP behavior on the chosen topology.
- Map [Compose](../../../../docker/docker-compose.yml), [Clean Start](../../../../ezkey-tests/clean-start.sh),
  [fixed ports](../../../../docs/LOCAL_STACK_PORTS.md) and
  [Docker bootstrap](../../../../docker/bootstrap-init/bootstrap-init.sh).
  Account for the single local test stack, the optional Maven login, the
  Demo Login profile and the Admin UI launch path. Inspect the actual selected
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

## Compare these open-source approaches

| Candidate | Why study it | Cost or decision |
|---|---|---|
| [Caddy local HTTPS](https://caddyserver.com/docs/automatic-https#local-https) | Already in the stack. A local issuer can automate leaf renewal. Use an explicit internal issuer for test names. | Container trust does not propagate to the host. Protect sensitive signing state outside disposable volumes. Decide whether online CA key custody in the proxy is acceptable. |
| [mkcert](https://github.com/FiloSottile/mkcert) on the workstation with Caddy serving issued certificates | [DDEV](https://docs.ddev.com/en/stable/users/install/ddev-installation/) demonstrates one-time initialization and [browser-specific setup](https://docs.ddev.com/en/stable/users/install/configuring-browsers/). Keeps the CA signing key outside Docker. | Additional development tool, explicit trust installation, leaf renewal and mount lifecycle. Mount only each server's leaf chain and matching private key, read-only and outside the repository. |
| [Smallstep step-ca](https://smallstep.com/docs/step-ca/) | Private issuance with ACME if several services or hosts require automated renewals. | Compare operational cost only if simpler choices fail a concrete need. |

Start with Caddy and mkcert. Prefer the smallest option that keeps issuer keys
under the operator's control and works across two clean starts. Verify the
[Caddy TLS minimum](https://caddyserver.com/docs/caddyfile/directives/tls)
explicitly. The default minimum permits TLS 1.2. Check the
[upstream transport](https://caddyserver.com/docs/caddyfile/directives/reverse_proxy)
independently. Local HTTPS alone does not provide client authentication.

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

| Client to exercise | What to establish |
|---|---|
| Windows Chrome and Edge, Firefox if available | Identify the effective user or browser trust store. Use dedicated profiles. Show no certificate interstitial, the correct origin and secure cookies. Confirm Firefox separately. |
| [Playwright](https://playwright.dev/docs/chrome-extensions) | Check [the project config](../../../../ezkey-admin-ui/playwright.config.ts) and `EZKEY_ADMIN_UI_URL`. Use bundled Chromium with a persistent test context for extension loading. Keep [HTTPS error checking](https://playwright.dev/docs/api/class-browser#browser-new-context) enabled. Separate page navigation, Node requests and manual branded-browser installation. Keep raw proofs out of traces. |
| [curl](https://curl.se/docs/sslcerts.html) | Record the TLS backend. Compare native trust with `--cacert` on the host and in a container. Check that the backend can actually enforce TLS 1.3. |
| [Bruno GUI](https://docs.usebruno.com/v2/auth/add-and-manage-certs) and [CLI](https://docs.usebruno.com/v2/bru-cli/commandOptions) | Test the custom CA preference and `bru run --cacert` separately. Verify options against the installed version. Distinguish server trust from presenting a client certificate. |
| Node, JVM, Maven, Bruno runners, Python and Docker services | Identify each runtime's actual trust store. Evaluate [NODE_EXTRA_CA_CERTS](https://nodejs.org/api/cli.html#node_extra_ca_certsfile) at process startup, a scoped JVM truststore and appropriate CA bundles in containers. Keep unrelated required trust intact. |
| Physical phone, later | Independent trust and DNS path. Check the app's actual network trust policy on test devices. Never weaken a release build to make a local certificate pass. |

## Proof required before rollout

Propose a short operator walk with commands, expected results, failure messages
and rollback. Retain a per-client evidence table, version, endpoint, negotiated
protocol, issuer fingerprint, outcome and elapsed operator time.

- Verify strict TLS 1.3, correct name and expected chain for each claimed hop.
  Wrong names, unknown or expired issuers, an expired leaf and TLS 1.2 must
  fail on the relevant path. No skipped verification, browser exception,
  blanket trust or silent HTTP fallback. Protect the browser-facing hostname
  from direct alternative login routes.
- Verify the same trust after a second empty-stack start, after replacing a
  leaf, and failure after deliberate trust removal in the isolated test
  environment. Demonstrate removal without distributing the CA private key.
- Walk Admin login, Demo login, QR routing, protected waits, cancellation and
  identity checks. Until B2 exists, run the existing login as a transport
  rehearsal and explicitly leave B2 evidence pending. Check cookie isolation,
  CSRF, proxy headers, logging, timeouts, rate limits and old functional tests.
- Report which changes would affect configuration docs, scripts, generated
  specs, Bruno environments, test hosts and CI. Keep HTTPS adoption independent
  from browser-proof opt-in. Follow the [handoff lifecycle](README.md) on closeout.
