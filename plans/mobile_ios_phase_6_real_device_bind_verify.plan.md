---
name: mobile-ios-phase-6-real-device-bind-verify
overview: Move early to a physical iPhone once the crypto base exists, and validate the first real device path for Secure Enclave-adjacent behavior, QR scanning, bind, and verify.
todos:
  - id: prepare-real-device-test-brief
    content: Define the exact real-device objectives, setup, and success criteria before test execution.
    status: pending
  - id: validate-camera-and-qr
    content: Validate live camera access and QR scanning on a physical iPhone.
    status: pending
  - id: validate-bind-verify-path
    content: Execute the first real bind and verify flow with the iPhone app against the Ezkey backend.
    status: completed
  - id: capture-gap-list
    content: Document any hardware-only gaps, failures, or trust-boundary clarifications discovered during real-device execution.
    status: pending
isProject: false
retrofitted_by: R-2026-0003
retrofitted_at: 2026-05-24
---

# Mobile iOS Phase 6 - Real Device Bind and Verify

## Goal
Use a real iPhone as soon as the native crypto base is credible, so the team does not postpone hardware truth until too late.

## Why this timing matters
This is the earliest phase where the cost of real-device validation is justified by the value of the answers it provides.

## In scope
- Physical iPhone setup and execution brief.
- Camera and QR validation on real hardware.
- Real `bind` and `verify` flow execution.
- Observed behavior relevant to Secure Enclave, storage tier, and enrollment correctness.

## Out of scope
- Full authentication parity.
- Release hardening.
- Broad multi-device QA.

## Deliverables
- A concise real-device test brief.
- First real iPhone execution result for `bind` and `verify`.
- A gap log separating fix-now issues from acceptable later-phase work.

## Result (2026-12-12)

1 external tester installed TestFlight `0.2.0 (202612110152)` and completed a real enrollment on a
physical iPhone against the community instance (ezkey.online) via its Demo Login integration.
Community-instance audit log the same day, Demo Login: attempt 367 ACCEPTED at 13:03 ET, attempt
368 REJECTED at 13:05 ET, attempt 369 ACCEPTED at 13:06 ET. Verified by the owner as global admin.
Tester feedback is still pending. Not recorded on that walk: camera and QR, Secure Enclave tier
`STRONG`, the real Face ID or passcode prompt, reinstall purge, and cover during a screen
recording. Living status: [`ezkey_mobile/docs/IOS_ANDROID_PARITY.md`](../ezkey_mobile/docs/IOS_ANDROID_PARITY.md).

## Exit gate
Phase 6 is complete when the team has either:
- a successful real iPhone `bind` and `verify` flow, or
- a precise, bounded blocker list with evidence and the next corrective action.

## Main risks
- Waiting too long to validate hardware-specific behavior.
- Treating a one-off successful manual run as sufficient confidence.
- Discovering late that simulator assumptions were too optimistic.

## Replan trigger
Replan immediately after this phase if the real-device findings materially change camera strategy, key-storage reporting, or enrollment flow assumptions.
