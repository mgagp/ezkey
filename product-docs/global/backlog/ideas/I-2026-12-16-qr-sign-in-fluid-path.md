# Backlog Idea — `I-2026-12-16-qr-sign-in-fluid-path` Sign-in by QR scan, with an opt-in fluid path

## Metadata

- **ID:** `I-2026-12-16-qr-sign-in-fluid-path`
- **Status:** `done` (slices 1 to 4 merged or in review under #1892; the decision frame is kept)
- **Priority:** see [#1892](https://github.com/mgagp/ezkey/issues/1892) (P1, milestone v0.3.0, Marc,
  2026-12-17; first set at `P2` by the agent)
- **Created at:** `2026-12-16`
- **Updated at:** `2026-12-18` (slice 4: Admin UI and closing docs)
- **Last reviewed at:** `2026-12-16`
- **Component tags:** `auth-api`, `integration-api`, `core`, `mobile`, `sdk` (TypeScript),
  `demo-login`, `admin-ui`, `docs`, `security`
- **Lane:** program (new contract on the pull, a signed eligibility fact, an integration setting
  and a mobile scan step; not hygiene)
- **Captured by:** Marc
- **GitHub issue:** #1892
- **Brief:** [`TB-2026-12-17-qr-sign-in-fluid-path`](../TB-2026-12-17-qr-sign-in-fluid-path.md)

## Intent

On the login screen of an integrating application, show a QR code next to the challenge code. The
person scans it with the Ezkey app instead of typing the code, then approves. For a consumer
integration that opts in, and only from a browser the application already knows for that person,
the scan itself can approve when no phone confirmation is required. The user must be able
to predict this before aiming the camera.

The QR saves typing. It cannot show whether the screen belongs to the intended site.
The #1906 device walk revises L5 and the R5 bounds. See the
[implementation guide](../../../../docs/QR_SIGN_IN.md) for what is enforced today.

## Problem and value

- **Problem:** the code-selected pull ([ADR-0021](../../architecture-decisions.md#adr-0021--the-challenge-code-selects-the-attempt-attempts-coexist))
  asks the person to read a code and type it on the phone. That is fine for an operator and a small
  barrier for ordinary people. A potential adopter building a small family dashboard expected
  "point the phone at the screen and you are in", and was surprised that no notification is pushed
  (no push is deliberate: ADR-0002, [design principle §18](../../design-principles.md)).
- **Expected value:** a sign-in that ordinary people complete in one gesture, in line with an
  established pattern (QR sign-in in widely used consumer apps), while keeping Ezkey's model: the
  person goes to the request, nothing is pushed, the device key signs every approval.

## Origin

- [#1642](https://github.com/mgagp/ezkey/issues/1642) § 6.4 proposed a high-entropy QR bound to
  the screen as **hardening** for the Global Admin. ADR-0021 rejected it: selection by code already
  removes blind substitution, and the QR does not stop real-time proxy phishing.
- 2026-12-16 (Marc, adopter signal): the QR comes back as **fluidity** for consumer integrations.
  This proposal leaves the accepted ADR and shipped behavior unchanged. The future brief must
  amend ADR-0021 (preferred if the selector model stays the same) or supersede it with a new ADR.

## How it works (sketch)

1. The integrating application starts an attempt for the username, as today (the application may
   remember the username in the browser; that is its own business). It shows the code and a QR.
2. The person scans the QR in the Ezkey app. The app pulls with the selector from the QR inside the
   device-signed data, exactly where the typed code goes today. The typed code stays available.
3. The integration-signed pending response carries one more fact: whether this attempt is eligible
   for auto-accept (lock L3).
4. The app shows the usual card with Approve and Deny, or approves at once when the three
   conditions of L3 hold.

## Threat reasoning (the case the frame answers)

**QR login hijacking (QRLjacking).** An attacker opens the real login page in their own browser,
relays the real QR to a look-alike page, and the victim scans it with their real phone. The device
signature is valid, and the session goes to the browser that created the attempt: the attacker's.
The device signature authenticates the approval. It cannot identify the screen or prove proximity.

What the attacker gains is **one session**, bounded by its lifetime and revocable: not the factor,
nothing on other integrations. A later sign-in needs a new lure, which R5 makes easier (see below). The same relay works today with the typed code;
this is the "real-time proxy" residual already named by ADR-0021.

**What browser recognition buys.** With an honest integration, an unrecognized browser
still requires the card. The user's approval can establish recognition for that exact
account even in a relay. A later attempt may then skip the card (R5). This is a reason to
offer revocation and explain what a scan can do, not a basis for comparing phishing rates.

## Decision frame

Decided with Marc on 2026-12-16. The implementing agent works inside this frame without asking,
names each delegated decision in its PR, and stops only on a stop condition.

### Owner locks

Only the owner changes these.

| # | Lock |
|---|------|
| L1 | The QR is a **selector** in the ADR-0021 model: screen to phone, started by the person, no push. The typed code stays available on every QR screen (no camera, login opened on the phone itself, accessibility). |
| L2 | The username stays. Remembering it in the browser is the integrating application's choice. |
| L3 | A recognized browser for this account, service opt-in and per-enrollment phone opt-in are all necessary to skip the card. The Auth API signs eligibility. Any required device confirmation still applies. |
| L4 | Never auto-accept for Global Admin or Tenant Admin sign-in. A high-risk integration simply leaves it off. |
| L5 | Describe faster entry, the possibility of immediate approval and the residual risks of relayed QR codes and remembered browsers. Make no claim of equal phishing exposure, phishing resistance, proximity or origin binding (#1906). |

### Accepted risks

Each lands in `docs/SECURITY_POSTURE.md` when the feature ships.

- **R1. Real-time phishing on the explicit path.** An attacker can relay a QR or typed
  code. Approving the request can give that browser a session. The device key stays on
  the phone.
- **R2. The integration asserts "known browser".** Ezkey already trusts the integration: it creates
  the attempt and receives the outcome. An integration that always answers "known" brings
  QRLjacking back onto auto-accept. Mitigation: the TypeScript SDK implements the known-browser
  check correctly by default, and the integration guide states the duty. The rest is the
  integrator's responsibility.
- **R3. Someone holds both the known computer and the unlocked phone.** Treated as the person (a
  shared household computer). Local unlock of the app follows the current mobile posture
  ([`I-2026-0001`](I-2026-0001-mobile-respond-local-auth-per-enrollment.md) stays separate).
- **R4. A known-browser cookie stolen by malware.** Outside the model: malware on that computer
  already exposes the session itself.

- **R5. A browser that gained one session may be remembered**, including after a relay or
  use of a borrowed computer. Accepted with limits on 2026-12-17. A repeat lure may need
  only a scan. Require a 30-day idle and 90-day absolute limit, a visible result and
  opt-out, and account-wide revocation that also blocks late completions. See the
  [brief](../TB-2026-12-17-qr-sign-in-fluid-path.md) under Owner decisions.

### Not risks (and why)

- **Inverse attack** (the attacker scans the victim's on-screen QR with their own phone): the
  attempt belongs to the victim's enrollment (L2), and the attacker's phone has no enrollment for
  that username, so its pull answers `204`.
- **A photographed QR:** approving still needs the enrolled device key.
- **Guessing the selector:** the QR carries a high-entropy random value.

### Delegated decisions

The implementing agent decides these with the compass and names each one in the PR.

| Detail | Settled by |
|--------|------------|
| QR content: a high-entropy random selector, its encoding, how the app finds the enrollment for that integration; inside the device-signed data like the code | §15, ADR-0021 |
| QR lifetime: the attempt's existing TTL, no new timer | §14 |
| Known browser: a cookie of the integrating site, with a helper in the TypeScript SDK. Its properties are fixed, not delegated: `HttpOnly`, `Secure`, host-only (no `Domain`), `SameSite=Lax` or `Strict`, and bound server-side to the username it was set for | §7, §4 (the integration's trust boundary), §12 |
| Mobile scan step, copy, and the integration name shown on the card | 3-second rule, [`operator-alignment-guide.md`](../../operator-alignment-guide.md) |
| Admin UI setting: the Tenant Admin controls integration eligibility. On the enrollment, the brief may choose read-only status or also let the Tenant Admin turn auto-accept off. Only the person can turn it on in the app. Admin enablement would bend L3 and must go back to Marc. | L3, Global vs Tenant split (`AGENTS.md`) |
| `bruno/`, generated specs, SDKs, canonical docs (`ENDPOINT.md`, `AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md`, mobile state machine) | Contract rules in `AGENTS.md` |
| First consumer: `ezkey-demo-login` ([`I-2026-11-21`](I-2026-11-21-demo-login-reference-integration.md)) | Dogfood, §15 |
| Fail-closed for auto-accept (any missing condition means the explicit path); fail-open for the known-browser signal (its absence never blocks a sign-in) | §17 |
| Initial priority `P2` | Lower tier when unsure (`issue-priority.md`). Promoted to P1 by Marc on 2026-12-17 (#1892) |

### Stop and return to the owner if

- a security gap appears beyond R1 to R4;
- a lock would have to bend;
- a public claim stronger than L5 would be needed;
- a new dependency or a contract outside this frame is needed (the barcode scanner is already in
  the app: `react-native-vision-camera-barcode-scanner`).

### Deferred opportunities

Not in the first slice ([design principle §14](../../design-principles.md)); named so they are not
lost.

- **Network co-location** as a second observation: the Auth API compares the browser's public IP
  (sent by the integration at create) with the phone's at pull. Cost: a contract field, personal
  data (Loi 25), false negatives on cellular data and false matches behind carrier-grade NAT.
- **A non-extractable WebCrypto key** in the browser, so Ezkey verifies the known browser itself
  instead of trusting the integration (R2). Worth it only if R2 shows up in real use.
- **QR + Approve in the Admin UI** (never auto-accept, L4).
- **Audit by observation:** an alert when an enrollment pulls from a country or network operator
  (ASN) never seen before, without blocking.

## Scope

- **In scope:** QR on the integration login screen (SDK and `ezkey-demo-login`), scan step in the
  mobile app and the Demo Device equivalent, signed auto-accept eligibility, integration and
  enrollment opt-ins, docs and security posture.
- **Out of scope:** Admin UI sign-in (deferred opportunity), push or WebSocket delivery (ADR-0002),
  username-less sign-in (L2), origin binding or proximity proofs, the PAM and Jenkins connectors.

## Promotion notes

Promoted to the [brief](../TB-2026-12-17-qr-sign-in-fluid-path.md) after critical review.
The device walk in #1906 updated the decision trace, including F4, L5 and R5.
At that first review, test the [soft cut-off](../../../methodology/README.md#autonomy-within-a-frame)
against the findings marked for follow-up (#1877). Did any warrant reopening the frame? Bring
any missed stop condition to Marc, even if the finding was tagged `none`.

## Links

- [ADR-0021](../../architecture-decisions.md#adr-0021--the-challenge-code-selects-the-attempt-attempts-coexist)
  and [`TB-2026-12-02-code-selected-pull-and-coexistence`](../TB-2026-12-02-code-selected-pull-and-coexistence.md)
- [#1642](https://github.com/mgagp/ezkey/issues/1642) § 6.4 (the hardening QR), program
  [#1646](https://github.com/mgagp/ezkey/issues/1646)
- [`mobile-certificate-pinning-design-pack.md`](../../mobile-certificate-pinning-design-pack.md)
  (the pattern only)
- [`docs/AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md`](../../../../docs/AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md)
- Methodology: [§ Autonomy within a frame](../../../methodology/README.md#autonomy-within-a-frame)
