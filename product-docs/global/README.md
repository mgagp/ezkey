# Global Documentation Pack

This folder holds the product-wide living truth for Ezkey. It is the canonical entry point for product intent, roadmap, features, architecture, design principles, lifecycle, and traceability.

## Contents

| Document | Role |
|----------|------|
| [`product-intent.md`](product-intent.md) | Product purpose, positioning, audience, requirements, success criteria. |
| [`roadmap.md`](roadmap.md) | Major product steps and phase sequencing. |
| [`features-and-phases.md`](features-and-phases.md) | Feature catalog linked to phases, status, and ownership. |
| [`architecture-overview.md`](architecture-overview.md) | Architectural view, components, boundaries, patterns. |
| [`architecture-decisions.md`](architecture-decisions.md) | Global decision log (ADRs). |
| [`decisions/`](decisions/) | Supporting decision packs for proposed / contested ADRs (inventory + options). |
| [`design-principles.md`](design-principles.md) | Cross-product design principles. |
| [`normative-posture.md`](normative-posture.md) | Operational discipline as a quality, not a certification project. |
| [`lifecycle-model.md`](lifecycle-model.md) | Entity relationships and global lifecycle rules. |
| [`team-roles.md`](team-roles.md) | Verification functions and their Grokbot aliases; naming rule; owner decides merges, except the Dependabot fast lane and the [agent-authored lane](hygiene/dependabot/README.md#agent-authored-lane) (inactive until workflow wiring lands, #2042). |
| [`test-strategy.md`](test-strategy.md) | Global test strategy, taxonomy codes, QA Sphere nomenclature. |
| [`spec-test-traceability.md`](spec-test-traceability.md) | Global spec-test traceability matrix. |
| [`vision/`](vision/README.md) | Product orientation notes and evolving direction. |
| [`backlog/`](backlog/README.md) | Markdown-native backlog with temporal status lifecycle. |
| [`legacy-retrofit/`](legacy-retrofit/README.md) | Structured retrofit bridge from historical plans to canonical docs. |

## Reading Order

1. `product-intent.md`
2. `design-principles.md`
3. `roadmap.md`
4. `features-and-phases.md`
5. `architecture-overview.md`
6. `lifecycle-model.md`
7. `test-strategy.md`
8. `spec-test-traceability.md`
9. Relevant [component pack](../components/README.md).
10. `vision/README.md` and `backlog/README.md` when planning future work.

## Boundary With Component Packs

The global pack answers **what** and **why** at the product level. Component packs answer **how** each entry point implements that intent. Component-local architecture, flows, data model, mappings, and decisions live in the component packs; cross-reference them from here instead of duplicating the content.
