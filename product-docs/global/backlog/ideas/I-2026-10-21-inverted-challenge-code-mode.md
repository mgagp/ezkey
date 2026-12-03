# Backlog Idea — `I-2026-10-21-inverted-challenge-code-mode` Inverted challenge-code mode (mobile shows, integration enters)

## Metadata

- **ID:** `I-2026-10-21-inverted-challenge-code-mode`
- **Status:** `archived`
- **Priority:** `P3`
- **Created at:** `2026-10-21`
- **Updated at:** `2026-12-02`
- **Last reviewed at:** `2026-12-02`
- **Parked at:** `2026-10-21`
- **Archived at:** `2026-12-02`
- **Superseded by:** [ADR-0021](../../architecture-decisions.md#adr-0021--the-challenge-code-selects-the-attempt-attempts-coexist) (#1646)
- **Component tags:** `auth-api`, `mobile`, `integration-api`, `docs`, `security`
- **Lane:** `A`
- **Captured by:** Marc
- **GitHub issue:** `#960`

## Archived (2026-12-02)

ADR-0021 makes the code the binding between the person and the attempt: the code read on the
initiating screen and typed on the phone selects the attempt. Codes now travel in **one direction
only**. An inverted mode would add the opposite direction, which confuses the person ("which code
goes where?"), and it would remove the device-signed decision this note already flagged. The same
reasoning rejected the presence-code idea for admin admission under flooding (#1605). The text
below is kept as the historical record.

## Intent

Optionally offer an **inverted** challenge-code UX where the **mobile app shows** a 4–6 digit code
and the user types it into the **integrating app**, with no explicit approve/deny on the device —
as an **additive** mode only, never replacing the current default.

## Problem and value

- **Problem:** Some MFA products invert the flow (app shows a code; the login screen collects it).
  Evaluators may ask whether Ezkey should match that shape.
- **Expected value (if ever built):** Meet a concrete adopter need without weakening the default
  direction that counters MFA fatigue and keeps a device-signed approve/deny decision.

## Settled context (do not re-litigate without new signal)

Recorded in
[`docs/SECURITY_POSTURE.md` § Challenge-code direction (Decision #960)](../../../../docs/SECURITY_POSTURE.md#challenge-code-direction-decision-960)
(Christophe) and issue [#960](https://github.com/mgagp/ezkey/issues/960):

- **When a challenge is required:** Integration API `challengeRequested` and/or enrollment
  `authAttemptChallengeRequired` (PAM host conf defaults to `challenge_requested=true` per #995).
- **Default stays:** integrating app shows a two-digit code; user enters it on mobile, then
  approves or denies.
- **Why:** same principle as CISA number matching (enter numbers from the login screen into the
  app). Honest entropy is 1-in-100; the code counters reflex approval, not brute force.
- **Ezkey-specific:** approve/deny is signed by the device key; inverted mode turns the proof into
  a human-copied code with no device signature bound to the decision, and loses explicit deny as a
  compromise signal.
- **Limit unchanged:** neither direction resists real-time proxy phishing; not
  WebAuthn/FIDO2/passkey-equivalent.

## Scope

- **In scope (on resume):** design and implement inverted mode as an **opt-in additive** path;
  document honest weaker properties (push-delivered OTP, easily relayed by a phishing site).
- **Out of scope (default):** replacing or demoting the current integration-shows / mobile-enters
  default; claiming phishing resistance for either mode.

## Parked (2026-10-21)

**Decision:** Keep the current direction. Park inverted mode until a resume trigger fires. No
`TB-*` and no protocol change until then.

**Resume trigger:**

- A **real adopter need** for the inverted UX.
- **Not before** the platform is stabilized and proven.

**Next review:** on resume trigger only (no scheduled revisit).

## Links

- Decision record:
  [`docs/SECURITY_POSTURE.md` § Challenge-code direction (Decision #960)](../../../../docs/SECURITY_POSTURE.md#challenge-code-direction-decision-960)
- GitHub: [#960](https://github.com/mgagp/ezkey/issues/960)
- Related (challenge lifecycle, not UX direction):
  [`I-2026-07-07-auth-attempt-challenge-protection`](I-2026-07-07-auth-attempt-challenge-protection.md)
