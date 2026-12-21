---
status: published
source_of_truth: html
published_html_en: /my-agent-is-a-little-too-much-like-me.html
published_html_fr: /fr/my-agent-is-a-little-too-much-like-me.html
published_date: 2026-12-21
html_amended_post_publish: false
audience: "Développeurs qui travaillent avec des agents IA. Retour d’expérience personnel sur Ezkey, rubrique « Craft & engineering »."
---

# Mon agent me ressemble un peu trop

En décembre 2026, je me suis surpris à critiquer l’allure d’un bouton dans l’application mobile d’Ezkey. En mai, j’aurais été bien content que mon agent soit capable de peser dessus tout seul.

Le chemin parcouru est phénoménal. Et je m’y suis habitué à une vitesse folle.

## Moi, mon micro et mon agent

Au printemps, j’arrivais péniblement à automatiser des bouts de scénario avec Maestro sur mon Pixel. À l’automne, je voyais mon agent piloter un parcours complet sur le téléphone, se reprendre quand il se trompait et poursuivre le test.

Aujourd’hui, je lui demande de mettre à niveau l’application mobile. Il consulte la documentation, travaille sur le PC pour Android et sur le Mac pour iOS. J’ouvre rarement mon éditeur. J’ai délégué les builds, les tests et même la création des worktrees.

Je développe toujours Ezkey en solo. De mon côté, c’est moi, mon micro et mon agent. À l’autre bout, il peut coordonner trois ou quatre chantiers en parallèle avec des agents locaux et des agents cloud.

Un ami à qui j’expliquais comment on travaillait sur Ezkey m’a demandé en souriant qui c’était, au juste, « on ». Est-ce que quelqu’un d’autre s’était joint au projet ?

« On », c’était moi et mes agents.

## Un paragraphe cliquable

On vient d’ajouter la connexion par code QR. Si j’ai activé la connexion automatique et que le site reconnaît mon navigateur, un seul scan peut suffire.

