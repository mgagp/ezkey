# Backlog Idea — `I-2026-11-29-self-service-device-transfer` Self-service transfer of enrollments to a new phone

## Metadata

- **ID:** `I-2026-11-29-self-service-device-transfer`
- **Status:** `captured`
- **Priority:** `P3` (see [`../issue-priority.md`](../issue-priority.md))
- **Created at:** `2026-11-29`
- **Component tags:** `mobile`, `auth-api`, `security`
- **Captured by:** Marc
- **GitHub issue:** none yet
- **Related:** [`I-2026-0010`](I-2026-0010-phone-to-phone-enrollment-transfer.md) is the same need with a grilled design pack (QR pairing, Auth API ceremony, old device wiped); start there when this idea comes back

## Intent

Let a person move their enrollments from an old phone to a new one from inside the mobile app,
securely and without an operator, instead of re-enrolling each integration.

## Why P3

An improvement on top of the current product intent, not needed for the first credible release.
The operator-driven path (revoke and re-enroll) stays the reference until then; whether that path
works with the same email is checked first in [#1575](https://github.com/mgagp/ezkey/issues/1575).

## Open questions (for later)

- Trust model: device keys never leave the secure hardware, so a transfer is a new bind
  authorised by the old device, not a key copy.
- What happens when the old phone is lost (falls back to the operator path).
