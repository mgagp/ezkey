# Backlog Idea — `I-2026-09-15-post-quantum-protocol-evolution` Post-quantum evolution of the Ezkey protocol (umbrella)

## Metadata

- **ID:** `I-2026-09-15-post-quantum-protocol-evolution`
- **Status:** `incubating`
- **Priority:** `P3`
- **Created at:** `2026-09-15`
- **Updated at:** `2026-12-31`
- **Last reviewed at:** `2026-12-31`
- **Component tags:** `auth-api`, `core`, `mobile`, `demo-device`, `sdk`, `crypto-api`, `infra`, `docs`
- **Captured by:** Marc
- **GitHub issue:** [#2033](https://github.com/mgagp/ezkey/issues/2033) (umbrella). Closed children: #1174 (Path 1), #1180 (Path 2), #1165 (Path 3).

## Intent

Own the map and the watch list for Ezkey protocol crypto against a future quantum computer, so
that each slice starts at the right time and no slice is sold as "Ezkey is post-quantum". The
order is:

1. honest claims;
2. verify hybrid TLS;
3. trim crypto exposure in the Admin API;
4. lay down algorithm identifiers before the first adopter;
5. hybrid signatures, a medium-term lab slice gated by technology availability (#2033).

Owner decisions of 2026-12-31 (lab strand, technology-driven path, complexity line, algorithm
identifiers as agility groundwork) live in
[`V-2026-09-15`](../../vision/V-2026-09-15-post-quantum-crypto-posture.md) and #2033.

## Problem and value

- **Problem:** device EC P-256 and integration Ed25519 are pre-quantum. Today the risk is a
  **migration debt with a horizon**, not a present weakness:
  - no adopters;
  - clean starts;
  - NIST IR 8547 deprecates ECDSA/EdDSA after 2030 and disallows them after 2035.

  Algorithm identifiers on the wire are in place (#1165 `deviceKeyAlgorithm`,
  `integrationKeyAlgorithm` = `ed25519`). Path 2 Admin crypto exposure is closed (#1180).
- **Expected value:**
  - one discoverable owner instead of scattered post-quantum remarks;
  - slices that start on explicit **technology** triggers (#2033), not adopter demand alone;
  - agility hooks already laid down while protocol changes are still free (no adopters).

## Scope

- **In scope (map in [`V-2026-09-15`](../../vision/V-2026-09-15-post-quantum-crypto-posture.md) § Evolution paths):**
  - Path 0: honest claims. **Done** in #1158.
  - Path 1: TLS hybrid key-exchange probe and ledger record (ops). **Done** (#1174).
  - Path 2: Admin API / Admin UI crypto exposure trim, after characterization. **Done** (#1180).
  - Path 3: device key algorithm identifier, fail-closed. **Done** (#1165, V45).
  - Path 4: hybrid signatures. Design both sides, implement integration first. **Medium-term lab**,
    with a technology-only wake-up rule (#2033).
  - Path 5: enrollment re-key ceremony. **Won't-do** under the complexity line (#2033): no
    key-to-key transition procedures; an algorithm change stays a flag day.
- **Out of scope:**
  - per-authentication key rotation as a post-quantum strategy (rejected);
  - application-layer ML-KEM (rejected);
  - Grover-motivated lengthening of API keys or recovery codes (removed; ordinary hygiene if ever
    wanted);
  - raising mobile minimum OS versions for post-quantum reasons alone;
  - any PQ marketing claim (honest line: device P-256 and integration Ed25519 are pre-quantum).

## Key assumptions

- TLS 1.3 stays mandatory.
- Until the first adopter, an algorithm change is a flag day: clean start + re-enrollment + one
  mobile release (complexity line, #2033).
- Server-side ML-DSA is JDK-native (JDK 24+). Mobile ML-DSA is platform-native only on iOS 26+ and
  Android API 37+. Ezkey targets iOS 15.5 and minSdk 37 (#1744).
- The path is chosen mainly on technology availability, not on an adopter's request (#2033).

## Risks and exceptions

- **Overclaim:**
  - "post-quantum" because codes are long or keys rotate;
  - "hybrid integration signatures" read as protecting `APPROVED`, when that still rests on the
    device P-256.
- **Supply chain:** the Android ML-DSA verifier (Bouncy Castle vs JS vs native) needs a written
  security-owner opinion. No independent audit of `@noble/post-quantum` was found (2026-11-03).
- **Enrollment invariant:** a failed algorithm upgrade must not unbind a VERIFIED enrollment
  ([`docs/LIFECYCLE_GOVERNANCE.md`](../../../../docs/LIFECYCLE_GOVERNANCE.md)).
- **Duplicate children:** extend `I-2026-07-05` for cycling and `I-2026-0025` for capability
  negotiation; do not fork them. Do not re-open Path 5 as a delivery item.

## Promotion notes

- Paths 1–3 are closed (#1174, #1180, #1165). Further work goes through #2033.
- Path 4 moves to a design pack (`TB-*` or ADR) only when the V-note wake-up rule fires
  (technology triggers only):
  - mobile minimum OS can reach iOS 26 for the device side (Android already at API 37, #1744);
  - an acceptable Android ML-DSA verifier exists for the integration side;
  - the scheduled review arrives (quarterly major-upgrade review; next named horizon: 2028).
- Watch list re-checked at each quarterly major-upgrade review.
- Stay off the release priority compass until a path is funded.

## Links

- Umbrella issue: [#2033](https://github.com/mgagp/ezkey/issues/2033)
- Vision (map, decisions, feasibility, watch list): [`V-2026-09-15-post-quantum-crypto-posture`](../../vision/V-2026-09-15-post-quantum-crypto-posture.md)
- Honest claims: [`docs/SECURITY_POSTURE.md`](../../../../docs/SECURITY_POSTURE.md) (#1158, #2033)
- Device algorithm identifier: #1165 (done)
- Admin crypto exposure: #1180 (done)
- TLS probe: #1174 (done)
- Integration key cycling: [`I-2026-07-05-enrollment-integration-key-cycling`](I-2026-07-05-enrollment-integration-key-cycling.md)
- Protocol capabilities: [`I-2026-0025`](I-2026-0025-auth-api-protocol-capability-versioning.md)
- Proof-token hash-only: [`I-2026-0032`](I-2026-0032-proof-token-hash-only-storage.md)
- ADR-0006: [`architecture-decisions.md`](../../architecture-decisions.md)
- Crypto canon: [`docs/CRYPTO.md`](../../../../docs/CRYPTO.md)