Une fois ces conditions bien définies, j’ai laissé beaucoup de latitude aux agents, de la base de données jusqu’aux [tests de bout en bout](https://github.com/mgagp/ezkey/pull/1906).

Sur mon Pixel, j’ai dû confirmer la première connexion. Au scan suivant, elle s’est faite automatiquement. J’avais très bien compris [l’avertissement dans le bloc bleu](https://github.com/mgagp/ezkey/issues/1910).

Ce qui était beaucoup moins évident, c’est que le bloc bleu, c’était le bouton.

Le titre, l’avertissement, les conseils de prudence… En gros, un paragraphe cliquable.

J’ai vu ces modèles faire preuve de beaucoup de goût. Et moi, sur quoi est-ce que j’avais insisté ? La base de données, la sécurité, les API, les tests. L’expérience de la personne qui tient le téléphone ? À peu près pas un mot.

Dans ce paragraphe cliquable, je reconnais pas mal le gars de back-end que je suis.

Je tiens toujours à [laisser à l’IA ses ailes probabilistes](/fr/l-intention-prochaine-frontiere-partenariat-humain-ia.html). Inutile de spécifier la largeur du bouton. Je veux qu’on voie tout de suite où appuyer et qu’on comprenne ce que le geste peut autoriser.

On a [séparé le bouton de l’explication](https://github.com/mgagp/ezkey/pull/1923). L’essentiel reste visible et on peut consulter les détails sans ouvrir la caméra.

Le téléphone en main, j’ai su quoi demander. Encore aurait-il fallu que j’y pense avant.

## Encore une petite révision ?

Pour le bouton, j’ai demandé une passe de plus. En revue de code, je cherche plutôt comment arrêter d’en faire.

Mes agents vérifient leur travail et ajoutent des tests d’eux-mêmes. Je demande une deuxième revue et on trouve autre chose. Je repars à froid avec un agent de la même famille et on corrige encore. Je passe de Claude à Codex, et c’est reparti.

Après tout ce qu’on a dit de l’*AI slop*, je ne pensais pas avoir à me méfier du perfectionnisme. Du mien aussi. Bien souvent, je suis d’accord avec la suggestion.

En septembre, je racontais comment j’avais dû [préciser ce que voulait dire « terminé »](/fr/steering-by-intention-closing-the-loop.html). Quelques mois plus tard, il a fallu qu’on se parle de ce qui se passe *après*.

On s’est donné [une règle](https://github.com/mgagp/ezkey/pull/1883) pour reconnaître le point de rendement décroissant. L’intention est satisfaite, les choix respectent la boussole du projet, le code est raisonnablement bien testé. Un risque de sécurité au-delà de ce que j’ai accepté ? La décision me revient. Un raffinement qui ne change rien à nos engagements ? On peut livrer sans lui.

Un rendement décroissant, c’est encore un rendement. On écrit donc ce que la fonctionnalité ne fait pas et pourquoi. On regroupe les améliorations dans [un seul ticket de suivi](https://github.com/mgagp/ezkey/issues/1877).

Le dépôt, c’est la mémoire du projet. Si Claude et moi avons tranché une question, autant que Codex puisse retrouver le raisonnement demain matin.

## Ce que j’ai appris à demander

Je parle beaucoup des progrès de mes agents. Il m’arrive d’en faire, moi aussi !

Quand j’ai une idée de fonctionnalité, je demande souvent à mon agent de me faire passer une entrevue. Qui peut activer la connexion automatique ? Pour quel compte ? Et si je change d’idée ?

En lui expliquant ce que je veux, je découvre ce que je n’ai pas encore décidé.

Je n’aurais jamais rêvé d’atteindre, en solo, un tel degré de rigueur dans l’analyse, les spécifications et les tests. Je peux maintenant faire avancer quatre dossiers en parallèle. Ma capacité de les comprendre, elle, n’a pas quadruplé.

Comme je ne peux pas avoir les yeux partout, je m’intéresse de plus en plus à ce qu’on pourrait prouver.

Sur [simulateur iOS](https://github.com/mgagp/ezkey/pull/1926), on a refait le test avec la connexion automatique désactivée. L’application a bien demandé confirmation. De là à démontrer qu’*aucun* scan ne suffit à approuver la connexion tant que l’option reste désactivée pour ce compte, il y a toute une marge.

C’est ce qui me fascine dans les progrès des modèles frontières en mathématiques. Une fois l’énoncé formalisé, un agent peut proposer une preuve, la faire vérifier par [Lean](https://lean-lang.org/doc/reference/latest/ValidatingProofs/) et se reprendre.

Avec [Rattle](https://github.com/anthropics/rattle), un langage expérimental d’Anthropic, on peut déjà prouver qu’une fonction respecte son contrat.

Dans les années 80, écrire en assembleur était encore humain. Aujourd’hui, personne ne lit ce que produit le compilateur. Si mes agents écrivent le code, c’est pareil et c'est le contrat que je dois lire le plus attentivement.

## Là où je plafonne

Encore faut-il que je sache quoi mettre dans ce contrat.

Ezkey, c’est mon laboratoire. Sur certains sujets, je crois avoir assez de recul pour juger qu’on a suffisamment creusé.

Sur d’autres, je sens qu’on pourrait aller plus loin, mais je ne saurais trop comment m’y prendre. Il me manque parfois une technique d’analyse, une façon de représenter le problème ou tout simplement le vocabulaire pour en discuter avec mon agent.

C’est là que j’ai le plus besoin de mon [esprit critique](/fr/pensee-critique-chambres-echo-et-alignement-idees-ia.html). On peut, mes agents et moi, peaufiner indéfiniment la réponse à une question que j’ai su poser et passer complètement à côté de celle que je n’ai pas su formuler.

J’ai déjà écrit que [le véritable vibe coding, c’était avant l’IA](/fr/le-veritable-vibe-coding-c-etait-avant-l-ia.html), tellement on gardait de choses dans nos têtes.

Je constate qu'en gagnant en rigueur, je n’ai fait que déplacer cet implicite du code vers l’analyse et la conception.

Je fais peut-être, finalement, un peu de *vibe engineering*.

Est-ce que j’aurais pu écrire un contrat impeccable pour décrire ce qui devait se passer quand on appuyait sur le bouton ? J’aimerais le croire. Avec les techniques dont je disposais, je n’en suis pas si sûr.

La boucle de rétroaction est toujours là. J’essaie, je dis à mon agent ce qui accroche, on ajuste et je réessaie.

Il y a un an, on faisait ces allers-retours méthode par méthode, API par API. Six mois plus tard, on en était à un scénario à la fois, de la base de données jusqu’à l’écran.

Aujourd’hui, quand je prends mon Pixel pour voir où on en est, j’ai souvent la fonctionnalité au complet entre les mains.

C’est l’ampleur de ce qu’on accomplit entre deux itérations qui a considérablement augmenté.

## Et la suite ?

Je vais sûrement pousser la rigueur encore un peu plus loin. Mais je ne me mets pas trop de pression pour tout maîtriser du jour au lendemain.

Je fais de la veille presque tous les jours, entre autres sur la chaîne YouTube *AI Revolution*. Quand les serveurs MCP, les *skills* et les sous-agents ont fait leur apparition, j’ai pris le temps d’observer ce que les gens en faisaient et de voir quels usages s’installaient.

Parfois, j’aurais gagné à m’y mettre plus tôt. D’autres fois, je revenais sur le sujet quelques mois plus tard et mes agents faisaient déjà tout seuls ce qui m’aurait coûté pas mal de temps et de patience.

Toute la difficulté, c’est de faire la part entre ce qui me serait utile dès demain matin sur Ezkey et ce que je peux laisser décanter.

En revue de code, je cherche le bon moment pour dire à mon agent qu’on peut s’arrêter.

Devant une nouveauté, je cherche le bon moment pour lui dire qu’on s’y met.
