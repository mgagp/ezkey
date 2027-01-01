---
status: draft
audience: "Developers and maintainers following the project's month-over-month activity and direction"
planned_slug_en: "monthly-digest-2026-12.html"
planned_slug_fr: "monthly-digest-2026-12.html"
planned_canonical_en: "https://ezkey.org/monthly-digest-2026-12.html"
planned_canonical_fr: "https://ezkey.org/fr/monthly-digest-2026-12.html"
---

<!-- ezkey-org:exclude-start
Stage: approved for production by the maintainer on 2026-12-31, 17:53 ET. The maintainer's remarks (2026-12-31) are in: a signed year-end note as
preamble, outside the word cap, and the TestFlight milestone in Mobile app.
Source window: America/Toronto [2026-12-01 00:00 EST, 2027-01-01 00:00 EST),
absolute instants 2026-12-01T05:00:00Z .. 2027-01-01T05:00:00Z.
Drafted 2026-12-31 before the window closed. Rechecked at 25eb7b18, same day, and the open pull
requests again just before publication.
git log --no-merges on main at 25eb7b18: 358 commits, 146 of them dependency bumps.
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

# First versions, and sign-in by QR code

December gave Ezkey its first numbered versions and fixed a security bug that could match an authentication request to the wrong person.

## A year-end note

What I take away from the end of 2026 is that code no longer costs much to produce. All our attention has to go to intention, and to the decision criteria that keep ideas aligned with the humans who do the thinking on the project. Software engineering is changed for good.

My relationship with AI-assisted coding has shifted almost every month. Not long ago, I was opening several separate sessions, slicing up the work and doing a bit of babysitting. In September, Grokbot introduced me to working by chat and delegating to agents, some of them in the cloud. In October, I noticed that I had all but stopped opening Cursor, which had replaced Eclipse long before. By November, I opened it only for spot checks. Claude Code that month, then Codex in December, became the hub from which I steer agents and subagents. It is now the only way I work.

A few months ago, I had to insist to get true end-to-end tests, and automating the mobile app was hard. In December, I watched agents start the full stack on the right machine, open a tunnel, build the app, install it on my phone and drive it with Maestro to validate the very feature they were working on. That rise in skill, autonomy and initiative strikes me as remarkable. I ask for parallel batches of work that are unlikely to collide, and agents share them between my PC, my Mac and the cloud. What is left for me is reviewing pull requests and the final functional tests. As often as possible, a different model plays the adversarial critic.

They now recheck their own work so readily that it can turn into perfectionism: there is always [one more small detail](/my-agent-is-a-little-too-much-like-me.html). So, through regular retrospectives inspired by Anthropic's good practices, I revised the project's rules and its decision compass. Focus on the feature and on what really matters to the product intention. Put yourself in the shoes of real people. When returns diminish, converge on something deployable, usable, secure and well put together, and shovel the finer points into a follow-up issue, so that nothing from a productive session is lost.

Agents are probabilistic machines, and I still believe [we should not clip their wings](/intention-the-next-frontier-human-ai-partnership.html). Rules that are too specific close doors too early. I would rather give them values, a product intention and criteria to find their bearings, then anchor it all in the human reality the product serves. That leaves them the most creative freedom, with the project's values as guardrails. A few locks stay firm: deployment is mine. Working on that alignment is what I will remember most from this year.

— Marc

## In short

December served two intentions. The first was to fix a security bug that could let an authentication request be matched to the wrong person. The second was to turn a repository into versions that someone can download, verify and upgrade. Both were tested quickly: a serious flaw turned up right after the second version, and the fix became the third. The year had opened on a text console for administering Ezkey; it closes on versions anyone can download.

## Still in motion

The new QR format and enrollment rules meant that older phone apps had to be updated along with the server. A proposed rule would have the server support the previous generation of the app while people update. Two written positions are also under review: the phone simulator is a local demo tool, never a real authenticator, and post-quantum signatures remain lab exploration, paced by the technology available.

## Documentation & methodology

