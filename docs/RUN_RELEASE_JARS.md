# Run the release JARs

How to run an Ezkey release from its GitHub Release assets on an empty PostgreSQL database:
the migration, then the Admin API, the Auth API and the Integration API. This is the shortest
path to a running backend without building. For a full evaluation stack (Admin UI, demo
surfaces), use the published images ([`EVALUATION_WITH_IMAGES.md`](EVALUATION_WITH_IMAGES.md)) or the
source stack ([`docker/README.md`](../docker/README.md)).

Posture: public alpha, laboratory project, not for production
([`VERSIONING_AND_DEPLOY_TRACEABILITY.md`](VERSIONING_AND_DEPLOY_TRACEABILITY.md)). A release
contains no Admin UI: you operate Ezkey through the APIs (the Admin UI ships as a container image,
[`EVALUATION_WITH_IMAGES.md`](EVALUATION_WITH_IMAGES.md)). How releases are cut:
[`RELEASING.md`](../RELEASING.md).

Proven for `0.2.0` (#1211). On 2026-12-10, locally built JARs (`-Dchangelist=`), a `git archive`
of the tree, PostgreSQL 19 and Java 25: the migration completed and the three APIs reported `UP`.
On 2026-12-14, the same check on the draft release assets (checksums and `gh attestation verify`),
empty database: PASS
([comment on #1211](https://github.com/mgagp/ezkey/issues/1211#issuecomment-7710379978)). A draft
has no "Source code (tar.gz)" asset; use the tag archive below.

Proven for `0.3.1` on 2026-12-22: draft assets and images verified, then the steps below on an empty
PostgreSQL 19 database with Java 25. The migration completed and the three APIs reported `UP`.

## What you need

- Java 25 and a PostgreSQL server you administer (the project tests with PostgreSQL 19), with
  `psql` on the path.
- A POSIX host (Linux, macOS, WSL, or a Linux container). A native Windows host is not supported
  by this path: with `RECOVERY_PRIMARY` the Admin API refuses to write the bootstrap credentials
  file without owner-only permissions and stops at startup (observed on `0.3.1`, #1852).
- From the release page: the four JARs, their SBOMs (`*.cdx.json`), `SHA256SUMS` and
  `ezkey-X.Y.Z.sigstore.json`.
- The source archive, which provides each API's `config/` directory and the database scripts
  used below. A draft release has no "Source code (tar.gz)" asset. Download
  `https://github.com/mgagp/ezkey/archive/refs/tags/vX.Y.Z.tar.gz` (the same URL works after
  publication). For `v0.2.0` it unpacks to `ezkey-0.2.0/`.
- To verify where the files come from: a recent GitHub CLI (`gh`). The flags below, including
  `--format json`, were checked against `gh` 2.105.0.

## 0. Verify the download

`SHA256SUMS` proves the download is intact, not who built it: it comes from the same page as the
JARs. The **attestation** proves the origin: each file (JAR, SBOM, `SHA256SUMS`) was built by the
`Release` workflow of `mgagp/ezkey`, on GitHub-hosted runners, from the tag `vX.Y.Z`. It is a
Sigstore keyless signature (SLSA build provenance), with no long-lived project key
([#1220](https://github.com/mgagp/ezkey/issues/1220)). The level claimed is SLSA Build L2; why
not L3: [`SECURITY_POSTURE.md`](SECURITY_POSTURE.md#release-provenance-slsa).

```bash
V=X.Y.Z                              # the release version
sha256sum -c SHA256SUMS
for f in ezkey-*-"$V".jar ezkey-*-"$V".cdx.json SHA256SUMS; do
  gh attestation verify "$f" --repo mgagp/ezkey \
    --signer-workflow mgagp/ezkey/.github/workflows/release.yml \
    --source-ref "refs/tags/v$V" --deny-self-hosted-runners \
    || { echo "FAILED: $f (do not run it)"; break; }
done
```

The loop stops at the first failure, and a failure means: do not run that release. On a terminal,
each file prints `✓ Verification succeeded!`. Without a TTY (a log, a pipe, CI) the same command
prints nothing and still exits 0 when verification succeeds (observed with `gh` 2.105.0 on
`v0.2.0`'s `SHA256SUMS`). Judge success by the exit code, not by the text. To print the verified
attestation, add `--format json` (`gh attestation verify --help`: `--format` accepts `json`).
The command fetches the attestation from GitHub; to check against the copy shipped with the release
instead, add `--bundle "ezkey-$V.sigstore.json"`.

What it does **not** prove: that the code is free of flaws, or that the person who pushed the tag
was allowed to (that is the tag ruleset's job, [`RELEASING.md`](../RELEASING.md) § Rules).

Each JAR has its **SBOM** next to it (`<module>-X.Y.Z.cdx.json`, CycloneDX 1.6, runtime
dependencies). Feed it to your scanner or inventory, for example `grype sbom:ezkey-admin-api-$V.cdx.json`
or Dependency-Track. It lists the Maven runtime graph of the module, so it can name a few entries
the JAR does not embed (empty Spring Boot starters, an optional annotation processor).

```bash
V=X.Y.Z                              # same value as in § 0
curl -fsSL -o "v$V.tar.gz" "https://github.com/mgagp/ezkey/archive/refs/tags/v$V.tar.gz"
tar -xzf "v$V.tar.gz"                # creates ezkey-X.Y.Z/ (the leading v is not in the directory name)
SRC="$PWD/ezkey-$V"
```

## 1. Database and roles

Ezkey uses one role per service. Pick your own passwords (no single quote: the role script puts
them in SQL literals). They stay in **non-exported** shell variables and are passed to one process
at a time, so no service inherits another one's password or the superuser's.

```bash
umask 077                            # logs and files below: owner only
read -rsp 'PostgreSQL superuser password: ' PG_SUPER; echo
MIGRATE_PW='<...>' ADMIN_PW='<...>' AUTH_PW='<...>' INTEGRATION_PW='<...>' CRYPTO_PW='<...>'
PG="PGHOST=localhost PGPORT=5432 PGUSER=postgres PGDATABASE=ezkey_db"

env $PG PGDATABASE=postgres PGPASSWORD="$PG_SUPER" psql -c 'CREATE DATABASE ezkey_db'
env $PG PGPASSWORD="$PG_SUPER" POSTGRES_USER=postgres POSTGRES_DB=ezkey_db \
  EZKEY_DB_MIGRATE_PASSWORD="$MIGRATE_PW" EZKEY_DB_ADMIN_PASSWORD="$ADMIN_PW" \
  EZKEY_DB_AUTH_PASSWORD="$AUTH_PW" EZKEY_DB_INTEGRATION_PASSWORD="$INTEGRATION_PW" \
  EZKEY_DB_CRYPTO_PASSWORD="$CRYPTO_PW" \
  sh "$SRC/docker/postgres/init/01-create-roles.sh"
```

## 2. Migration, then grants

```bash
SPRING_DATASOURCE_PASSWORD="$MIGRATE_PW" java -jar ezkey-migration-$V.jar
env $PG PGPASSWORD="$PG_SUPER" EZKEY_DB_CRYPTO_PASSWORD="$CRYPTO_PW" \
  sh "$SRC/scripts/db/apply-grants.sh"
unset PG_SUPER MIGRATE_PW CRYPTO_PW
```

The migration ends with `Flyway operation 'migrate' completed successfully` and exits 0.

## 3. Encryption and audit keys

At-rest encryption and the audit HMAC are mandatory. Create the two keys once, readable only by
the account that runs the APIs, and keep them: losing the master key loses the encrypted data.
Both files must be mode `600` (the master key is refused otherwise, for example `rwxrwxrwx` on a
mounted Windows folder); keep them on a native Linux filesystem or volume.

```bash
KEYS="$HOME/.ezkey/keys"
mkdir -p -m 700 "$KEYS/secrets"
head -c 32 /dev/urandom | base64 > "$KEYS/secrets/master.key"
head -c 32 /dev/urandom | base64 > "$KEYS/secrets/audit-hmac.key"
export EZKEY_ENCRYPTION_MASTER_KEY_FILE="$KEYS/secrets/master.key"
export EZKEY_AUDIT_INTEGRITY_HMAC_KEY_FILE="$KEYS/secrets/audit-hmac.key"
```

The Admin API creates the encrypted keyset in the database on first start (ADR-0016); the Auth
API and the Integration API wait for it.

## 4. Start the three APIs

Each API reads `./config/application.properties` from its working directory, so start each one
from a directory that holds a copy of its `config/`. Start the Admin API first.

The commands bind every API to `127.0.0.1` (`SERVER_ADDRESS`): the shipped configuration speaks
plain HTTP, logs at `DEBUG` and does not mark cookies `Secure`, so nothing here is fit to expose
as is. Before opening a port, read [`SECURITY_POSTURE.md`](SECURITY_POSTURE.md): TLS termination,
rate limits and trusted proxies are yours to configure. `RECOVERY_PRIMARY` keeps the first
admin's enrollment secrets out of the log (step 6).

`EZKEY_QR_AUTH_BASE_URL` is required since `0.3.0` (#1300): it is the Auth API address that enrollment
invitations carry, and the Admin API refuses to start without it. `http://localhost:8080` is enough for
this local check; a phone needs an address it can reach. The guide at tags `v0.3.0` and `v0.3.1` omits it.

```bash
JARS="$PWD"
export EZKEY_QR_AUTH_BASE_URL=http://localhost:8080
for api in admin auth integration; do
  mkdir -p "run/$api" && cp -r "$SRC/ezkey-$api-api/config" "run/$api/"
done

(cd run/admin && SERVER_ADDRESS=127.0.0.1 SPRING_DATASOURCE_PASSWORD="$ADMIN_PW" \
  EZKEY_ADMIN_MFA_BOOTSTRAP_CREDENTIALS_OUTPUT_MODE=RECOVERY_PRIMARY \
  EZKEY_ADMIN_INITIAL_USERNAME=jane.doe EZKEY_ADMIN_INITIAL_EMAIL=jane.doe@example.org \
  EZKEY_ADMIN_INITIAL_FIRST_NAME=Jane EZKEY_ADMIN_INITIAL_LAST_NAME=Doe \
  java -jar "$JARS/ezkey-admin-api-$V.jar" > admin-api.log 2>&1 &)
(cd run/auth && SERVER_ADDRESS=127.0.0.1 SPRING_DATASOURCE_PASSWORD="$AUTH_PW" \
  java -jar "$JARS/ezkey-auth-api-$V.jar" > auth-api.log 2>&1 &)
(cd run/integration && SERVER_ADDRESS=127.0.0.1 SPRING_DATASOURCE_PASSWORD="$INTEGRATION_PW" \
  java -jar "$JARS/ezkey-integration-api-$V.jar" > integration-api.log 2>&1 &)
unset ADMIN_PW AUTH_PW INTEGRATION_PW
```

The initial Global Admin must name a real person: startup fails on a generic username such as
`admin` ([`README_INITIAL_GLOBAL_ADMIN.md`](../ezkey-admin-api/README_INITIAL_GLOBAL_ADMIN.md)).

## 5. Check that they run

| API | Public port | Health (management port, bound to `127.0.0.1`) |
|---|---|---|
| Admin API | 9080 | `curl -s localhost:9081/actuator/health` |
| Auth API | 8080 | `curl -s localhost:8085/actuator/health` |
| Integration API | 7080 | `curl -s localhost:7081/actuator/health` |

Each answers `"status":"UP"`. `curl -s localhost:9080/api/v1/public/instance-info` shows the
release version in `productVersion` and the first 7 characters of the tag commit in `gitShortSha`
(compare with `git rev-parse --short=7 "v$V^{commit}"`).

## 6. First Global Admin

On first start the Admin API writes `~/.ezkey/bootstrap/bootstrap-credentials.json` (mode `0600`,
includes the recovery codes). Admin login needs a device: the first Global Admin is enrolled on one.
The published Ezkey mobile app is in closed beta (Play internal track, TestFlight) and is not
publicly installable, so the complete functional path is the clone: the Android app built in
developer mode, or the Demo Device built from the repository
([`ezkey-demo-device/README.md`](../ezkey-demo-device/README.md)). Neither is a release artifact (no
demo artifact is published). Once enrolled, use the Admin API ([`docs/ENDPOINT.md`](ENDPOINT.md)).

Without `RECOVERY_PRIMARY` (default `FULL`), the enrollment material is also printed in `admin-api.log`
([`ezkey-admin-api/CONFIGURATION.md`](../ezkey-admin-api/CONFIGURATION.md)).

## Going further

Every property is documented per module (`ezkey-*/CONFIGURATION.md`, index in
[`docs/configuration/README.md`](configuration/README.md)) and can be set as an environment
variable.

## Verify the images

From `0.3.0` the release also publishes five images, `ghcr.io/mgagp/ezkey-<service>:X.Y.Z` for
`migration`, `admin-api`, `auth-api`, `integration-api` and `admin-ui` (#1853). The service images contain the JARs of this release, byte for byte.

```bash
V=X.Y.Z
bad=0
for s in migration admin-api auth-api integration-api admin-ui; do
  img="oci://ghcr.io/mgagp/ezkey-$s:$V"
  gh attestation verify "$img" --repo mgagp/ezkey \
    --signer-workflow mgagp/ezkey/.github/workflows/release.yml \
    --source-ref "refs/tags/v$V" --deny-self-hosted-runners \
    && gh attestation verify "$img" --repo mgagp/ezkey --predicate-type https://cyclonedx.org/bom \
    || { echo "FAILED: $s (do not run it)"; bad=1; break; }
done
[ "$bad" = 0 ]   # exit status 0 only when every image verified
```

The images are `linux/amd64` only. The SBOM attestation of a service image is the CycloneDX file of its JAR; the Admin UI's lists its
production npm dependencies. Neither lists the layers of the base image. No demo image exists: the
Demo Device is built from a clone of the repository.
