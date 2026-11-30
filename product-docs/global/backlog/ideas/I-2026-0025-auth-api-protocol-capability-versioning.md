# Backlog Idea — `I-2026-0025` Auth API protocol capability versioning

## Metadata

- **ID:** `I-2026-0025`
- **Status:** `incubating`
- **Priority:** `P2`, see `#1582`: the issue label is the source of truth (re-triaged 2026-11-30)
- **GitHub issue:** `#1582`
- **Created at:** `2026-05-19`
- **Updated at:** `2026-11-30`
- **Last reviewed at:** `2026-11-30`
- **Phase tags:** `P1-operability`
- **Component tags:** `auth-api`, `mobile`, `admin-api`, `docs`
- **Captured by:** Marc

## Intent

When `V-2026-0008` moves to implementation: add **capability negotiation** on Auth API (not full URL versioning), support **current + previous** generation, operator visibility, and documented sunset — triggered by mobile protocol evolution (e.g. `V-2026-0001` local-auth).

## Grilling decisions (2026-05-19)

See [`../grill-sessions/blitz-2026-05-08-2-D7-auth-api-versioning-grill-me.md`](../grill-sessions/blitz-2026-05-08-2-D7-auth-api-versioning-grill-me.md).

## Scope

- **In scope (when promoted):** capability fields on enrollment/auth payloads; server dual-path handlers; Problem Details for mismatch; Admin UI read-only generation info; contract doc in product-docs.
- **Out of scope R1:** parallel `/v2` API tree; multiple Play Store app versions; indefinite legacy support.

## Promotion notes

**Incubating** until local-auth or other breaking mobile protocol is ready for design pack.

## Links

- Vision: `V-2026-0008`
- Grill: `../grill-sessions/blitz-2026-05-08-2-D7-auth-api-versioning-grill-me.md`
- Complementary (not overlapping) mobile-release track: advisory installation version/compat
  discovery is a separate, non-authoritative signal explored in
  [`I-2026-08-02-mobile-installation-version-and-compat-discovery`](I-2026-08-02-mobile-installation-version-and-compat-discovery.md);
  distribution-anchored client-update guidance is explored in
  [`I-2026-08-02-mobile-client-update-mechanism`](I-2026-08-02-mobile-client-update-mechanism.md).
  Neither idea changes this idea's scope or contract.
- Post-quantum algorithm agility: until the first adopter, an algorithm change is a flag day
  (clean start + one mobile release) and does not need this capability surface. Explicit
  algorithm identifiers come first (device: #1165). Once adopters exist, hybrid signatures ride
  this surface. See [`I-2026-09-15-post-quantum-protocol-evolution`](I-2026-09-15-post-quantum-protocol-evolution.md)
  and the map [`V-2026-09-15-post-quantum-crypto-posture`](../../vision/V-2026-09-15-post-quantum-crypto-posture.md).
