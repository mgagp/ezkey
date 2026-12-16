# Backlog Idea — `I-YYYY-MM-DD-<slug>` `<title>`

## Metadata

- **ID:** `I-YYYY-MM-DD-<slug>`
- **Status:** `captured` / `triaged` / `incubating` / `ready` / `active` / `done` / `parked` / `archived` / `dropped`
- **Priority:** `P0` / `P1` / `P2` / `P3`
- **Created at:** `YYYY-MM-DD`
- **Updated at:** `YYYY-MM-DD`
- **Last reviewed at:** `YYYY-MM-DD`
- **Component tags:** `<component>, ...` _(optional)_ — a small, stable vocabulary matching real ownership boundaries
- **Captured by:** `<name or initials of the human contributor>`
- **GitHub issue:** `#NNN` _(optional)_

## Intent

One short paragraph describing the expected product outcome.

> Example: Allow Tenant Admins to rotate an integration API key without leaving the Admin UI,
> while preserving one-time secret display and audit visibility.

## Problem and value

- **Problem:**
- **Expected value:**

> Example:
>
> **Problem:** API key lifecycle work is split between backend capability and incomplete operator
> flow visibility.
>
> **Expected value:** reduce operator error and make key rotation operationally safe.

## Scope

- **In scope:**
- **Out of scope:**

## Key assumptions

- assumption 1
- assumption 2

## Risks and exceptions

- risk or exception path _(open risks; once the owner accepts one, move it to the decision frame)_

## Decision frame

_Fill in before design starts; omit while the idea is only `captured` and its direction is open.
See the methodology § Autonomy within a frame._

### Owner locks

| # | Lock |
|---|------|
| L1 | strategic choice only the owner changes |

### Accepted risks

- **R1.** risk — context, and why it is accepted

### Delegated decisions

| Detail | Settled by |
|--------|------------|
| detail the implementing agent decides | the compass rule that settles it |

### Stop and return to the owner if

- a security gap appears beyond the accepted risks;
- a lock would have to bend;
- a public claim stronger than the frame's would be needed;
- a new dependency or contract outside the frame is needed.

### Deferred opportunities

- opportunity — why it waits

## Promotion notes

Conditions to move this idea to `ready` and create a tracer bullet.

> Example: Ready once actor scope, one-time secret display policy, and minimum validation slice are
> explicit.

## Automation follow-up (optional)

_Omit this section unless a future skill or lightweight check is worth recording._

- **Candidate:** _(skill or check name)_
- **Trigger:** _(when it becomes worth building — e.g. after manual artifact covers full scope)_

## Links

- Related vision notes
- Related features and milestones
- Related component docs
- GitHub branch: `feature/<NNN>-<i-artifact-id-lowercase>` _(optional; set when implementation starts)_
