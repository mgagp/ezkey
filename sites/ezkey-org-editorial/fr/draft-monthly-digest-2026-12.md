---
status: draft
audience: "Developers and maintainers following the project's month-over-month activity and direction"
planned_slug_en: "monthly-digest-2026-12.html"
planned_slug_fr: "monthly-digest-2026-12.html"
planned_canonical_en: "https://ezkey.org/monthly-digest-2026-12.html"
planned_canonical_fr: "https://ezkey.org/fr/monthly-digest-2026-12.html"
---

<!-- ezkey-org:exclude-start
Stage: first draft, waiting for the maintainer's reading (recollection pass). No HTML yet.
Source window: America/Toronto [2026-12-01 00:00 EST, 2027-01-01 00:00 EST),
absolute instants 2026-12-01T05:00:00Z .. 2027-01-01T05:00:00Z.
Drafted 2026-12-31 around 17:00 ET, before the window closed. Refresh the commit list and the
open pull requests at the second pass.
git log --no-merges on main at 7ec66f39: 356 commits, 146 of them dependency bumps.
Product intentions: make sign-in start and end with the person who asked for it (code-selected
request, then QR); make Ezkey something you can download, verify and upgrade (first versions).
Still in motion: the one-generation window for phone apps, the Demo Device posture and the
post-quantum position are open pull requests. Move any that merges before the window closes.
Left out: login waits and the release-identity proof that landed on 1 December (told in the
November digest), the TOTP on-ramp idea (its issue keeps it out of public copy until built),
CI cache work, Dependabot and routine hygiene.
ezkey-org:exclude-end -->

<!-- Meta line: "Monthly digest · December 2026" -->
<!-- Eyebrow label: "December 2026 in review" -->

# First versions, and a sign-in that starts with you

December gave Ezkey its first numbered versions and tied every approval to the person who is signing in.

## In short

December served two intentions. The first was to make sure that the person who approves a sign-in is the one who just started it. The second was to turn a repository into versions that someone can download, verify and upgrade. Both were tested quickly: a serious flaw turned up right after the second version, and the fix became the third.

## Still in motion

The new QR format and enrollment rules meant that older phone apps had to be updated along with the server. A proposed rule would have the server support the previous generation of the app while people update. Two written positions are also under review: the phone simulator is a local demo tool, never a real authenticator, and post-quantum signatures remain lab exploration, paced by the technology available.

## Documentation & methodology

The founding documents now say plainly what Ezkey is: a solo, AI-first lab project, built for data sovereignty, with no formal audit and no customers to chase. The way of working with agents is written down too. The maintainer sets the intent and the limits, and the agent decides within them and shows its reasons.

## Admin UI

A revoked enrollment can now be replaced from its own record. Each integration has a switch for automatic sign-in, off by default.

## Mobile app

Instead of waiting for a request to appear, you type the code shown on the sign-in screen, or scan its QR code. On a browser the service already recognizes, a scan can approve at once, if both the service and the account holder allow it. A QR code can be relayed, so scan only a sign-in you just started. The iPhone app entered beta testing through TestFlight. The Android app now requires Android 17, a strict choice made while no adopter depends on older phones.

## Backend & API contracts

Encryption of stored secrets can no longer be turned off. Refused attempts to delete an enrollment, or to revoke your own, now leave an audit record. Long integrity reports run in the background, and every request has a time limit.

## The rest worth mentioning

Versions 0.2.0, 0.3.0 and 0.3.1 came out between 14 and 22 December, with signed provenance and, from 0.3.0, container images. Our own supervised review found that a small malformed request could exhaust the server's memory. The fix and a public advisory followed, and the community instance was upgraded the same day.

<!-- ezkey-org:exclude-start
Index excerpt — draft only; published into monthly-digest.html / RSS, NOT into the detail page HTML.
ezkey-org:exclude-end -->

## Index excerpt (draft only)

Ezkey's first numbered versions, sign-in by typed code or QR that starts with the person signing in, and a serious flaw found and fixed.

## Index excerpt FR (draft only)

Les premières versions numérotées d'Ezkey, une connexion par code ou QR qui part de la personne qui se connecte, et une faille sérieuse trouvée et corrigée.

## French reading copy (draft only)

# Premières versions, et une connexion qui part de vous

Décembre a donné à Ezkey ses premières versions numérotées et lié chaque approbation à la personne qui se connecte.

## En bref

Décembre a servi deux intentions. La première : s'assurer que la personne qui approuve une connexion est bien celle qui vient de la lancer. La seconde : passer d'un dépôt de code à des versions qu'on peut télécharger, vérifier et mettre à niveau. Les deux ont vite été mises à l'épreuve : une faille sérieuse est apparue juste après la deuxième version, et son correctif est devenu la troisième.

## Encore en cours

Le nouveau format de QR et les nouvelles règles d'enrôlement ont obligé à mettre à jour les anciennes apps mobiles en même temps que le serveur. Une règle proposée ferait accepter au serveur la génération précédente de l'app, le temps que chacun se mette à jour. Deux positions écrites sont aussi en relecture : le simulateur de téléphone est un outil de démonstration local, jamais un véritable authentificateur, et les signatures post-quantiques restent une exploration de labo, au rythme des technologies disponibles.

## Documentation & méthodologie

Les documents fondateurs disent maintenant clairement ce qu'est Ezkey : un projet de labo, solo et AI-first, conçu pour la souveraineté des données, sans audit formel et sans clientèle à courtiser. La façon de travailler avec les agents est aussi écrite. Le mainteneur fixe l'intention et les limites; l'agent décide à l'intérieur de celles-ci et montre ses raisons.

## Admin UI

Un enrôlement révoqué peut maintenant être remplacé à partir de sa propre fiche. Chaque intégration a un interrupteur pour la connexion automatique, désactivé par défaut.

## Application mobile

Plutôt que d'attendre qu'une demande apparaisse, on tape le code affiché à l'écran de connexion, ou on balaie son code QR. Sur un navigateur que le service reconnaît déjà, le balayage peut approuver aussitôt, si le service et le titulaire du compte le permettent. Un code QR peut être relayé : ne balayez que la connexion que vous venez de lancer. L'app iPhone est entrée en test bêta avec TestFlight. L'app Android exige maintenant Android 17, un choix strict fait pendant qu'aucun adoptant ne dépend de téléphones plus anciens.

## Backend & contrats d'API

Le chiffrement des secrets stockés ne peut plus être désactivé. Les tentatives refusées de supprimer un enrôlement, ou de révoquer le sien, laissent maintenant une trace d'audit. Les longs rapports d'intégrité s'exécutent en arrière-plan, et chaque requête a une limite de temps.

## Le reste, digne de mention

Les versions 0.2.0, 0.3.0 et 0.3.1 sont sorties entre le 14 et le 22 décembre, avec une provenance signée et, à partir de la 0.3.0, des images de conteneurs. Notre propre revue supervisée a trouvé qu'une petite requête malformée pouvait épuiser la mémoire du serveur. Le correctif et un avis public ont suivi, et l'instance communautaire a été mise à niveau le jour même.
