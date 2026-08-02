# PROGRESS — Harbor V1 (02/08/2026, après-midi)

## Objectif
Écrans en plein écran codé + retrait de ce qui fait « généré ». Puis file de
features demandées par Thomas (voir « À FAIRE », rien n'est commencé).

## Fait (build OK — **RIEN vu à l'écran**)
- Chat : panneau ⚙, crash `ICONS`/`CMDS` corrigé (5e canal SYSTÈME), grades
  `▌GRADE ⚓ Pseudo ▸`, **encadré coloré du rang retiré**, arrivée des messages
  en glissé 170 ms (`ClientChat.slideOffset`).
- Succès en ARBRE dans `QuestTreeScreen` (onglet), `/succes` y mène.
- `/profil` : teinte appliquée AU SKIN, skin par pseudo premium ou lien PNG
  (liste blanche d'hôtes). **Non fonctionnel — logs `[profil]`/`[skin]` posés.**
- Menu principal RECOMPOSÉ : colonne à gauche, cadre à onglet supprimé, plaques
  texturées remplacées par du codé. Compteur de joueurs INVENTÉ supprimé.
- `RaftUpgradeScreen` (radeau 3D + 10 pistes en couronne + onglet ARMEMENT) ;
  **`/labo` ouvre cet écran**. Salons vocaux plein écran. `/money` → portefeuille.
- Tablist en panneau codé.
- **`OceanRings.java`** : 10 anneaux autour du radeau, hostiles renforcés à
  l'apparition (vie/dégâts ×2.8 max, vitesse ×0.18), annonce au franchissement.
  **Socle commun barils + mobs + minimap.**
- **COOP — protection des radeaux** (`Rafts.java:714+`) : `mayBuild()` +
  `PlayerBlockBreakEvents.BEFORE` + `UseBlockCallback`. Avant, un visiteur
  pouvait casser tout le radeau et vider les coffres. Plus re-vérification
  d'appartenance au JOIN (un joueur kické hors ligne restait enfermé dedans).

## À FAIRE — file demandée, RIEN commencé
1. **Reste du rapport coop** (audit fait, 7 défauts) : `/sethome` chez un ami =
   bypass permanent du kick ; visiteur sans bordure si l'hôte est hors ligne ;
   invitations sans consentement/expiration/plafond ; kick par nom cassé si
   changement de pseudo ; pas de `/raft quitter`.
2. **200 quêtes** — chaque nœud a besoin d'une vraie `Metric` ; sans ça c'est du
   remplissage. Ajouter EN FIN de `QuestLine.LINE` uniquement.
3. **Barils par anneau** : 10 paliers de loot croissant. Le socle EXISTE déjà —
   `OceanRings.ring(world, x, z)` (10 anneaux de 140 blocs, `threat()` 1.0→2.8).
   NE PAS recréer un découpage de distance : tout s'y branche.
4. **Paxel** (multitool) + **building wand** (overlay 3D) + **backpack** +
   **upgrade d'enderchest jusqu'à 8 lignes**. Textures dans `~/Downloads`
   (`backpack.png`, la paxel bleue).
5. **Épée du Kraken** — l'arme la plus forte du jeu, 3 capacités thématiques.
   Texture : `~/Downloads/krakensword.png`. Voir `HarborBlocks.THEME_HOOKS`
   (crochet kraken) : il n'a AUCUNE recette, c'est une récompense de classement
   (pilier 6) — l'épée doit suivre la même logique, pas un craft.
6. **15 mobs custom** (slimes/zombies/squelettes marins, orcs, boss noyé…),
   modèles en JSON, répartis par ANNEAU de distance au radeau → difficulté
   croissante. À brancher sur le même découpage que les 10 paliers de barils
   du point 3 : un seul système d'anneaux, pas deux.
7. **Backpack + enderchest par rangées** — design arrêté (voir plus bas).
8. **Minimap** : `/minimap` (écran plein) + overlay HUD togglable. Échantillonner
   les biomes sur une grille autour du joueur côté CLIENT (`world.getBiome`),
   cache par chunk, une couleur par biome, flèche du joueur + nord. Aucun
   payload nécessaire pour l'overlay ; seul `/minimap` demande un petit S2C
   pour ouvrir l'écran (modèle : `WalletPayload`).
   ⚠ À croiser avec les ANNEAUX (points 3 et 6) : la minimap doit montrer les
   anneaux de difficulté, sinon elle décrit une mer que le jeu ne joue pas.
9. `/raft` et `/jobs` en plein écran codé.

### Design arrêté : Storage (backpack + enderchest)
Un seul `Storage.java`, deux conteneurs par joueur persistés en JSON.
Sac : 1→6 rangées. Enderchest : 1→8 rangées. Achat en Or, barème du labo,
depuis `RaftUpgradeScreen` (pas une commande de plus). Le sac ne rentre pas
dans un sac. ⚠ L'enderchest vanilla est FIGÉE à 27 slots : il faut la remplacer
par un conteneur Harbor et **migrer le contenu existant au premier accès**,
sinon les joueurs de prod perdent ce qu'ils y ont.
10. ⚠ **~270 fichiers non commités, AUCUN point de retour.** Bloquant.

## Pièges connus
- Ne JAMAIS insérer au milieu de `QuestLine.LINE` (index = bits sauvegardés).
- Tout récepteur client passe par `HarborClient.receiver()`.
- `ClientChat` : NAMES / ICONS / COLORS / CMDS doivent avoir la MÊME longueur.
- `RaftMiniature.View` détient du GPU : `close()` dans `removed()`.
