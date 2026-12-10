# Run the release JARs

How to run an Ezkey release from its GitHub Release assets on an empty PostgreSQL database:
the migration, then the Admin API, the Auth API and the Integration API. This is the shortest
path to a running backend without building. For a full evaluation stack (Admin UI, demo
surfaces), use Docker instead: [`docker/README.md`](../docker/README.md).

Posture: public alpha, laboratory project, not for production
([`VERSIONING_AND_DEPLOY_TRACEABILITY.md`](VERSIONING_AND_DEPLOY_TRACEABILITY.md)). A release
contains no Admin UI: you operate Ezkey through the APIs. How releases are cut:
[`RELEASING.md`](../RELEASING.md).

Proven on 2026-12-10 by following these steps with `0.2.0` JARs built locally with the release
workflow's Maven commands (`-Dchangelist=`), a `git archive` of the tree as the source archive,
PostgreSQL 19 and Java 25: the migration completed and the three APIs reported `UP` (#1211). The
first real release repeats this check on its own assets ([`RELEASING.md`](../RELEASING.md) step 5).

## What you need

- Java 25 and a PostgreSQL server you administer (the project tests with PostgreSQL 19), with
  `psql` on the path.
- From the release page: the four JARs and `SHA256SUMS`, plus **Source code (tar.gz)**. The
  source archive provides each API's `config/` directory and the database scripts used below.

```bash
sha256sum -c SHA256SUMS
tar -xzf ezkey-X.Y.Z.tar.gz          # source archive of the tag: creates ezkey-X.Y.Z/
SRC="$PWD/ezkey-X.Y.Z"
V=X.Y.Z                              # the release version
```

## 1. Database and roles

Ezkey uses one role per service. Pick your own passwords; the values below are placeholders.

```bash
export PGHOST=localhost PGPORT=5432 PGUSER=postgres PGPASSWORD='<superuser password>'
psql -c 'CREATE DATABASE ezkey_db'
export PGDATABASE=ezkey_db POSTGRES_USER=postgres POSTGRES_DB=ezkey_db
export EZKEY_DB_MIGRATE_PASSWORD='<...>' EZKEY_DB_ADMIN_PASSWORD='<...>' \
  EZKEY_DB_AUTH_PASSWORD='<...>' EZKEY_DB_INTEGRATION_PASSWORD='<...>' \
  EZKEY_DB_CRYPTO_PASSWORD='<...>'
sh "$SRC/docker/postgres/init/01-create-roles.sh"
```

## 2. Migration, then grants

```bash
SPRING_DATASOURCE_PASSWORD="$EZKEY_DB_MIGRATE_PASSWORD" java -jar ezkey-migration-$V.jar
sh "$SRC/scripts/db/apply-grants.sh"
```

The migration ends with `Flyway operation 'migrate' completed successfully` and exits 0.

## 3. Encryption and audit keys

At-rest encryption and the audit HMAC are mandatory. Create the two keys once, readable only by
the account that runs the APIs, and keep them: losing the master key loses the encrypted data.

```bash
KEYS="$HOME/.ezkey/keys"
mkdir -p "$KEYS/secrets"
(umask 077
 head -c 32 /dev/urandom | base64 > "$KEYS/secrets/master.key"
 head -c 32 /dev/urandom | base64 > "$KEYS/secrets/audit-hmac.key")
export EZKEY_ENCRYPTION_MASTER_KEY_FILE="$KEYS/secrets/master.key"
export EZKEY_AUDIT_INTEGRITY_HMAC_KEY_FILE="$KEYS/secrets/audit-hmac.key"
```

The Admin API creates the encrypted keyset in the database on first start (ADR-0016); the Auth
API and the Integration API wait for it.

## 4. Start the three APIs

Each API reads `./config/application.properties` from its working directory, so start each one
from a directory that holds a copy of its `config/`. Start the Admin API first.

```bash
JARS="$PWD"
for api in admin auth integration; do
  mkdir -p "run/$api" && cp -r "$SRC/ezkey-$api-api/config" "run/$api/"
done

(cd run/admin && SPRING_DATASOURCE_PASSWORD="$EZKEY_DB_ADMIN_PASSWORD" \
  EZKEY_ADMIN_INITIAL_USERNAME=jane.doe EZKEY_ADMIN_INITIAL_EMAIL=jane.doe@example.org \
  EZKEY_ADMIN_INITIAL_FIRST_NAME=Jane EZKEY_ADMIN_INITIAL_LAST_NAME=Doe \
  java -jar "$JARS/ezkey-admin-api-$V.jar" > admin-api.log 2>&1 &)
(cd run/auth && SPRING_DATASOURCE_PASSWORD="$EZKEY_DB_AUTH_PASSWORD" \
  java -jar "$JARS/ezkey-auth-api-$V.jar" > auth-api.log 2>&1 &)
(cd run/integration && SPRING_DATASOURCE_PASSWORD="$EZKEY_DB_INTEGRATION_PASSWORD" \
  java -jar "$JARS/ezkey-integration-api-$V.jar" > integration-api.log 2>&1 &)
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
release version in `productVersion`.

## 6. First Global Admin

On first start the Admin API prints the first Global Admin's enrollment material in its log and
writes `~/.ezkey/bootstrap/bootstrap-credentials.json` (mode `0600`, includes recovery codes).
Enroll it with the Ezkey mobile app, then use the Admin API
([`docs/ENDPOINT.md`](ENDPOINT.md)). To keep enrollment secrets out of the log, set
`EZKEY_ADMIN_MFA_BOOTSTRAP_CREDENTIALS_OUTPUT_MODE=RECOVERY_PRIMARY`
([`ezkey-admin-api/CONFIGURATION.md`](../ezkey-admin-api/CONFIGURATION.md)).

## Going further

Every property is documented per module (`ezkey-*/CONFIGURATION.md`, index in
[`docs/configuration/README.md`](configuration/README.md)) and can be set as an environment
variable. Before exposing the APIs, read [`SECURITY_POSTURE.md`](SECURITY_POSTURE.md): TLS
termination, rate limits and trusted proxies are yours to configure.
