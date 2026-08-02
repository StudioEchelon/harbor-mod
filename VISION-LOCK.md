# VISION-LOCK — Harbor

Écrit le 02/08/2026. Toute addition se juge contre ce fichier.
Base : PASSATION.md (« Raft × Sea of Thieves »), PROGRESS.md, playbook 14 principes.
**[SUPPOSÉ]** sur le fantasme/piliers/joueur cible — jamais confirmés explicitement par
Thomas dans ces termes, déduits du code et des principes existants. À valider avec lui,
pas à traiter comme acquis.

## Le fantasme joueur

Je suis un naufragé qui bâtit son radeau avec mon équipage et part affronter une mer
hostile pour devenir un capitaine que l'on craint.

## La boucle principale

**récolter → construire → équiper → affronter → progresser** (→ récolter). La
progression (métiers, rangs, reliques) débloque un meilleur rendement de récolte —
la boucle se referme.

## Les 3 piliers

1. **Le radeau et l'équipage** — l'espace qu'on construit et défend ensemble ; quitter
   doit coûter (n°4). C'est le pilier le plus fragile aujourd'hui : quitter un clan est
   gratuit dans le code actuel (voir cartographie).
2. **Le risque en mer** — donjons, raids, sièges, boss : ce qu'on va chercher au large,
   pas dans le confort de la base.
3. **La progression qui continue seul** — métiers, quêtes, connexion quotidienne :
   une raison de se reconnecter même hors-ligne (n°6).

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
aime construire ET se battre — ni tryhard PvP pur, ni bâtisseur créatif solo. Cible
la reconnexion régulière plus que la session marathon unique.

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

- v1 — 02/08/2026 — premier verrouillage, à confirmer avec Thomas (fantasme/piliers/joueur cible non mesurés, déduits).
