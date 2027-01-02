# Local stack — ports (direct vs Caddy)

This page frames the **two host-level ways** the same APIs are reachable after a typical `ezkey-tests/clean-start.sh` run: **direct published ports** (Spring Boot inside Docker) and **Caddy reverse proxy** ports on the host. Both are intentional; they do not replace each other. On **Rootbeer** (Windows local test host), the single clean-start stack keeps these fixed ports by design — see root [`AGENTS.md`](../AGENTS.md) § *Rules*.

For **what to test** on each URL (headers, Bruno, `curl`), see **[admin-ui-security-validation.md](admin-ui-security-validation.md)**.

## Direct vs Caddy (host)


| Role                         | Direct (container published ports) | Via Caddy on host (`docker-compose.with-proxy.yml`)       |
| ---------------------------- | ---------------------------------- | --------------------------------------------------------- |
| Auth API                     | `8080`                             | `18080` → forwards to `auth-api:8080`                     |
| Admin API                    | `9080`                             | `19080` → forwards to `admin-api:9080`                    |
| Integration API              | `7080`                             | `17080` → forwards to `integration-api:7080`              |
| Crypto API                   | `9090`                             | **No Caddy hop in the current compose file** — use `9090` |
| Admin API (management)       | `127.0.0.1:9081`                   | **Not exposed through this Caddy file** — use `9081`      |
| Auth API (management)        | `127.0.0.1:8085`                   | **Not exposed through this Caddy file** — use `8085`      |
| Integration API (management) | `127.0.0.1:7081`                   | **Not exposed through this Caddy file** — use `7081`      |
| Crypto API (management)      | `127.0.0.1:9091`                   | **Not exposed through Caddy** — use `9091`                 |
| Demo Device (management)     | `127.0.0.1:8084`                   | **Not exposed through Caddy** — use `8084`                 |
| Demo Device (phone simulator) | `127.0.0.1:8083` (`127.0.0.1:3080` on its own) | **Not exposed through Caddy**; loopback only, no login (#1944) |
| Demo Login                   | `8082`                             | Node app; health at `/healthz`, no Actuator (#1430) |
| JavaMelody collector (opt-in `--with-java-melody`) | `8088` | **No Caddy hop** — collector UI only |

**Management host publish:** local `docker-compose.yml` maps management ports as
`127.0.0.1:<port>:<port>` only. Inside the container the JVM listens on `0.0.0.0`
(`management.server.address=0.0.0.0` in each `application-docker.properties`, #905) so
Docker peers and HAProxy healthchecks (e.g. `ezkey-pam/test/test_pam.sh` →
`integration-api:7081`, HA `check port 8085`) keep working. Do **not** set
`MANAGEMENT_SERVER_ADDRESS=127.0.0.1` on the local compose (that binding is community-only).
IDE defaults keep `127.0.0.1`.

**Reserved management ports:** `8084` (demo-device), `8087` (crypto IDE default),
`9091` (crypto Docker). Confirm they stay free of other services before reassigning.

**IDE defaults** (`config/application.properties` / demo-device JAR defaults): management port +
`management.server.address=127.0.0.1` on Admin/Auth/Integration/Crypto/Demo Device (E5).


**Servlet session cookies on localhost:** each Spring servlet app sets a distinct `server.servlet.session.cookie.name` (demo-device `EZKEY_DEVICE_SESSION`, plus `EZKEY_*_API_SESSION` on the APIs) so browsers do not overwrite sessions across ports — a shared default `JSESSIONID` caused “session expired” across demo apps (#799). Demo Login (Node) uses its own cookie, `demo_login_session`. APIs keep the property in `config/application.properties` (external config shipped with the image); demos keep it in the JAR `src/main/resources/application.properties`. Redeploying the demo device drops any in-memory sessions that still used the old cookie name. Cross-cutting guard: `node --test scripts/lib/session-cookie-names.test.mjs` (RED fixtures under `scripts/lib/fixtures/session-cookie-names/`; tolerates `=` / `:` with spaces; last assignment within a file; each `application-*.properties` profile checked separately as base+that-profile — #807).

**Default for day-to-day manual testing (Bruno, curl, OpenAPI links):** use **direct** URLs (`8080`, `9080`, `7080`, …). Same semantics as the services; minimal moving parts.

**When to use Caddy ports (`19xxx` / `18xxx` / `17xxx`):** when you need to exercise the **reverse-proxy path**: baseline **response headers** on API JSON, `X-Forwarded-*`, `EZKEY_TRUSTED_PROXIES_CIDRS` / client IP behavior, or other **prod-like** behavior from the host.

**Clean start:** By default, `clean-start.sh` includes the Caddy overlay **in addition to** direct ports. You are not forced to use Caddy for every call. To run without the proxy stack: `./clean-start.sh --no-proxy`.

**Lab HTTPS (opt-in, #2005):** `./clean-start.sh --lab-https` replaces both columns above. The browser
surfaces are on `https://*.ezkey.test:8443` and no business port is published. See
[LAB_HTTPS.md](LAB_HTTPS.md).

## Bruno

Versioned environments under `bruno/environments/` (see [`bruno/README.md`](../bruno/README.md)):


| Environment | Use |
|-------------|-----|
| `local` | Direct ports: `base_url` → `8080`, `base_url_admin_api` → `9080`, `base_url_integration_api` → `7080`, `base_url_crypto_api` → `9090`, `base_url_integration_api_mgmt` → `7081`. |
| `local-via-caddy-proxy` | Same variable names; Auth/Admin/Integration base URLs point at `18080` / `19080` / `17080`. Crypto and integration management stay on `9090` and `7081` (unchanged). |


Switch the active environment in Bruno (or `./scripts/bruno-health.sh --env …`) depending on whether you are testing the **direct** or **proxy** path.

## Demos and bootstrap (Docker network)

**Demo Device**, **Demo Login**, and similar containers should keep using **intra-compose** service names and **internal** ports (e.g. `auth-api:8080`, `admin-api:9080`). There is no `auth-api:18080` on the Docker network — `18080` is a **host** mapping for Caddy.

Pointing demos at `host.docker.internal:18080` by default would add fragility and rarely helps the nominal integration flow. **Default:** demos and bootstrap flows stay on **direct service URLs** inside Compose; use **Caddy host ports** from the **host** (Bruno on your machine, browser to localhost) when you explicitly want the proxy path.

## HA mode (`docker-compose.ha.yml`)

Separate compose project (`ezkey-ha`): **2×** Admin API + **2×** Auth API behind HAProxy. Not the
same as the daily Caddy overlay — do not mix HA and single-stack assumptions.

| Role | Host port | Notes |
|------|-----------|--------|
| Admin API (via HAProxy) | `9080` | Round-robin to `admin-api-1` / `admin-api-2` |
| Auth API (via HAProxy) | `8080` | Round-robin to `auth-api-1` / `auth-api-2` |
| HAProxy Admin stats | `127.0.0.1:9081` | `http://localhost:9081/stats` (loopback-only host publish, #905) |
| HAProxy Auth stats | `127.0.0.1:8085` | `http://localhost:8085/stats` (loopback-only) |
| HAProxy Integration stats | `127.0.0.1:7081` | `http://localhost:7081/stats` (loopback-only) |
| JavaMelody collector (opt-in) | `8088` | `./clean-start.sh --ha --with-java-melody` — both replicas per API |

Entrypoints: `./docker/start-ha.sh`, `./ezkey-tests/clean-start.sh --ha`. Full runbook:
[`docker/README-HA.md`](../docker/README-HA.md). Parity follow-up: `I-2026-0003`.

With the `docker-dev` overlay used by HA Clean Start, `/actuator/health` is available on the loopback ports below. Check both replicas before diagnosing an operation that goes through HAProxy (#1789).

| API | Replica 1 | Replica 2 |
| --- | --- | --- |
| Admin | 19081 | 29081 |
| Auth | 18085 | 28085 |
| Integration | 17081 | 27081 |

## Related docs

- **[admin-ui-security.md](admin-ui-security.md)** — Admin UI token handling, Caddy headers, clean-start proxy default.
- **[admin-ui-security-validation.md](admin-ui-security-validation.md)** — How to validate headers and token behavior (checklist).
- **[../docker/caddy/Caddyfile](../docker/caddy/Caddyfile)** — API proxy blocks and comments for host port mapping.
- **[../docker/README-HA.md](../docker/README-HA.md)** — HA stack architecture, ShedLock checks, HAProxy stats.

