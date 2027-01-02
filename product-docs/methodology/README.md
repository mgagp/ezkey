# Ezkey Methodology

## Ablation note (2026-08)

This pack was condensed from roughly 10,000 lines (21 workflow documents, 32 dated decisions, 14
skills, a rich HTML view) to this single document, following the same ablation principle Anthropic
engineer Boris Cherny describes for system prompts: delete, then watch what a cold agent actually
needs. Everything that was ceremony compensating for weaker models is gone. What is left is the
three things IDE/agent Plan mode does not carry on its own. Git history is the archive — nothing
was moved to an `archive/` folder. See [`release-notes/`](release-notes/) for the version record.

## Where it comes from

This methodology grew inside Ezkey, a solo, AI-first lab project: one maintainer who sets intent
and decides, several coding agents working in parallel, and a repository that serves as the only
shared memory. It is sized for that setting. A team with its own rituals and reviewers can take
what helps and leave the rest.

## Posture: Plan mode first

Use IDE/agent **Plan mode** for research, challenging assumptions, and comparing alternatives.
That capability improves with every model release, funded and refined at a scale no single project
can match. This methodology is not a competing workflow — it exists only to carry what a Plan mode
session, by design, does not: continuity across sessions and months.

### The two-stage plan hardening pattern (fresh-session review)

When a task involves high operational risk (security boundaries, session management, database
migrations on partitioned tables, or cross-component contracts) or is targeted for fully
autonomous execution by a cold agent, single-session planning often suffers from author bias and
accumulated conversational drift.

In these situations, apply a two-stage hardening pattern:

