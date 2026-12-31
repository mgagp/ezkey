# Product Intent — Ezkey

## Purpose

This document defines the product intent, positioning, core requirements, and design principles for Ezkey. It is the global truth about what Ezkey is, why it exists, and what "working well" looks like. Detailed endpoint semantics, operational runbooks, and component-specific behavior belong in the [component packs](../components/README.md) and the legacy [`../../docs/`](../../docs/) hub.

## Nature and Ambition

**What Ezkey is.** A lab project: built solo and AI-first, requested by no one, promised to no one,
and done seriously anyway. It is opinionated on purpose, and says so. It is not a company in the
making: no funding sought, no customers to manage. It is built to learn, to experiment and to stay
current where the frontier moves fastest: agentic AI, and cryptography on its way to post-quantum.

**Who builds it, and what that implies.** One maintainer, with thirty-five years of transactional
back-end work in enterprise systems and OAuth 2 in daily practice, but no specialist training in
security engineering. No sponsor has commissioned a formal audit or penetration test, so none has
been done. Ezkey would welcome one; it does not chase one. In their place, everything is open to
inspection: the code, the protocol, claims kept honest (tamper-evident, not tamper-proof), and
recurring security and hygiene passes recorded in the repository.

**What it aims for.** A free agent in authentication, off the beaten path rather than in tow of
the herd. Its security envelope is capped on purpose: for the applications an adopter owns, aim higher
than TOTP, deliberately below the ceremony of passkeys and WebAuthn. Within that envelope, it takes the strict, modern
choice every time (TLS 1.3 only, hybrid post-quantum key exchange where the stack offers it, every
step of every flow signed). Voluntary simplicity, not a short cut: few moving parts, a modest
container host with PostgreSQL, and a stack kept close to the frontier.

**Data sovereignty, and what it costs.** Ezkey is built so that an adopter can run it anywhere (any
cloud, a data centre, a well-kept office server) and stay in control of its keys and records. That
is why it manages its own encryption at rest and signs its audit trail as a chain, rather than
relying on a platform's key service or log store. This is not a claim to do better than those
services, built by large specialist teams; it is a choice not to depend on them. That choice
carries responsibilities a provider would otherwise shoulder, and Ezkey takes them on knowingly.

**Why it stays discreet.** Carrying those responsibilities with one maintainer is ambitious, and the
posture follows from it: a public alpha that seeks neither customers nor attention, and lets its
code and evidence speak first. The discretion is deliberate, sized to the risk, not modesty for
show.

**How to read it.** A security lead should get the straight answer here: public alpha, no SLA, no
formal audit, judged on what can be verified rather than on what is claimed. An SME that wants to
own its MFA, understand it end to end and run it without a vendor will find a serious option. An
organization that needs formal assurance or certification should look elsewhere, and Ezkey says so
first.

## Product Position

Ezkey is an open-source cryptographic MFA platform created as a distinct alternative to browser-centric authentication models. It is not a FIDO2 implementation, not a WebAuthn layer, and not a simplified passkey variant. Ezkey follows its own protocol, its own trust boundaries, and its own product logic.

Ezkey exists for teams that want strong authentication with direct backend control, explicit cryptographic verification, and practical integration patterns. The product is intentionally backend-first. Its foundation is not browser mediation or ecosystem breadth, but trusted server-side state, cryptographic continuity, and a mobile application that participates as a secure device in that chain.

Ezkey may use secure on-device private-key storage when the platform provides it. That overlap with passkey-capable environments is an implementation building block, not a statement of protocol similarity.

## Problem Statement

Many authentication approaches become difficult to adopt because they combine real security value with ecosystem complexity, integration overhead, or operational opacity.

The problem Ezkey addresses is not "how to copy an existing browser-centric model with fewer steps." The problem is how to provide a strong, modern MFA path that is:

- practical for backend teams to reason about,
- straightforward to integrate through APIs,
- self-hosted and operationally visible,
- cryptographically rigorous from enrollment to authentication.

## Product Thesis

Ezkey is built on four core beliefs:

1. Strong authentication can be backend-first.
2. Security value should come from cryptographic continuity, not protocol sprawl.
3. Developers adopt systems they can understand, integrate, and operate.
4. A mobile-assisted MFA flow can be modern and strong without being defined by browser-centric standards.

## Target Audience

