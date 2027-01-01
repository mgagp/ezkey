# Changelog

Notable changes to Ezkey, one entry per product release. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/); versions follow
[Semantic Versioning](https://semver.org/) with one version for the whole monorepo
([ADR-0017](product-docs/global/architecture-decisions.md#adr-0017-product-versioning-one-semver-for-the-monorepo)).
`0.x` makes no stability promise: Ezkey is a laboratory project in public alpha.

This file is the one canonical place for release notes. The GitHub Release notes are generated
from it (`scripts/release/release-notes.sh`), and other pages link here. Every release has a
`### Security fixes` section: it lists the vulnerabilities fixed in that release, by issue or
advisory, or says `None`. The release workflow refuses a release without it. How to cut a
release: [`RELEASING.md`](RELEASING.md).

## [Unreleased]

### Added

- The Auth API reads the optional `Ezkey-Protocol-Generation` header on the device calls and refuses
  an unsupported generation with a clear problem, before any state change (#2036). Absent means
  generation 1, so installed apps are not affected. Ezkey Mobile, the Demo Device and the Dart and
  TypeScript SDKs send `1`, and Ezkey Mobile says which side must be updated.

## [0.3.1] - 2026-12-22

Security release. Upgrade from any earlier version. Since `0.3.0`: no database migration, no API
change and no configuration change.

### Changed

- Dependencies, patch and minor updates: Spring Boot 4.2.1, Admin UI and Ezkey Mobile libraries,
  and the pinned Maven build image.

### Security fixes

- **Denial of service in the Auth API, high severity** (GHSA-v927-p7mq-8f5c, PR #1955). A small
  request to `POST /api/v1/enrollments/verify` with a malformed signature could make the server
  allocate gigabytes of memory, without a device key or a valid signature, while an enrollment was
  waiting for verification. Signature lengths are now checked before any copy, and a signature
  longer than 72 bytes is refused. Affects `0.2.0` and `0.3.0`. No workaround is documented:
  upgrade.
- `semver` 6.x bumped to 6.3.2 in the Admin UI lockfile (build tooling, PR #1950).

## [0.3.0] - 2026-12-21

### Added

- [QR sign-in](docs/QR_SIGN_IN.md) in Ezkey Mobile and Demo Login (#1892, #1906).
  The short code stays available. On a recognized browser, scanning can approve immediately
  when the service and the account allow it. The phone can still require confirmation.
  Use **Forget all browsers** at the service to withdraw recognition (the reference app also ends other sessions). The server cannot
  see browser associations, so the 30-day idle and 90-day absolute bounds belong to the application.
  The phone matches the scanned QR to an enrollment locally, by a digest of the device public
  key, and pulls only when exactly one enrollment matches (#1906).
  Scan only a login you just started. A QR can be relayed.
- Admin UI: an integration page toggle for automatic sign-in from known browsers (off by
  default, absent on the system integration, off applies at once), and an "Approved
  automatically" label in the attempt list and detail (#1892).
- **Coordinated update to `EZKA2`.** The QR producer (Integration API and the TypeScript SDK),
  the readers (Demo Device, Dart SDK, Crypto API payload helper) and Ezkey Mobile must move
  together. `EZKA1` is rejected: an old app cannot read a new QR, and a new app rejects an old
  one. Typing the code still works everywhere. The typed pull is unchanged for released apps.
- The QR carries a local single-account selection hint (`EZKA2`). No new
  bind field or re-enrollment is needed. The TypeScript SDK pairs `beginBrowserLogin` with
  `prepareBrowserLogin` for revocable browser trust. Demo Login resets pre-upgrade browser
  associations once.
- Container images on GHCR for the five shipped services (migration, Admin API, Auth API,
  Integration API, Admin UI), built from the attested release JARs, with provenance and SBOM
  attestations; the Admin UI image reads its Admin API upstream from `EZKEY_ADMIN_API_UPSTREAM`
  ([#1853](https://github.com/mgagp/ezkey/issues/1853)). No demo image is published.
- An evaluation Compose file that runs the published images, `docker/docker-compose.evaluation.yml`,
  and its guide, `docs/EVALUATION_WITH_IMAGES.md` (#1853).

### Changed

- **Wire change, protocol 0.x, backend and app move together.** `POST /api/v1/enrollments/verify`
  requires `deviceKeyAlgorithm` (only value `ec-p256`), the last segment of the signed
  verify-device line. A missing or unknown value is refused before any state change
  ([#1165](https://github.com/mgagp/ezkey/issues/1165)).
- **Operator action.** `authUrl` is required in the enrollment invitation. The Admin API refuses
  to start without a valid `ezkey.qr.auth-base-url`; authenticators refuse an invitation without
  it ([#1300](https://github.com/mgagp/ezkey/issues/1300)).
- Ezkey Mobile: Home lists the admin MFA block first ([#1904](https://github.com/mgagp/ezkey/issues/1904)),
  and a clearer "Scan to sign in" action with folded automatic sign-in details
  ([#1910](https://github.com/mgagp/ezkey/issues/1910)).
- Release JARs report the tag's short SHA in `gitShortSha`; the release job fails if one does not
  ([#1852](https://github.com/mgagp/ezkey/issues/1852), proof at the tag).
- Docs: Code of Conduct, release provenance stated as SLSA Build L2, and the code quality signals
  that actually run (#1911, #1912, #1916). CI cache changes are internal
  ([#1874](https://github.com/mgagp/ezkey/issues/1874)).
- Demo Device (the phone simulator, built from the repository, not published as an image): it scans a
  sign-in QR from its home screen, reads a QR from a dropped or pasted image, binds an enrollment
  whose Auth URL is the public one in `EZKEY_QR_AUTH_BASE_URL`, and has a per-enrollment automatic
  sign-in switch (off by default) ([#1892](https://github.com/mgagp/ezkey/issues/1892), #1934).

### Fixed

- A late sign-in can no longer recreate forgotten or expired browser trust in Demo Login.
  Wait and cancel are bound to the initiating browser (#1906).
- The audit write no longer waits without bound for a row lock held by the calling transaction:
  it ends after the new optional `ezkey.audit.write.lock-timeout` (default 2 s) and the entry is
  absorbed like any other lost entry (fail-open, alert `AUDIT_WRITE_FAILED`) ([#1767](https://github.com/mgagp/ezkey/issues/1767)).
- The MFA bootstrap retries a lock conflict with a partition ATTACH (3 attempts, then a visible
  startup failure; nothing partial is committed)
  ([#1766](https://github.com/mgagp/ezkey/issues/1766), #1656).
- Refused enrollment deletions, self-revocation and self-deactivation now leave an audit event
  ([#1827](https://github.com/mgagp/ezkey/issues/1827), [#1907](https://github.com/mgagp/ezkey/issues/1907)).
- Retiring an integration turns its automatic sign-in off; the audited previous value is read
  under a row lock, and the refusal on the system integration is audited
  ([#1922](https://github.com/mgagp/ezkey/issues/1922)).

### Security fixes

No CVE in Ezkey's own code and no Ezkey advisory. Dependency advisories fixed in the mobile app's
lockfile (build and test tooling):

- `semver` 7.x bumped to 7.8.6, a medium ReDoS in range parsing, GHSA-rfgr-cjwv-66j6
  (PR #1909).
- `semver` 6.x bumped to 6.3.2 (PR #1869).

Hardening that ships with this release: audit of refused actions (#1827, #1907, #1922), a bounded
audit lock wait (#1767), the explicit device key algorithm (#1165), and QR sign-in consent and
browser revocation (#1892).

## [0.2.0] - 2026-12-14

First product release (the mobile apps already shipped `0.1.2-alpha`, so the line starts at
`0.2.0`).

### Added

- Product releases: one annotated `vX.Y.Z` tag names everything that ships together, and CI builds
  the release JARs from the tag with `SHA256SUMS` ([#1211](https://github.com/mgagp/ezkey/issues/1211)).
- Runnable JARs for the database migration, the Admin API, the Auth API and the Integration API,
  with a guide to run them on an empty PostgreSQL database
  ([`docs/RUN_RELEASE_JARS.md`](docs/RUN_RELEASE_JARS.md)).
- Signed release files: every JAR, SBOM and `SHA256SUMS` carries a GitHub build provenance
  attestation (Sigstore keyless), checked with `gh attestation verify`; each JAR ships with a
  CycloneDX SBOM ([#1220](https://github.com/mgagp/ezkey/issues/1220)).
- Public build identity: `GET /api/v1/public/instance-info` returns `productVersion` and
  `gitShortSha` ([#1477](https://github.com/mgagp/ezkey/issues/1477)).
- Every authentication attempt carries a challenge code, and the code typed on the phone selects
  the attempt ([#1646](https://github.com/mgagp/ezkey/issues/1646)).

### Not in this release

- No Admin UI: operate Ezkey through the APIs (then the CLI). The Admin UI arrives with the
  container images.
- No container images and no packages on public registries yet.

### Security fixes

No CVE and no published security advisory. This is the first release, so the entries below are
the vulnerability remediations and security hardening that landed before any product tag.
Confirmation of this section is the Security review function's check on the release-prep pull
request.

- Passwordless-wait requires the challenge when the attempt has one
  ([#251](https://github.com/mgagp/ezkey/issues/251), PR #255). SEC-001.
- Admin rate limiter covers passwordless-wait and bounds its failure maps
  ([#256](https://github.com/mgagp/ezkey/issues/256), PR #266). SEC-003, SEC-004.
- At-rest encryption always fails startup when Tink cannot initialize. Audit HMAC signing fails
  startup when `ezkey.audit.integrity.required=true` (default `true` in the docker profile,
  `false` otherwise; when `false` a missing key disables signing with a warning). Actuator health
  shows both
  ([#267](https://github.com/mgagp/ezkey/issues/267),
  [#268](https://github.com/mgagp/ezkey/issues/268), PR #293, PR #324). SEC-002, SEC-008.
- Device proof tokens are stored as hashes only
  ([#296](https://github.com/mgagp/ezkey/issues/296), PR #297). SEC-007.
- Admin login failures used one generic 401 response (SEC-006); since PR #1586 a login refused
  before MFA gets a decoy that looks like a real pending login; usernames are not enumerable by
  response, status or timing within the measured in-process floor (PR #1586, C02)
  ([#307](https://github.com/mgagp/ezkey/issues/307), PR #308). SEC-006.
- Trusted-proxy CIDR configuration fails fast at startup when `ezkey.trusted-proxies.required=true`
  (set by the Caddy and Lightsail stacks; default `false`)
  ([#309](https://github.com/mgagp/ezkey/issues/309), PR #310). SEC-011.
- API key secret hashes are encrypted at rest
  ([#311](https://github.com/mgagp/ezkey/issues/311), PR #312). SEC-010.
- Signature validation rejects ECDSA high-S signatures
  ([#313](https://github.com/mgagp/ezkey/issues/313), PR #314). SEC-012.
- Keyset reads take a read-write lock and check the keyset version asynchronously
  ([#316](https://github.com/mgagp/ezkey/issues/316), PR #317). SEC-009.
- A recovery token cannot act as a full administrator session
  ([#357](https://github.com/mgagp/ezkey/issues/357), PR #359). SEC-021.
- API key revoke and read enforce the caller's tenant
  ([#362](https://github.com/mgagp/ezkey/issues/362), PR #363). SEC-022, SEC-023.
- Encryption-key operations are Global Admin only, and manual operations record who acted
  (PR #364). SEC-017, SEC-018.
- Recovery failures use one client response
  (PR #365). SEC-024.
- Pending-count is refused to Integration API keys
  (PR #368). SEC-025.
- Admin UI: recovery state is cleared at login, logout and 401, and cookie logout fails closed
  (PR #370). SEC-026, SEC-027.
- Backend dependency advisories in the July review were cleared, then Spring Boot carried the
  patched lines. Spring Boot 4.1.2 brought jackson-core 2.21.7 (GHSA-p6pp-m3f8-5c89, high);
  jackson-core 2.x is no longer a dependency of the release, which uses Jackson 3
  (tools.jackson.core 3.1.8)
  (PR #372, PR #1045). SEC-019.
- Audit entries are sealed in one INSERT; the Auth and Integration database roles lose UPDATE on
  the audit log (PR #378). Tamper-evident, not tamper-proof: the Admin role keeps purge rights.
- A cross-tenant enrollment QR is hidden with 404 (PR #470).
- Springdoc is not served on the public Caddy edge (PR #496).
- Keyset bootstrap is Admin-first (PR #500, ADR-0012).
- The Admin API no longer accepts API-key machine authentication (PR #501).
- The first HA Admin boot claims or adopts the Tink keyset (PR #521).
- Replaying passwordless-wait after approval no longer mints another administrator session
  (PR #522). Follow-up to SEC-001.
- Unsupported HTTP methods return 405 with `Allow`, IP-keyed Auth endpoints and admin login have
  an unkeyed rate-limit backstop, and enrollment verify without `enrollmentId` returns 400
  (PR #537).
- Database roles are least-privilege, and API runtimes do not use `ddl-auto` (PR #625).
- Updating last-used no longer revives a revoked administrator token (PR #637).
- Admin sessions are revoked when a recovery reset unbinds the enrollment, and SESSION tokens
  tied to a non-VERIFIED enrollment are rejected (PR #657).
- Integrity report reads run under the heavy-crypto gate
  ([#692](https://github.com/mgagp/ezkey/issues/692), PR #743).
- Integrity async jobs emit STARTED and COMPLETED audit entries
  ([#736](https://github.com/mgagp/ezkey/issues/736), PR #741).
- API processes no longer log Spring's generated security password at startup
  ([#737](https://github.com/mgagp/ezkey/issues/737), PR #744).
- A skipped nightly integrity validation is retried and audited
  ([#745](https://github.com/mgagp/ezkey/issues/745), PR #1565).
- Bootstrap enrollment credentials and login challenge codes are not logged
  ([#750](https://github.com/mgagp/ezkey/issues/750), PR #751).
- Auth API DTO `toString` and Demo Device logs no longer include proof tokens, signatures or the
  typed challenge ([#752](https://github.com/mgagp/ezkey/issues/752),
  [#753](https://github.com/mgagp/ezkey/issues/753), PR #754).
- The Java SDK config `toString` no longer exposes `secretKey`
  ([#755](https://github.com/mgagp/ezkey/issues/755), PR #830).
- Secret-bearing DTO and entity `toString` values are masked
  ([#756](https://github.com/mgagp/ezkey/issues/756), PR #1521, PR #1526).
- Seal-archive chain verification runs under the heavy-crypto gate and a window cap
  ([#781](https://github.com/mgagp/ezkey/issues/781), PR #830).
- Re-encryption failure records no longer include the raw exception message
  ([#785](https://github.com/mgagp/ezkey/issues/785), PR #830).
- Caller-controlled log values go through `LogSanitizer`
  ([#801](https://github.com/mgagp/ezkey/issues/801), PR #944, PR #945, PR #947, PR #949,
  PR #950, PR #1040, PR #1047).
- Python CLI: TLS is verified on reauthentication paths
  ([#802](https://github.com/mgagp/ezkey/issues/802), PR #946).
- Site: community-signup URLs are allowlisted, and the ACME demo page no longer builds status with
  HTML (PR #804).
- The Admin API no longer logs the raw recovery token in a rate-limit debug line (PR #810;
  CodeQL sensitive-log).
- Admin and Integration APIs do not create a servlet session on 401. The servlet cookie is
  `HttpOnly` and `SameSite=Strict`; `Secure` is set through `EZKEY_SERVLET_SESSION_COOKIE_SECURE`
  (default `false`, so enable it behind TLS)
  ([#816](https://github.com/mgagp/ezkey/issues/816), PR #830).
- PAM module: debug logs are not written under `/tmp`
  ([#818](https://github.com/mgagp/ezkey/issues/818), PR #829).
- An attempt is expired only after ownership is established
  ([#895](https://github.com/mgagp/ezkey/issues/895), PR #911).
- An invalid signature on respond does not move the attempt to INVALID
  ([#912](https://github.com/mgagp/ezkey/issues/912), PR #916).
- Respond rate-limit buckets are separate, and a failure is debited on 409 only
  ([#918](https://github.com/mgagp/ezkey/issues/918), PR #1357).
- The keyset blob is the only runtime source of truth, rotation uses compare-and-swap, decrypt
  fails closed, and an HA lost update of the blob is closed
  ([#952](https://github.com/mgagp/ezkey/issues/952),
  [#920](https://github.com/mgagp/ezkey/issues/920), PR #961).
- At-rest encryption has no off switch
  ([#942](https://github.com/mgagp/ezkey/issues/942), PR #1782).
- `LogSanitizer` neutralizes every control character, not only CR and LF
  ([#951](https://github.com/mgagp/ezkey/issues/951), PR #1497).
- Enrollment verify proves the request before it changes enrollment state
  ([#1024](https://github.com/mgagp/ezkey/issues/1024), PR #1355).
- An activation code does not authenticate as an Admin session
  ([#1122](https://github.com/mgagp/ezkey/issues/1122), PR #1152).
- Temporary-evaluator mode cannot regenerate a peer administrator's recovery codes
  ([#1123](https://github.com/mgagp/ezkey/issues/1123), PR #1356).
- The pending rate-limit budget is spent only after enrollment ownership
  ([#1124](https://github.com/mgagp/ezkey/issues/1124), PR #1357).
- Client IP comes from the trusted proxy (X-Forwarded-For walked right to left, CF-Connecting-IP
  off by default); Postgres is published on `127.0.0.1` only. Rate-limit counters stay in memory
  per replica; the effective limit scales with the replica count (documented)
  ([#1140](https://github.com/mgagp/ezkey/issues/1140),
  [#1141](https://github.com/mgagp/ezkey/issues/1141),
  [#1142](https://github.com/mgagp/ezkey/issues/1142),
  [#1143](https://github.com/mgagp/ezkey/issues/1143), PR #1146).
- Android app (store track): the ML Kit usage-telemetry upload is blocked
  ([#1147](https://github.com/mgagp/ezkey/issues/1147), PR #1150).
- Android app (store track): pending-authentication screens exclude device transfer and overlays,
  and use `FLAG_SECURE` ([#1154](https://github.com/mgagp/ezkey/issues/1154), PR #1163).
- Admin and Integration APIs return only operator-useful crypto material
  ([#1180](https://github.com/mgagp/ezkey/issues/1180), PR #1225).
- Admin onboarding returns bind material only while enrollment still needs it
  ([#1266](https://github.com/mgagp/ezkey/issues/1266), PR #1271).
- The respond audit records the outcome, not the device's intention
  ([#1314](https://github.com/mgagp/ezkey/issues/1314), PR #1522).
- Auth API pending and respond rate limits group IPv6 clients on /64
  ([#1361](https://github.com/mgagp/ezkey/issues/1361), PR #1564).
- Anonymous evaluator self-registration and the temporary evaluator console are removed
  ([#1368](https://github.com/mgagp/ezkey/issues/1368),
  [#1365](https://github.com/mgagp/ezkey/issues/1365), PR #1410).
- A key stays enabled while any ciphertext still names it
  ([#1551](https://github.com/mgagp/ezkey/issues/1551), PR #1566).
- Application logs truncate client IPs to /24 and /48 (PR #1733,
  [#1722](https://github.com/mgagp/ezkey/issues/1722)). Privacy hardening.
- Audit records for enrollment deletion are written after commit; the chain gap check no longer
  rolls back with the caller (PR #1826, PR #1778,
  [#1542](https://github.com/mgagp/ezkey/issues/1542)).
- The Auth API denies by default: an explicit permit list replaces `anyRequest().permitAll()`
  (PR #1586, C01).
- Admin login unknown-user and known-user attempts are indistinguishable (decoy attempt, shared
  decoy key across replicas, response floor); usernames are not enumerable by response, status or
  timing within the measured in-process floor (PR #1586, C02).
- An administrator session can no longer be issued, nor an Auth respond completed, after the
  account, enrollment or tenant was deactivated or revoked while the request waited (row locks,
  revalidation) (PR #1586, C07).
- JSON bodies are capped at 256 KiB (413); Admin pagination caps at 100 rows (400); a public
  deployment fails closed if rate limiting is disabled for a listed key (PR #1586, C09).
- Audit delivery states its guarantee and stays observable when delivery fails open
  ([#1581](https://github.com/mgagp/ezkey/issues/1581), PR #1794).
- Unauthenticated decoy waits no longer hold JDBC connections until the pool is exhausted
  ([#1603](https://github.com/mgagp/ezkey/issues/1603), PR #1604).
- The device respond path does not take a second pool connection
  ([#1620](https://github.com/mgagp/ezkey/issues/1620),
  [#1618](https://github.com/mgagp/ezkey/issues/1618), PR #1625).
- Android app (store track): `minSdk` is 37 and the bundled Conscrypt provider is removed, so a
  device below API 37 can no longer install the app
  ([#1744](https://github.com/mgagp/ezkey/issues/1744), PR #1756).