The founding documents now say plainly what Ezkey is: a solo, AI-first lab project, built for data sovereignty, with no formal audit and no customers to chase. The way of working with agents is written down too. The maintainer sets the intent and the limits, and the agent decides within them and shows its reasons.

## Admin UI

A revoked enrollment can now be replaced from its own record. Each integration has a switch for automatic sign-in, off by default.

## Mobile app

Instead of waiting for a request to appear, you type the code shown on the sign-in screen, or scan its QR code. On a browser the service already recognizes, a scan can approve at once, if both the service and the account holder allow it. A QR code can be relayed, so scan only a sign-in you just started. With an Apple developer account now in place, the iPhone app reached TestFlight for the first time. A friend installed it to check that it works, and the feedback was neutral to positive. The Android app now requires Android 17, a strict choice made while no adopter depends on older phones.

## Backend & API contracts

Encryption of stored secrets can no longer be turned off. Refused attempts to delete an enrollment, or to revoke your own, now leave an audit record. Long integrity reports run in the background, and every request has a time limit.

## The rest worth mentioning

Versions 0.2.0, 0.3.0 and 0.3.1 came out between 14 and 22 December, with signed provenance and, from 0.3.0, container images. Our own supervised review found that a small malformed request could exhaust the server's memory. The fix and a public advisory followed, and the community instance was upgraded the same day.

<!-- ezkey-org:exclude-start
Index excerpt — draft only; published into monthly-digest.html / RSS, NOT into the detail page HTML.
ezkey-org:exclude-end -->

## Index excerpt (draft only)

Ezkey's first numbered versions, sign-in by typed code or QR code, and a year-end note on working with agents.

## Index excerpt FR (draft only)

Les premières versions numérotées d'Ezkey, une connexion par code saisi ou par code QR, et un mot de fin d'année sur le travail avec les agents.

## French reading copy (draft only)

# Premières versions, et la connexion par code QR

Décembre a donné à Ezkey ses premières versions numérotées et corrigé une faille de sécurité qui pouvait associer une demande d'authentification à la mauvaise personne.

## Mot de fin d'année

Ce que je retiens de la fin de 2026, c'est que le code ne coûte plus grand-chose à produire. Il faut mettre toute notre attention sur l'intention, et sur les critères de décision qui créent l'alignement d'idées avec les têtes pensantes humaines du projet. L'ingénierie informatique est transformée pour toujours.

Ma relation avec le codage assisté par IA a évolué pratiquement chaque mois. Il y a quelques mois à peine, j'ouvrais plusieurs sessions distinctes, avec du découpage et un peu de babysitting. En septembre, Grokbot m'a fait découvrir un mode plus orienté chat et la délégation à des agents, dont certains dans le cloud. En octobre, j'ai constaté que j'avais essentiellement cessé d'ouvrir Cursor, qui avait remplacé Eclipse depuis longtemps. En novembre, je ne l'ouvrais plus que pour des spot checks. Claude Code ce mois-là, puis Codex en décembre, sont devenus le hub d'où je pilote agents et sous-agents. C'est maintenant mon mode de travail unique.

Il y a plusieurs mois, il fallait insister pour avoir de vrais tests de bout en bout, et automatiser ceux de l'app mobile était difficile. En décembre, j'ai vu des agents démarrer le stack au complet sur la bonne machine, ouvrir un tunnel, bâtir l'app, l'installer sur mon téléphone et la piloter avec Maestro pour valider précisément le feature en cours. Cette montée en compétences, en autonomie et en initiative est remarquable. Je demande des lots parallèles, orthogonaux, qui ont peu de chances d'entrer en conflit, et les agents se les répartissent entre mon PC, mon Mac et le cloud. Il me reste la révision des pull requests et les tests fonctionnels finaux. Le plus souvent possible, un autre modèle joue le critique adverse.

