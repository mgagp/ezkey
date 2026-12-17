# Evaluate Ezkey from the published images

Run the Admin UI and the three APIs on your machine from the container images of a release, with no
build. Public alpha, laboratory project, not for production
([`VERSIONING_AND_DEPLOY_TRACEABILITY.md`](VERSIONING_AND_DEPLOY_TRACEABILITY.md)). Decision and scope:
[#1853](https://github.com/mgagp/ezkey/issues/1853).

## What is published, and what is not

Five images per release, `ghcr.io/mgagp/ezkey-<service>:X.Y.Z`: `migration`, `admin-api`, `auth-api`,
`integration-api` and `admin-ui`. **No demo artifact is published, neither JAR nor image** (owner
decision 2026-12-14, #1853): there is no Demo Device, no `crypto-api` and no `bootstrap-init` image.
The device you evaluate with is **the published Ezkey mobile app**, or **the Demo Device built from a
clone** of the repository. The mobile apps are in closed beta (Play internal track, TestFlight; not
publicly listed), so today the complete functional path is the clone.

**Admin login always needs a device.** Ezkey has no password: the first Global Admin is enrolled on a
device, and every admin login is approved on it. The recovery codes are an emergency path once a
device is enrolled, not a way to skip one.

## 1. Get the compose file and verify the images

You need Docker with Compose, and a clone or source archive of the same tag
(`https://github.com/mgagp/ezkey/archive/refs/tags/vX.Y.Z.tar.gz`): the compose file mounts the
PostgreSQL role script and the grants script from it.

Verify what you will run (provenance and SBOM of each image):
[`RUN_RELEASE_JARS.md`](RUN_RELEASE_JARS.md) § Verify the images.

## 2. Start the stack

```bash
export EZKEY_VERSION=X.Y.Z          # required; there is no `latest`
docker compose -f docker/docker-compose.evaluation.yml up -d
docker compose -f docker/docker-compose.evaluation.yml ps     # admin-api reaches "healthy"
```

A `keygen` step creates the encryption master key and the audit HMAC key in a Docker volume on first
start, owner-only, and never replaces an existing one. Losing that volume makes the stored data
unreadable; an evaluation instance is disposable, a real one is not (`ezkey-core/CONFIGURATION.md`
§ Encryption at Rest).

Admin UI: `http://127.0.0.1:3090` (`ADMIN_UI_PORT` to change it). Ports are published on `127.0.0.1`
only. `EZKEY_IMAGE_REGISTRY` (default `ghcr.io/mgagp`) points the five images at a mirror. The
source stack's runtime rate-limit requirement is relaxed here, as in `docker/docker-compose.yml`
(`EZKEY_RUNTIME_REQUIRE_RATE_LIMITS=false`): if you open the Auth API beyond this machine, only use a
network you trust. The Admin UI container reaches the Admin API through `EZKEY_ADMIN_API_UPSTREAM`
(`admin-api:9080` here, set by the compose file).

## 3. Enroll the first Global Admin

By default (`full` output mode) the Admin API prints the enrollment material of the first Global
Admin in its log, with a QR of the enrollment payload:

```bash
docker compose -f docker/docker-compose.evaluation.yml logs admin-api
```

Bind it with a device before the 24 hours of the invitation run out
(`EZKEY_ADMIN_MFA_BOOTSTRAP_ENROLLMENT_EXPIRATION_HOURS`):

- **Android app built from the clone:** developer mode,
  [`ezkey_mobile/AGENTS.md`](../ezkey_mobile/AGENTS.md) § Android debug build. A phone must reach the Auth
  API: set `EZKEY_QR_AUTH_BASE_URL` to an address it can reach and `EZKEY_AUTH_API_BIND` to the
  interface that serves it (for example `0.0.0.0`) before `up`. This opens the Auth API on your
  network: keep it to a network you trust.
- **Demo Device built from the clone:** [`ezkey-demo-device/README.md`](../ezkey-demo-device/README.md)
  (simulated phone, not a store client). It must reach the Auth API URL put in the QR.
- **The published store app**, once it is publicly installable.

Then open the Admin UI and log in: approve the login on the device.

The first Global Admin is `admin.docker` by default. For another person set
`EZKEY_ADMIN_INITIAL_USERNAME`, `EZKEY_ADMIN_INITIAL_EMAIL`, `EZKEY_ADMIN_INITIAL_FIRST_NAME` and
`EZKEY_ADMIN_INITIAL_LAST_NAME` before the first `up` (a generic username such as `admin` is refused).

**Lost the log, or the invitation expired?** Recovery codes are in the credentials file:

```bash
docker run --rm -v ezkey-evaluation_bootstrap-artifacts:/data alpine cat /data/bootstrap-credentials.json
```

Use one in the Admin UI account recovery, reset the enrollment, then bind again with a device.
`EZKEY_ADMIN_MFA_BOOTSTRAP_CREDENTIALS_OUTPUT_MODE=recovery_primary` keeps enrollment secrets out of the
log; it asks for the recovery step first, so it is the longer path for an evaluation.

## 4. Stop and clean up

```bash
docker compose -f docker/docker-compose.evaluation.yml down        # keep the data
docker compose -f docker/docker-compose.evaluation.yml down -v     # also delete the database and keys
```

## What is proven, and what is not

- Proven by the release workflow (#1853): the images are built from the attested JARs, with
  provenance and SBOM attestations verified at release time.
- Run on 2026-12-17 (cloud, Docker 29): this compose file against four service images built from the
  same Dockerfile and release JAR layout (`JAR_SOURCE=release-jars`) and the production Admin UI image.
  Postgres, `keygen`, migration and grants ran, the three APIs reached `healthy`, the Auth API answered
  `instance-info`, the Admin UI answered on 3090 and proxied `/api/*` to the Admin API, and the first
  Global Admin enrollment material and recovery-codes file were produced. The only difference from a
  release image is the base layer: the sandbox could not install `curl`, so its health checks used
  `wget`.
- **Not yet proven** (recorded on #1853 after the first release that carries the images): the first
  `docker compose up` against the published `ghcr.io` images on a clean machine, and the device bind
  (Android app or Demo Device built from a clone) to that stack and the Admin UI login that follows.
