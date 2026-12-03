# Backlog Idea — `I-2026-12-02-third-party-approval` Approval by a third party, and what-you-see-is-what-you-sign

## Metadata

- **ID:** `I-2026-12-02-third-party-approval`
- **Status:** `parked`
- **Priority:** `P3`
- **Created at:** `2026-12-02`
- **Updated at:** `2026-12-02`
- **Last reviewed at:** `2026-12-02`
- **Parked at:** `2026-12-02`
- **Component tags:** `auth-api`, `mobile`, `integration-api`, `docs`, `security`
- **Lane:** `D`
- **Captured by:** Marc
- **GitHub issue:** `#1646` (program that retires contextual authentication, phase 3: `#1650`)

## Intent

Record what Ezkey deliberately does not support, so it does not come back without a real use case:

- approval of an action by someone who did not start it;
- the contextual-authentication fields (`contextTitle`, `contextMessage`) that were built with it in
  mind.

## Problem and value

- **Problem:** Contextual authentication let an integration attach a description ("Authorize
  payment of $5,000 to Suppliers Ltd.") that the phone displayed before approval. Its example use
  cases mixed two situations without saying who initiates:
  - the initiator approving their own action, where the description repeats what their screen
    already shows;
  - a third party (a manager, a payment releaser) approving someone else's request, who is not
    looking at the initiating screen.

  Months later, no lived use case had appeared, and the fields added surface to the signed protocol
  (two payload slots, Unicode normalisation, edge schema, mobile UI, SDKs, docs, a didactic
  template) while the APIs were still being stabilised. The owner names this an escalation of
  commitment.
- **Why it is retired:** ADR-0021 makes the challenge code the binding between the person and the
  attempt, and design principle §18 states the invariant "the person who initiates approves, in the
  same breath". A third-party approver has no code to read, so the mode would bypass the binding.
  For the initiator, the context duplicates their own screen without a trust reason.

## What a return would require

1. **A written, lived use case**, from a real adopter, that says who initiates and who approves.
2. **Its own interaction design:**
   - how the approver learns that a request waits (the pull model has no push, ADR-0002);
   - what binds the approver to the request (the signed description itself, not a code);
   - how a forged or misleading description is prevented, given that the requester is
     authenticated by an API key.
3. **Its own threat model**, distinct from sign-in.
4. **One honest case where context is not a duplicate: what-you-see-is-what-you-sign.** If the
   initiator's browser is compromised, the phone shows the real transaction, signed by the
   integration ("dynamic linking"). Ezkey targets SME sign-in, not payments, and claims no such
   property today.

## Scope

- **In scope (on resume):** the design above, as a new mode, never as a flag on a sign-in attempt.
- **Out of scope:** reintroducing optional context fields on sign-in attempts.

## Parked (2026-12-02)

**Decision:** contextual authentication is removed in #1650. This idea stays parked.

**Resume trigger:** a real adopter with the use case written down. No scheduled review.

## Links

- [ADR-0021](../../architecture-decisions.md#adr-0021--the-challenge-code-selects-the-attempt-attempts-coexist)
- [`design-principles.md`](../../design-principles.md) §18
- GitHub: [#1646](https://github.com/mgagp/ezkey/issues/1646), [#1650](https://github.com/mgagp/ezkey/issues/1650)