Les agents revérifient maintenant si volontiers leur travail que ça en devient du perfectionnisme : il y a toujours [un petit détail de plus](/fr/my-agent-is-a-little-too-much-like-me.html). J'ai donc révisé les règles et la boussole de décision du projet, au fil de rétrospectives régulières inspirées des bonnes pratiques d'Anthropic. Se concentrer sur le feature et sur ce qui compte vraiment pour l'intention produit. Se placer dans les souliers des personnes, dans la vraie vie. Quand le rendement décroît, converger vers une solution déployable, exploitable, sécuritaire et bien ficelée, et pelleter les points de détail dans un issue de suivi, pour ne rien perdre d'une session productive.

Les agents sont des machines probabilistes, et je crois toujours qu'[il ne faut pas leur couper les ailes](/fr/l-intention-prochaine-frontiere-partenariat-humain-ia.html). Des règles trop spécifiques ferment des portes prématurément. Je préfère leur offrir des valeurs, une intention produit et des critères pour s'orienter, puis ancrer le tout dans la réalité humaine que le produit sert. C'est là qu'ils ont le maximum de liberté créative, avec les valeurs du projet comme garde-fou. Quelques verrous restent fermes : le déploiement m'appartient. Travailler cet alignement, c'est l'élément fort que je garde de l'année.

— Marc

## En bref

Décembre a servi deux intentions. La première : corriger une faille de sécurité qui pouvait associer une demande d'authentification à la mauvaise personne. La seconde : passer d'un dépôt de code à des versions qu'on peut télécharger, vérifier et mettre à niveau. Les deux ont vite été mises à l'épreuve : une faille sérieuse est apparue juste après la deuxième version, et son correctif est devenu la troisième. L'année s'était ouverte sur une console texte pour administrer Ezkey; elle se termine sur des versions que chacun peut télécharger.

## Encore en cours

Le nouveau format de QR et les nouvelles règles d'enrôlement ont obligé à mettre à jour les anciennes apps mobiles en même temps que le serveur. Une règle proposée ferait accepter au serveur la génération précédente de l'app, le temps que chacun se mette à jour. Deux positions écrites sont aussi en relecture : le simulateur de téléphone est un outil de démonstration local, jamais un véritable authentificateur, et les signatures post-quantiques restent une exploration de labo, au rythme des technologies disponibles.

## Documentation & méthodologie

Les documents fondateurs disent maintenant clairement ce qu'est Ezkey : un projet de labo, solo et AI-first, conçu pour la souveraineté des données, sans audit formel et sans clientèle à courtiser. La façon de travailler avec les agents est aussi écrite. Le mainteneur fixe l'intention et les limites; l'agent décide à l'intérieur de celles-ci et montre ses raisons.

## Admin UI

Un enrôlement révoqué peut maintenant être remplacé à partir de sa propre fiche. Chaque intégration a un interrupteur pour la connexion automatique, désactivé par défaut.

## Application mobile

Plutôt que d'attendre qu'une demande apparaisse, on tape le code affiché à l'écran de connexion, ou on balaie son code QR. Sur un navigateur que le service reconnaît déjà, le balayage peut approuver aussitôt, si le service et le titulaire du compte le permettent. Un code QR peut être relayé : ne balayez que la connexion que vous venez de lancer. Grâce à un compte de développeur Apple maintenant en place, l'app iPhone a été publiée sur TestFlight pour la première fois. Un ami l'a installée pour en valider le bon fonctionnement, avec des retours neutres à positifs. L'app Android exige maintenant Android 17, un choix strict fait pendant qu'aucun adoptant ne dépend de téléphones plus anciens.

## Backend & contrats d'API

Le chiffrement des secrets stockés ne peut plus être désactivé. Les tentatives refusées de supprimer un enrôlement, ou de révoquer le sien, laissent maintenant une trace d'audit. Les longs rapports d'intégrité s'exécutent en arrière-plan, et chaque requête a une limite de temps.

## Le reste, digne de mention

Les versions 0.2.0, 0.3.0 et 0.3.1 sont sorties entre le 14 et le 22 décembre, avec une provenance signée et, à partir de la 0.3.0, des images de conteneurs. Notre propre revue supervisée a trouvé qu'une petite requête malformée pouvait épuiser la mémoire du serveur. Le correctif et un avis public ont suivi, et l'instance communautaire a été mise à niveau le jour même.