### Primary audience

- Backend developers integrating MFA into existing systems.
- Fullstack developers who prefer server-side control over authentication flows.
- Teams that want self-hosted security infrastructure with explicit trust boundaries.
- Operators and technical decision makers who value transparency and controllable deployment.
- **Global Admin** operators responsible for tenant management, platform operations, and sensitive platform actions such as cryptographic key operations.
- **Tenant Admin** operators responsible for integrations, enrollments, API keys, and day-to-day tenant administration.

For structural analogies (Global Admin ≈ IT/platform ops; Tenant Admin ≈ DevOps bridge) and the **adopter posture** (Ezkey is not the adopting organization's core business), see [`operator-alignment-guide.md`](operator-alignment-guide.md).

### Secondary audience

- Organizations that want a developer-friendly MFA option without depending on a closed vendor model.
- Teams looking for an API-first authentication component that remains easy to reason about.

### Scale and positioning compass

An adopter can be an organization or an individual who wants control over the authentication
process and the data it produces. An SME running its own applications is one example. The
common motivation is data sovereignty (Marc, 2026-12-28, #2005).

**Why limit the options?** Ezkey chooses one mobile approval protocol through the
Authentication API. A separate roaming security key path (such as a YubiKey) would add
enrollment, recovery, testing and support decisions. We leave that choice outside the
product. Keep the checks that make the supported path trustworthy. Use
[Where to stop](design-principles.md#where-to-stop) to judge the next trade-off
(Marc, 2026-12-30, #2005).

For applications the adopter owns, aim higher than TOTP. Use SME workloads as the sizing
baseline. Large-enterprise scale remains outside the design target. Directory changes typically involve
a handful of people at a time, even where the user base is much larger. Do not size a decision on bulk
scenarios unless a real adopter signal calls for it (Marc, 2026-11-05, #1206).

**The most realistic fit.** Protecting a company's own internal applications (billing, metrics,
administration or process consoles) used by a limited internal staff that has no other reason to
pay for a hosted MFA platform. A company already well served by Duo or a similar service should
keep it. Broader adoption is not ruled out, but it is not the plan: even that niche would likely
expect a formal attestation such as SOC 2, which is an open assumption, not a roadmap item (see the
non-goals below) (Marc, 2026-10-22, #984).

**How Ezkey speaks about TOTP.** TOTP is today's market norm and a sound baseline, not a foil. Do not
put it in the same bag as passwords. The claim is scoped: *for your own applications, aim higher than
TOTP* (no shared secret held by the server, every step signed, no push channel). TOTP for services an
adopter does not control stays legitimate, and TOTP managers such as 2FAuth are complementary, not
rivals (Marc, 2026-12-09).

### Reach and platform floor

Two choices follow from [Nature and Ambition](#nature-and-ambition) and are recorded here so one
document owns them (Marc, 2026-12-09, #1260).

- **Reach of our own store listings.** The publisher is an individual in Canada, so Canadian rules
  apply, plus the US rules through the stores' servers. The project is Western-aligned by choice:
  the App Store and Play availability of the Ezkey apps is limited to countries the maintainer
  lists (initially Canada, the United States, the European Union and the United Kingdom, to be
  extended case by case). Self-hosting is unrestricted, and the open source stays open: this is a
  distribution choice, not a licence term. Owner of the detail: [ADR-0022](architecture-decisions.md).
- **Minimum platform level.** It is a deliberate product choice, reviewed every quarter (#1745). It is
  raised when posture, maintenance or a compliance trigger improves and the cost to the usable device
  pool is either low or consciously accepted, which is legitimate while no adopter depends on it. Ask
  what it costs to do it now versus later, and what it costs to go back. Precedents: TLS 1.3 required
  for every Admin UI browser (2026-12); Android API 37 to delete Conscrypt, accepting about 0.9%
  coverage because reverting is cheap (#1744, 2026-12-09).

## Core Product Requirements

### 1. Distinct protocol identity

Ezkey must be described and designed as its own cryptographic MFA approach.

- It must not depend on claims of passkey equivalence.
- It must not imply standards compatibility where none exists.
- It must preserve clear language around its own trust model and protocol boundaries.

### 2. Backend-first integration

Ezkey must be practical for backend integration.

- Core flows must be available through clear HTTP APIs.
- Authentication state must remain explicit and inspectable on the backend.
- Integrating applications must be able to create, observe, and manage authentication attempts without hidden browser dependencies.

### 3. Cryptographic continuity

Ezkey must preserve a coherent cryptographic chain across the full lifecycle.

- During enrollment, `bind` and `verify` must be cryptographically linked.
- During authentication, `pending` and `respond` must be cryptographically linked.
- Tokens and signatures must be scoped to their intended flow and resistant to replay and tampering.
- Backend and mobile roles must remain explicit in the trust model.

### 4. Practical developer experience

Ezkey must feel understandable and usable by developers.

- APIs should remain simple and well documented.
- Local startup should be straightforward.
- The product should be easy to demonstrate end to end.
- The system should favor clarity over unnecessary abstraction.

### 5. Self-hosted operational control

Ezkey must support teams that want direct operational ownership.

- Local and self-hosted deployment must remain first-class.
- Operational behavior should be inspectable through documentation, logs, and predictable APIs.
- Security-sensitive behavior should not depend on opaque third-party platform services.

## Core Concepts

### Integration

An integration is an application or backend system protected by Ezkey. It owns the business context of authentication requests and participates in the trust relationship with the mobile device through the Ezkey backend.

### Enrollment

An enrollment links a user context, an integration, and a mobile device. Enrollment is not just a registration record. It is a cryptographically established relationship that becomes the basis for later authentication.

### Authentication attempt

An authentication attempt is a single MFA decision flow tied to an enrolled device. It carries one-time proof material, state transitions, and the final user decision, with cryptographic validation throughout the flow.

### Administration

Ezkey includes administrative capabilities for operating the system, onboarding trusted administrators, and managing integrations, enrollments, and security-sensitive actions. These capabilities are exposed through the Admin UI and Admin API. The Admin UI is the main day-to-day human administration surface, while the backend remains authoritative for trust, verification, and control.

See the [glossary](../glossary.md) for additional protocol and role vocabulary.

## Security and Trust Model

Ezkey's security model is based on explicit backend trust and cryptographic verification across state transitions.

Key properties:

- One-time proof tokens limit replay. The enrollment invitation is the proof token (and an optional Auth API URL). The enrollment id is a server handle returned at bind, not a field of the QR (ADR-0019).
- Signatures bind requests and responses to the correct flow.
- Enrollment and authentication are both modeled as cryptographic processes, not just API calls with business flags.
- Mobile secure storage can strengthen device key handling and local secret persistence when available, but those layers must be described honestly. In the current Android reference app, per-enrollment private keys live in `Android Keystore` with `StrongBox` requested when available, while long-lived local secrets such as `enrollmentProofToken` and `integrationPublicKey` are sealed at rest through a separate app-level `Android Keystore` AES path rather than being unsealed by the device signing key. See [`docs/CRYPTO.md`](../../docs/CRYPTO.md) and the [mobile component pack](../components/mobile/README.md).
- The backend remains the authoritative source of state and verification.

For example, a valid signature on a fresh challenge establishes use of the enrolled key.
Hardware isolation can protect the private material locally. Neither the signature nor
the [reported storage tier](../../docs/CRYPTO.md) gives the server independent proof of
hardware backing, the identity of the person holding the phone or a biometric check
for that signature.

Component-level realization of this trust model is described in:

- [`components/admin-api/README.md`](../components/admin-api/README.md)
- [`components/mobile/README.md`](../components/mobile/README.md)

## Product Principles

See [`design-principles.md`](design-principles.md) for the full set of principles. Summary:

- **Simplicity** — solve the problem with as little accidental complexity as possible.
- **Pragmatism** — favor approaches developers can adopt, operate, and debug.
- **Explicit trust boundaries** — make clear which component is trusted for what, and why.
- **Developer-first design** — stay understandable from the integrator's perspective.
- **Open source transparency** — keep protocol, code, and operational behavior inspectable.
- **Heavy actions are asynchronous and exclusive** — see below; no long/heavy work on a blocking HTTP request.

### Heavy actions are asynchronous and exclusive

No Ezkey API may expose a long or resource-heavy action (chain verification, seal-archive, re-encryption batches, bulk scans, and similar data-volume-bound work) as a blocking HTTP request. Public deployments on `ezkey.org` and `ezkey.online` sit behind Cloudflare Free, which cuts the origin at **100 s** (HTTP **524**, not raisable) while the server may keep working. Heavy actions return **202**, run as a polled job with a **server-side cap**, and hold a **DB-level single slot** for mutual exclusion across all global admins and replicas (a concurrent request gets **409** with the holder). Synchronous endpoints remain only for bounded, small operations (single record, paginated list). The 100 s limit is not hard-coded in prose: one parameter, `ezkey.http.request-budget-seconds` (default 90 s), caps every request and the long-poll wait slices of the three APIs, and the proxy timeout (95 s) sits above it: [`REQUEST_BUDGET.md`](../../docs/REQUEST_BUDGET.md) (#784). The synchronous Integrity report paths were retired in #784; the only sync Integrity crypto path left is seal-archive pre-verification, capped by `max-seal-window-days` (8 days). The DB-level slot is the heavy-action lease (`ezkey_heavy_action_lease`, #790): [`HA-JOB-COORDINATION.md`](../../docs/HA-JOB-COORDINATION.md) § *Heavy-action lease*.

**Decision trace (2026-10-13):** Recorded the non-blocking heavy-actions principle in product intent because Cloudflare Free proxies time out at 100 s (HTTP 524) on public hosts; umbrella [#789](https://github.com/mgagp/ezkey/issues/789).

## Current Product Surface

At a high level, Ezkey currently includes:

- an `Admin UI`,
- an `Admin API`,
- an `Auth API`,
- an `Integration API`,
- a mobile application,
- local stack and test tooling,
- self-hosted deployment support.

**Community instance vs self-host:** A maintained **public alpha** community instance runs on
**ezkey.online** for evaluation (lab · discreet; alpha ≠ production; no SLA; no IdP parity).
Self-hosted and clean-start deployments remain first-class. There is one onboarding path
everywhere: a Global Admin creates the tenant and the Tenant Admin and hands over an activation
code. There are two ways to evaluate Ezkey: **technical exploration** (clone the repository and
run a clean start, no contact needed) or the **community instance** (write to the Ezkey team by
email; the team replies with an identifier). Anonymous evaluator self-registration was retired on
2026-11-18 ([#1365](https://github.com/mgagp/ezkey/issues/1365)).
Public runtime presets are named **`base`** and **`integrity`** — not an « eval profile ».

Detailed architecture and boundaries are described in [`architecture-overview.md`](architecture-overview.md). Component-specific behavior lives in the [component packs](../components/README.md).

## Non-Goals and Boundaries

Ezkey is not trying to be:

- a FIDO2 certification effort,
- a WebAuthn compatibility layer,
- a browser-first authentication product,
- a claim of standards equivalence by association,
- a SOC 2 Type I/II or other formal-attestation program,
- a feature-maximal identity platform.

Its goal is narrower and more opinionated: provide a coherent, strong, developer-oriented cryptographic MFA path with clear backend control.

## Success Criteria

Ezkey is succeeding when:

- developers can understand the trust model without needing a large ecosystem primer,
- integrations can be completed through well-documented APIs,
- enrollment and authentication remain cryptographically coherent end to end,
- the product remains self-hostable and operationally legible,
- the documentation reflects the same simplicity and pragmatism that the product claims to value,
- agents working from the written intent and principles reach the decisions the maintainer would, so
  that their autonomy grows without the project drifting
  ([principle 20](design-principles.md#20-autonomy-follows-alignment); Marc, 2026-12-25).

## Related Documents

- [`roadmap.md`](roadmap.md) — major product steps and phase sequencing.
- [`features-and-phases.md`](features-and-phases.md) — feature catalog.
- [`architecture-overview.md`](architecture-overview.md) — architectural view and component boundaries.
- [`design-principles.md`](design-principles.md) — cross-product principles.
- [`normative-posture.md`](normative-posture.md) — operational discipline; not a certification program.
- [`lifecycle-model.md`](lifecycle-model.md) — global entity lifecycle rules.
- Repository entry points: [`../../README.md`](../../README.md), [`../../PRD.md`](../../PRD.md) (stub → this document), [`../../docs/PROJECT_POSITIONING.md`](../../docs/PROJECT_POSITIONING.md), [`../../docs/ENDPOINT.md`](../../docs/ENDPOINT.md) (section-scoped API reference), [`../../AGENTS.md`](../../AGENTS.md) (cold-start compass).
