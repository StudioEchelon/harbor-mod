# VISION-LOCK — Harbor

Écrit le 02/08/2026, **révisé le 02/08/2026 (v2)**. Toute addition se juge contre ce fichier.
Base : PASSATION.md, PROGRESS.md, playbook 14 principes, + recadrage direct de Thomas (v2).

## Le fantasme joueur

**[VU]** Je suis un naufragé qui doit faire vivre son radeau : produire, construire,
l'agrandir sans fin avec mon équipage — et si je veux plus, sortir affronter la mer pour
des ressources que je ne peux pas produire moi-même.

## La boucle principale

**[VU]** **produire → construire/agrandir → optimiser la production → (option) affronter
le danger pour ressources rares → réinvestir dans l'agrandissement.**
C'est un **Skyblock à thème radeau** : l'économie/construction est le moteur, le combat
est une source de ressources parmi d'autres, pas la finalité.

## Les 3 piliers (v2)

1. **L'économie et la production du radeau** — pilier central. Multiplier, automatiser,
   optimiser ce que le radeau produit. Tout le reste se juge d'abord contre ce pilier.
2. **Le radeau qui grandit, avec l'équipage** — construire, débloquer de l'espace, agrandir
   ensemble. Quitter l'équipage doit coûter (n°4) — toujours fragile dans le code actuel.
3. **Le risque en mer — secondaire** — donjons, raids, sièges : une source de ressources
   rares qu'on ne peut pas produire soi-même, pas le moteur principal du jeu. **Changement
   vs v1** : avant traité à égalité avec la production, maintenant explicitement en soutien.

## Ce que le jeu N'EST PAS

- Pas un hub de mini-jeux déconnectés — le radeau reste le centre, jamais contourné.
- Pas un pur pirate-fantasy sans survie — le matériel d'épave/expédition (sonar, drill)
  fait partie du genre « Raft × Sea of Thieves », il n'est pas hors-sujet.
- Pas un PvP compétitif pur — le clan/équipage est le cœur social, pas l'arène.
- Pas un jeu où le hasard remplace l'effort — le contenu lucky/gacha reste un à-côté,
  jamais le moteur principal de progression.
- Pas un contenu « résolu » une fois pour toutes — équilibrage/loot se rebrassent (n°2).

## Le joueur cible

**[SUPPOSÉ]** Francophone, joue en équipage plutôt que seul, sessions de 30 min à 2h,
aime produire/construire avant tout, le combat est une pause optionnelle plutôt que le
but. Cible la reconnexion régulière (production qui tourne, à récolter) plus que la
session marathon de combat.

## Systèmes et branchements (échantillon porteur — pas exhaustif)

| Système | Alimenté par | Alimente |
|---|---|---|
| Métiers (Jobs) | actions de récolte | XP → paliers, reliques, Ranks |
| Gold | vente Shop, primes | Shop, Bourse, /pay |
| CoinZ | boutique réelle, votes | Cosmetics, BattlePass premium |
| Dungeons | portails, cartes | loot, XP reliques, achievements |
| Voyages | contrats | loot, gold, réputation |
| Quests / Logbook | connexion, actions du jour | gold, XP, cosmétique |
| Clans | recrutement, contributions | points clan, tag, événements — **sortie sans coût, branchement social incomplet** |
| Market (HDV) | vente joueur | achat joueur — **doublon fonctionnel de Shop, même monnaie, même rôle** |
| JobLucky / LuckyDrift / NitroLucky | level-up métier / casse bloc / vote | loot / cosmétique / prestige — **3 systèmes parallèles pour un seul bénéfice joueur (ouvrir une caisse au hasard)** |
| RaftSiege | Cloche d'alarme | mobs, loot fin d'event — **aucune source d'obtention de la cloche : entrée à zéro** |
| PirateRaid | Pavillon noir | mobs, loot fin d'event — **aucune source d'obtention du pavillon : entrée à zéro** |
| Achievements | actions croisées de tous les systèmes | titres/récompenses — **2 succès sur la branche Market sont alimentés par une méthode jamais appelée** |
| Progression (agrégateur) | lecture de Jobs/Ranks/Prestige/BattlePass | Leaderboards uniquement |

## Historique

- v1 — 02/08/2026 — premier verrouillage, déduit du code, jamais confirmé.
- v2 — 02/08/2026 — recadrage direct par Thomas : Harbor = Skyblock à thème radeau,
  économie/construction pilier central, combat/risque explicitement secondaire (avant à
  égalité). DA "fantôme pirate stylisée" mentionnée mais renvoyée à `/direction-artistique`,
  hors scope de ce fichier.