1. **Stage 1 (Scaffold):** Draft the initial direction and plan in a standard Plan mode session.
2. **Stage 2 (Fresh-session review & hardening):** Stage 2 is tooled by the keyword
   **`critical-review`** (aliases: adversarial review, revue critique, plan hardening) — see
   [critical-review hygiene canon](https://github.com/mgagp/ezkey/blob/main/product-docs/global/hygiene/critical-review/README.md)
   and
   [critical-review skill](https://github.com/mgagp/ezkey/blob/main/.claude/skills/critical-review/SKILL.md)
   (source-project paths; not part of the published methodology pack).
   Open a **fresh** read-only cloud-agent session on a **forced different model family** from the
   author's (mandatory) and submit the draft using
   [`../templates/critical-review.prompt.md`](../templates/critical-review.prompt.md). The
   autonomous-execution hardening angle remains
   [`../templates/cold-agent-plan-review.prompt.md`](../templates/cold-agent-plan-review.prompt.md)
   (included by reference). Required before gate for **P0/P1 visions** and **G1 briefs**.
   - **Evaluate product intent:** Verify the plan solves the root problem rather than patching
     symptoms or leaving default paths unprotected.
   - **Expose edge cases & eliminate non-dits:** Specify exact database migrations, atomic CAS
     queries, DTO constraints, and strict tooling rules (e.g. no manual spec edits).
   - **Construct the proof ladder & collateral invariance:** RED baseline reproduction,
     positive/negative automated tests, collateral invariance proof (verifying that rejections,
     collisions, or attacks leave legitimate state unharmed), and live clean-start stack
     verification.
   - **HITL gate:** Require a concise diagnostic summary and human alignment before amending the
     plan file.
3. **Stage 3 (Cold execution):** Pass the hardened plan to a fresh agent, which can then execute
   start-to-finish autonomously with deterministic acceptance criteria.

## The three things this methodology carries

### 1. Documentary levels

Four artifact types, each with its own lifecycle:

| Prefix | Artifact | Status vocabulary |
| --- | --- | --- |
| `V-*` | Vision note — directional product orientation | `draft` → `under-review` → `promoted` / `archived` |
| `I-*` | Backlog idea — a concrete idea not yet execution-ready | `captured` → `triaged` → `incubating` → `ready` → `active` → `done` / `parked` / `archived` / `dropped` |
| `TB-*` | Tracer bullet — a bounded, execution-ready vertical slice | `draft` → `under-review` → `promoted` / `archived` |
| `ADR-*` | Architecture or design decision | `proposed` / `accepted` / `superseded-by-<ADR-id>` / `deprecated` |

**Identifiers:** `<Prefix>-YYYY-MM-DD-<slug>.md`. The date avoids collisions across parallel work;
the slug keeps the subject discoverable. No counter or index file to consult before creating one.
Counter-style IDs already in the tree (`V-2026-0001…`, `I-2026-0001…`, `TB-2026-0001…`) are
**legacy** — keep and link them; do not mint new counter IDs.

**Priority (when it matters):** `P0` critical blocker · `P1` most pressing / foundational · `P2`
standard · `P3` comfort, safe to defer.

**Choose the lightest artifact that protects the decision:**

| Situation | Artifact |
| --- | --- |
| Small local change, clear intent | None — fix and validate directly |
| New idea, unclear value or scope | `I-*` |
| Directional or product-wide question | `V-*` |
| Execution-ready, non-trivial slice | `TB-*` |
| A design choice with real trade-offs | `ADR-*`, next to the code it governs |

A `V-*` is not itself the final decision — when the direction is settled, canonize the substance
in the durable doc it belongs to (roadmap, design principles, an `ADR-*`) and move the vision note
to `promoted`. A `TB-*` follows the same pattern for execution learnings.

**Decisions made in discussion.** Chat, team, and bot-mandate decisions follow the same lightest-
artifact rule: fold them into the owning durable doc (intention, behavior doc, `CONFIGURATION`,
`AGENTS.md`, or a canon README) in the same PR whenever they change behavior, a contract, a
constraint, or how we work — one line plus reason and issue reference. Do not invent a decision
log or copy mandates into the repo; the PR is the vehicle. See root `AGENTS.md` § *Working
conventions*.

When an artifact is archived because its substance moved into a successor rather than being
dropped, record it both ways: `Superseded by: <id>` on the old one, `Supersedes: <id>` on the new
one.

### 2. Bidirectional discoverability

Every artifact carries enough metadata that a cold agent — no memory of the prior session — can
resume from the corpus alone:

- **ID, status, created/updated dates.**
- **Captured by:** the human who originated the idea, not the agent that wrote the file.
- **Links**, both directions: an `I-*` points forward to the `TB-*` it produced and back to the
  `V-*` it came from, if any; code comments and commit messages may cite the artifact ID they
  implement.

This is the property Plan mode does not have by default: a session started cold has no way to know
what a session three months ago decided, unless the corpus carries it.

### 3. The values compass

Not rules to apply mechanically — a compass for when no precise rule applies:

- **Proportional rigor.** Use the lightest process that still protects the quality of the decision.
  Ask: *what concrete risk does this extra artifact or gate reduce?*
- **Simplicity and pragmatism (80/20).** Target roughly 80% of the value with 20% of the
  complexity.
- **Essential vs. accidental complexity.** Essential complexity is fine when the problem genuinely
  requires it. An abstraction or process layer that does not materially improve the outcome does
  not belong.
- **One canonical place per concept.** Link to the source of truth; never silently duplicate it.
- **Fail-open vs. fail-closed at real boundaries.** When a control can fail, name whether the
  primary path *continues* (fail-open — keep the failure observable) or *stops* (fail-closed — when
  continuing would silently weaken a claimed guarantee). A one-line compass, not a ceremony for
  every call site.
- **Stay in the chosen stack.** Prefer the idioms developers already expect; a new dependency or
  framework needs explicit justification.

## Three rules worth keeping

The rest of the corpus is gone, but these three survived the ablation because real sessions kept
needing them and they were too easy to miss buried on page four of a workflow document.

### Hygiene vs. program

An invitation to "close this methodologically" is not, by itself, permission to create `I-*` or
`TB-*` artifacts. Classify first:

- **Hygiene** — a known recipe, one bounded change, no new contract with consumers: a commit or PR
  plus a targeted doc touch (`AGENTS.md`, a module README) is enough. No new artifact.
- **Program** — multi-step, a new contract, cross-module coordination, or genuinely new
  uncertainty: `I-*` and/or `TB-*`, proportional to the program, not reflexively all of them.

If asked for full artifacts and the work is hygiene-shaped, say so and propose the lighter path
before proceeding.

### Ephemeral scaffold vs. retained plan

A Plan-mode working file is scaffolding by default. When its signal is fully captured in a
`V-*`/`I-*`/`TB-*`, do not copy it into the repository just to satisfy a traceability habit, and
never link a corpus document to a path outside the clone. Promote a plan file into the repository
only when it still carries option space, rejected alternatives, or execution notes the canon
should not flatten.

### Closed uncertainty stays closed

Once an uncertainty has been addressed and recorded, treat it as closed. Do not reopen it without a
genuinely new signal. Re-reading settled ground "for alignment" produces summary on summary, not
clarity — recognizing when something is already sufficient is a discipline worth applying to the
corpus itself, not only to code.

## Autonomy within a frame

Coding agents can now carry a feature from a settled idea to a reviewed pull request. The owner
keeps intent and strategy; the agent owns the consequences. Two things make that safe: a frame
written before design, and a soft cut-off that stops refinement where returns diminish.

- **The frame.** Before design starts, the `I-*` or `TB-*` carries a *Decision frame* with five
  blocks: **owner locks** (strategic choices only the owner changes), **accepted risks** (each with
  its context and justification), **delegated decisions** (each detail paired with the compass rule
  that settles it), **stop conditions**, and **deferred opportunities**. The templates carry the
  section. Add it to existing ideas and briefs when they next reach design. Revisit automation
  only if a brief is promoted without a frame (#1877).
- **Goal frame.** For a takeover, multi-step slice or issue-only task, agree four lines with the
  owner before editing: **objective**, **quality criteria**, **done** (including explicit owner
  approval to merge), **constraints** (scope, contract, worktree). Record them in the issue or
  existing PR. Reuse an agreed frame. For an issue alone, these four lines suffice.
- **Inside the frame, decide.** A detail or a mild ambiguity that the values compass settles
  reasonably is decided by the agent, not escalated. The agent names each such decision, with the
  rule that settled it, in the pull request description. Reading the compass is part of every
  mandate; the owner should not have to ask for it.
- **Stop and return to the owner** only when a security gap appears beyond the accepted risks, a
  lock would have to bend, a public claim stronger than the frame's would be needed, or a new
  dependency or contract outside the frame is needed.
- **Acts outside the repository stay the owner's.** Merging, uploading to an app store or a beta
  channel, and deploying to a shared or public instance are never delegated, however complete the
  frame. Autonomy ends at a ready pull request. A standing rule the owner wrote down in advance
  (for example routine dependency patches that merge on green checks, or the
  [agent-authored lane](https://github.com/mgagp/ezkey/blob/main/product-docs/global/hygiene/dependabot/README.md#agent-authored-lane)
  for light documentation and third-digit patches; inactive until workflow wiring lands, #2042)
  is the owner's decision, not a delegation.
  Reason: the owner wrote the exception in advance; uploads and deploys stay outside it.
- **Reviews.** An engineering review can be a cold agent: a fresh session of the same model family.
  Where a gate requires a different model family, the agent prepares the review request and hands
  it to the owner, who runs it in another family's tool unless none is available. The agent waits
  for that review; it neither skips it nor substitutes a same-family one.
- **Soft cut-off.** Check stop conditions first, including for adversarial findings. If any
  applies, stop and return to the owner even for a finding tagged `none`. Otherwise, when further
  refinement affects no lock, accepted risk or claim, record it in the follow-up issue without
  reopening the frame. This never changes severity, waives a required review or clears a blocker.
- **Follow-up issue.** When a delivery leaves anything behind, the agent opens one follow-up issue
  without being asked, links it from the pull request, and sorts its points under three headings:
  *settled with residual ambiguity*, *small points to challenge*, *opportunities*. Each point gives
  its context, an explanation and a preliminary opinion. Nothing left, no issue.

## GitHub issues (optional)

An optional visibility layer, not a second source of truth — the artifact above remains canonical.
When you open an issue, apply all five label groups (`lane:*`, `type:*`, `component:*`,
`priority:*`, `status:*`) at create time; in the source repository this is enforced by
`.claude/skills/github-issue/SKILL.md`. Link back to the `I-*`/`TB-*` in the issue body instead
of duplicating its content.

## Templates

Maintained under [`../templates/`](../templates/): `vision-note`, `backlog-idea`,
`tracer-bullet-brief`, `architecture-decision`, plus the `critical-review` and
`cold-agent-plan-review` prompt templates. Copy, fill in, delete sections that do not apply.

## Versioning

Independent SemVer in [`../methodology-version.properties`](../methodology-version.properties);
see [`release-notes/`](release-notes/) for published snapshots.
