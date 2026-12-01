# Issue priority: three tiers toward the first credible release

Canonical rule for the `priority:*` label on GitHub issues (and the `Priority` field of `I-*` /
`V-*` notes). Decided by Marc on 2026-11-29. Agents apply it when they open, promote or re-triage an
issue; they do not wait to be asked again.

## The tiers

| Label | Meaning | Test |
|---|---|---|
| `priority:p1` | **Release-credible.** Completes Ezkey in its *current* product intent and converges on a release: the community instance, the published artifacts (tagged release, images, SDKs that pass validation, mobile store builds), the assurance effort (OpenSSF badge and Scorecard, signing, SBOM, declared practices), automated vulnerability and dependency updates, and bugs or security gaps in what already ships. | Would an adopter or an auditor reasonably expect this in a first tagged release of what Ezkey already claims to be? |
| `priority:p2` | **Architecture complement, exploratory.** Validates or completes the existing architecture without changing what the product claims. First in line once P1 converges: the inbound directory connector (Active Directory or a similar source, the first connector that calls *into* Ezkey, mirror of the outbound email connector). Also HA and scale hardening and test tooling that raises agent autonomy. | Does it prove or extend a mechanism the architecture already has, with no new product promise? |
| `priority:p3` | **Experimental or later evolution.** Labs (PAM, Jenkins, other integration labs), extra channels with no adopter asking (SMS), new SDK languages, self-service device transfer, comfort and polish features, studies. | Everything else. |

`priority:p0` was retired on 2026-11-29: a release blocker is a P1 in the release milestone.

## Mechanism

- **The label is the source of truth.** Agents read and write labels through the REST API;
  GitHub Project fields need GraphQL, which some agent sessions cannot use. No separate
  "Priority" field in the Project.
- **Milestone:** every open P1 issue belongs to the release milestone `v0.2.0` (the first
  product version, see [`VERSIONING_AND_DEPLOY_TRACEABILITY.md`](../../../docs/VERSIONING_AND_DEPLOY_TRACEABILITY.md)).
  The milestone progress bar is the "how far from release" signal.
- **Project board:** the board view is filtered on `label:priority:p1`; its Status column
  (Backlog, Todo, In progress, Done) is Marc's working order. Agents do not depend on it.
- **Parallel work:** see *Hosts and waves* below.

## Hosts and waves

Decided by Marc on 2026-11-29: work runs on three hosts, and a label says what an issue **needs**,
not who does it.

| Label | Host | Needs |
|---|---|---|
| `host:mac` | the Mac | Xcode, iOS simulator, Android emulator or Pixel (Maestro), PAM on macOS |
| `host:local` | Rootbeer | the fixed-port stack, ngrok, a local secret (for example the Cloudflare audit token), or the real community instance |
| *(none)* | cloud agent | the default: Java, docs, CI, bugs with tests, anything a fresh container can build and test |

- Only open P1 issues carry a `host:*` label; it changes only when the issue changes.
- A host's queue is a filter, for example `milestone:v0.2.0 label:host:mac`.
- **Wave:** one tracking issue titled `P1 wave N` lists 3 to 6 P1 issues, the host for each, and
  the pairs that must run one after the other (same component or same contract). Two items of a
  wave never change the same contract. Marc decides when a wave starts; it closes when its items
  are merged or moved out.
- **Indicators:** open and closed counts per `host:*` label in the milestone, and closed waves. No
  dashboard to maintain.

## Ideas, visions and issues

Hybrid model, decided by Marc on 2026-11-30: an issue is a work commitment; the `I-*` file stays
the memory.

1. An idea gets a GitHub issue when it is P1, or P2 and next in line. P3 and parked ideas stay in
   the corpus; [`index.md`](index.md) is their parking place.
2. The issue links to the `I-*` file and carries only the next slice and its done criterion; it
   does not copy the design.
3. One priority: once an issue exists, the idea's `Priority` line says "see #NNN" and the issue
   label is the source of truth. The idea carries `- **GitHub issue:** #NNN`.
4. The PR that closes the issue moves the idea to `done` in the same change.
5. A `V-*` never gets its own issue: its locks reach issues through ideas. A delivered vision moves
   to `promoted` and leaves the backlog.

The first pass (2026-11-30, #1585) re-triaged every live `I-*` and `V-*` and opened #1580–#1584.

## Rules for agents

1. Every new issue gets one `priority:*` label from this table (the `github-issue` skill enforces
   the five label groups). When unsure between two tiers, take the lower one and say why in the
   issue; Marc promotes.
2. Do not start P2 or P3 work while P1 items are `status:ready`, unless Marc asks for it.
3. A P3 lab issue can stay open as a parking place; it does not need a milestone.
4. Re-triage only when the product intent changes (a new `V-*` lock, an adopter request); record
   the move in the issue with one line and the reason.
