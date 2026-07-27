# PROGRESS — Harbor (27/07/2026 soir, commit d98e31a poussé)

## Objectif en cours
Refonte complète UI sur assets DA + systèmes de jeu. Tout compile, tout est sur GitHub (master).

## Fait (état stable)
- **Perf** : pluie invisible coupée sur rafts, océan en VBO, caps débris. Lag résolu.
- **Worldgen** : fond 40 m, îles/villages (RaftIslands), bordure 50×50 +4/h visible (sync manuelle des dimensions custom), raft rectangulaire 7×7 créé dès la connexion.
- **Économie DEUX monnaies** : Or ⛃ doré (gameplay : shop/HDV/loto/labo/pay) vs CoinZ ❖ lilas (premium : web+votes → cosmétiques/BP diamant). Migration 1:1 faite. Exploit lot/unité fermé (Market.buyShop désactivé → /shop).
- **Systèmes** : métiers 5×50 (Jobs, toasts épiques, micro-barre XP), battlepass 90×3 voies (Or payable en Or, Diamant en CoinZ), labo 10 recherches + armement Kingdom Rush (harpon/fusil, spés définitives), enclume émeraude (forger/améliorer/retirer/réparer), loto, shop 197 articles, HDV.
- **Écrans sur assets** : raft, loto, kits, wiki (+ crafts JEI via RecipeManager, touche H), donjons, coinz, staff, echelonium, boussole (Hub), échap, tab, scoreboard, battlepass, jobs, labo, contrôles custom, tooltips crème.
- **HUD** : éditeur drag&drop (/hudedit, tiroir des supprimés), overlays PvP, fil de connexions, sélecteur harpon (flèche à portée, reflète les upgrades).

## Fichiers clés
- game/ : Jobs, Lab (10 pistes + ARM_*), BattlePass (90), Gold, EmeraldAnvil, Shop, Market
- client/ : LaboScreen (2 onglets), BattlePassScreen, JobsScreen, HarborControlsScreen, WikiScreen+WikiRecipes, LabClientState, fx/WaypointFx

## Règles à maintenir
- Échelle partagée écrans : `s = min(0.84f*h/IMG_H, 0.90f*w/IMG_W)` ; wordmark re-blitté EN DERNIER.
- Identifiers de textures en minuscules. Passes formes→items→texte avec ctx.draw() entre.
- Vente < achat structurel au shop (clamp buy−1).

## Prochaine action
Validation visuelle en jeu par le patron (client lancé) : métiers, BP, armement labo, enclume, contrôles. Écrans restants sans asset : bestiaire, clans, leaderboards, ranks, cosmetics, voyages…

---

## CHANTIER PARALLÈLE : 12 mobs aquatiques (faune Harbor) — terminé côté pipeline
- 3 entités NEUVES : `entity/HerbivoreSharkEntity.java` (requin végétarien), `entity/BullSharkEntity.java`
  (requin taureau : charge téléphonée puis cooldown vulnérable), `entity/KrakenJuvenileEntity.java`
  (tentacules qui tirent vers le fond). Les 9 autres (ChestTurtle, Jellyfish, SardineSchool, MantaRay,
  HullCrab, PufferGlobe, Swordfish, Moray, Sirenid) existaient déjà (IA complète) mais n'étaient pas
  enregistrées — fait maintenant.
- `Harbor.java` : 12 EntityType + attributs + `HarborFaunaSpawner.init()` (ajouts uniquement, rien retiré).
- `entity/HarborFaunaSpawner.java` (NEUF) : spawns naturels, caps locaux rayon 48, anti-spam requins
  (max 3 SharkEntity+HerbivoreShark+BullShark confondus / 48 blocs).
- 12 mesh JSON + 12 textures PNG placeholder (boîtes low-poly) sous `assets/harbor/mesh/` et
  `assets/harbor/textures/entity/`. `client/render/SeaFaunaRenderer.java` (NEUF, générique) + 12
  registrations dans `HarborClient.java`. Lang FR/EN ajoutés.
- Build `./gradlew build -x test -q` OK. **Rendu visuel NON validé en jeu.**
- Reste : `game/SeaEvents.java` (hors périmètre) ne connaît pas les 2 nouveaux requins pour son propre cap
  (spawnShark ~L430, tick ambiant ~L404-417) — cap asymétrique à raccorder plus tard. Pas d'item "dent de
  requin taureau" ni d'entrées Shop créées (Shop.java hors périmètre).

---

## CHANTIER PARALLÈLE : potions Harbor + alambic en sphène — terminé côté code
- NEUF : `game/HarborStatusEffects.java` (4 effets : sea_legs, deep_eye, shark_blood, dead_calm),
  `game/HarborPotions.java` (7 Potion : 3 paliers renforcés + 4 nouveaux effets),
  `block/AlembicBlock.java` + `AlembicBlockEntity.java` (machine MachineBlockEntity, ×4 plus rapide
  que le chaudron vanilla, fuel = poudre de blaze, recettes EXCLUSIVES — jamais publiées au
  brewing registry vanilla), `HarborAlembic.java` (registre bloc/item/BE + init effets/potions).
- Modifs minimales fichiers partagés : `Harbor.java` (1 ligne `HarborAlembic.init()`),
  `screen/MachineKind.java` (entrée ALEMBIC + `isWaterBottle()`, ajoutée APRÈS l'entrée RUNE_TABLE
  d'un autre agent parallèle — pas de conflit), `client/HarborMachineScreen.java` (ghost fuel =
  blaze powder pour ALEMBIC), lang fr/en (clés machine+effets+potions).
- JSON neufs : blockstate/model bloc+item/loot table/recette crafting pour `harbor:alembic`.
- **Substitution assumée** : "spinelle" du brief n'existe pas dans le repo (5 gemmes réelles :
  larimar/rhodonite/malachite/amber/sphene) → alambic crafté et un ingrédient de potion utilisent
  `harbor:sphene` à la place.
- Build : mes fichiers compilent SANS erreur (vérifié : aucune ligne d'erreur ne cite Alembic/
  HarborPotions/HarborStatusEffects/MachineKind/HarborMachineScreen). Le build global échoue
  actuellement à cause d'un AUTRE chantier parallèle en cours (Runes.java / ZirconAura /
  ZirconBoltEntity / ZirconStaffItem — hors de mon périmètre, ne pas corriger).
- **Rendu visuel NON validé en jeu** (règle projet).
- À tester en jeu une fois le build débloqué : craft alambic, brassage des 7 potions, effets
  Pieds Marins/Œil de la Profondeur/Sang de Requin/Calme Plat, hopper in/out sur l'alambic.
