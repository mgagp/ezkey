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
- At-rest encryption and audit HMAC fail fast, and Actuator health shows both
  ([#267](https://github.com/mgagp/ezkey/issues/267),
  [#268](https://github.com/mgagp/ezkey/issues/268), PR #293). SEC-002, SEC-008.
- Device proof tokens are stored as hashes only
  ([#296](https://github.com/mgagp/ezkey/issues/296), PR #297). SEC-007.
- Admin login failures use one response, so usernames are not enumerable
  ([#307](https://github.com/mgagp/ezkey/issues/307), PR #308). SEC-006.
- Trusted-proxy CIDR configuration fails fast at startup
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
- Admin UI recovery state is cleared at login, logout and 401, and cookie logout fails closed
  (PR #370). SEC-026, SEC-027.
- Backend dependency advisories in the July review were cleared, then Spring Boot carried the
  patched lines (PR #372). SEC-019.
- The Auth API no longer exposes native Actuator metrics and info
  (PR #374). SEC-020.
- A cross-tenant enrollment QR is hidden with 404 (PR #470).
- Springdoc is not served on the public Caddy edge (PR #496).
- Keyset bootstrap is Admin-first (PR #500, ADR-0012).
- The Admin API no longer accepts API-key machine authentication (PR #501).
- The first HA Admin boot claims or adopts the Tink keyset (PR #521).
- Replaying passwordless-wait after approval no longer mints another administrator session
  (PR #522). Follow-up to SEC-001.
- Database roles are least-privilege, and API runtimes do not use `ddl-auto` (PR #625).
- Updating last-used no longer revives a revoked administrator token (PR #637).
- The integrity timeline no longer hides a quiet window as if the chain were empty
  ([#673](https://github.com/mgagp/ezkey/issues/673), PR #676).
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
  ([#756](https://github.com/mgagp/ezkey/issues/756), PR #1526).
- Seal-archive chain verification runs under the heavy-crypto gate and a window cap
  ([#781](https://github.com/mgagp/ezkey/issues/781), PR #830).
- Re-encryption failure records no longer include the raw exception message
  ([#785](https://github.com/mgagp/ezkey/issues/785), PR #830).
- Caller-controlled log values go through `LogSanitizer`
  ([#801](https://github.com/mgagp/ezkey/issues/801)).
- The Python CLI verifies TLS on its reauthentication paths
  ([#802](https://github.com/mgagp/ezkey/issues/802), PR #946).
- Signup URLs are allowlisted, and the ACME demo page no longer has a DOM XSS (PR #804).
- CodeQL sensitive-log and SSRF findings on stored URLs are closed (PR #810).
- Admin and Integration APIs do not create a servlet session on 401, and the servlet cookie is
  `Secure` and `SameSite` ([#816](https://github.com/mgagp/ezkey/issues/816), PR #830).
- PAM debug logs are not written under `/tmp`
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
- Client IP is taken from the trusted proxy, not the leftmost forwarded header; HA replicas do
  not share one rate-limit counter; Postgres is published on `127.0.0.1` only
  ([#1140](https://github.com/mgagp/ezkey/issues/1140),
  [#1141](https://github.com/mgagp/ezkey/issues/1141),
  [#1143](https://github.com/mgagp/ezkey/issues/1143), PR #1146).
- Android blocks the ML Kit usage-telemetry upload
  ([#1147](https://github.com/mgagp/ezkey/issues/1147), PR #1150).
- Android pending-authentication screens exclude device transfer and overlays, and use
  `FLAG_SECURE` ([#1154](https://github.com/mgagp/ezkey/issues/1154), PR #1163).
- Admin and Integration APIs return only operator-useful crypto material
  ([#1180](https://github.com/mgagp/ezkey/issues/1180), PR #1225).
- Admin onboarding returns bind material only while enrollment still needs it
  ([#1266](https://github.com/mgagp/ezkey/issues/1266), PR #1271).
- The respond audit records the outcome, not the device's intention
  ([#1314](https://github.com/mgagp/ezkey/issues/1314), PR #1522).
- IPv6 rate limiting groups addresses on /64
  ([#1361](https://github.com/mgagp/ezkey/issues/1361), PR #1564).
- Anonymous evaluator self-registration and the temporary evaluator console are removed
  ([#1368](https://github.com/mgagp/ezkey/issues/1368),
  [#1365](https://github.com/mgagp/ezkey/issues/1365), PR #1410).
- A key stays enabled while any ciphertext still names it
  ([#1551](https://github.com/mgagp/ezkey/issues/1551), PR #1566).
- Audit delivery states its guarantee and stays observable when delivery fails open
  ([#1581](https://github.com/mgagp/ezkey/issues/1581), PR #1794).
- Unauthenticated decoy waits no longer hold JDBC connections until the pool is exhausted
  ([#1603](https://github.com/mgagp/ezkey/issues/1603), PR #1604).
- The device respond path does not take a second pool connection
  ([#1620](https://github.com/mgagp/ezkey/issues/1620),
  [#1618](https://github.com/mgagp/ezkey/issues/1618), PR #1625).
- Admin sign-in requires a challenge code
  ([#1648](https://github.com/mgagp/ezkey/issues/1648), PR #1675).
- Every authentication attempt carries a challenge code
  ([#1649](https://github.com/mgagp/ezkey/issues/1649), PR #1687).
- The code typed on the phone selects the pending attempt
  ([#1651](https://github.com/mgagp/ezkey/issues/1651), PR #1691).
- Attempts coexist up to a cap, each with its own code
  ([#1652](https://github.com/mgagp/ezkey/issues/1652), PR #1697).
- Android `minSdk` is 37 and the bundled Conscrypt provider is removed
  ([#1744](https://github.com/mgagp/ezkey/issues/1744), PR #1756).
