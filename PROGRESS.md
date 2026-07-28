# PROGRESS — Harbor (28/07/2026, ~03h — nuit autonome terminée)

## État
**Toute la file du patron est vidée** (53 chantiers). 6 commits poussés sur `master`.
Build vert à froid. `build/libs/harbor-1.0.0.jar` (24 Mo) prêt à tester.
⚠️ **RIEN n'a été vu à l'écran** — aucune validation visuelle (règle projet).

## Commits de la nuit
`7cc2045` v3 · `aff9080` v4 · `a977971` v5 · `34b08d7` v6 · `d2a224b` v7 · + audit crafts.

## Bugs RÉELS trouvés et corrigés (le plus important de la nuit)
1. **Donjons PARTAGÉS entre joueurs** — portail à adresse fixe (`Portals.java:181`), carte à
   `(joueur.X, Y-45, joueur.Z)`. La salve de A tombait pendant que B nettoyait, deux boss dans une
   arène, le coffre de B écrasait celui de A. → `DungeonInstances.java` : allocateur en spirale
   (séparation 80 blocs, plafond 8), libération en un point unique, purge au `SERVER_STOPPING`
   (les mobs `setPersistent()` survivaient à un `/stop` à vie).
2. **`echelonium_ore` INMINABLE** — `requiresTool()` sans tag `mineable/pickaxe` ⇒ `canHarvest`
   faux ⇒ la table de butin ne se déclenche jamais. Le minerai signature du mod. Idem
   `emerald_anvil`, `crate`, `stack_spawner`, les 6 pointes.
3. **Canons coulaient le raft du propriétaire** (`createExplosion` TNT) → dégâts manuels.
4. **Arc vanilla refusait les flèches modées** — tag `data/minecraft/tags/item/arrows.json` absent.
5. **Purificateur produisait de l'eau douce à partir de rien** — l'eau salée n'existait pas.
6. **8 collisions de recettes** (signatures identiques : 3 pièces de combi + 5 paires de runes
   inaccessibles). **Ingrédients inobtenables** : `minecraft:spawner`, `crying_obsidian` (pas de
   Nether). **Chaîne morte** : `net_shotgun` exigeait l'espingole, qui n'avait aucune obtention.
7. **Phare muet à la pose** (exigeait du carburant pour même scanner) → veilleuse sans carburant.
8. **Grue** : `rendersOutsideBoundingBox` manquant, le mât disparaissait. Perf : **scoreboard**
   réallouait à chaque frame. **Tour de combat** : `ConcurrentModificationException` à la 1re mort.
9. **Cap requins** ne comptait que `SharkEntity` (végétarien et taureau ignorés, 3× trop).

## Piège à NE PAS « recorriger »
`world.getTime()` FONCTIONNE dans les mondes-radeau Fantasy : `RuntimeWorldProperties` hérite de
`UnmodifiableLevelProperties` sans redéfinir `getTime()`. Seul `getTimeOfDay()` est figé.
Les gates `world.getTime() % n` ne sont PAS une source de bug (diagnostic erroné écarté cette nuit).

## Par où commencer les tests
1. `/give @s harbor:lighthouse` + charbon + `/summon minecraft:drowned ~5 ~ ~5` — **le bug signalé
   par le patron** : le phare doit enfin faire des dégâts (flammes + END_ROD sur la cible).
2. `/tour` (tour infinie), `/quetes`, `/creatures` (bestiaire), `/assaut` (vagues), `/accessoires`.
3. Deux comptes, même portail de donjon → deux salles distinctes.
4. Miner de l'échelonium (il était inminable).

## Règles à maintenir
- Build : `./gradlew build -x test -x remapSourcesJar -x sourcesJar -q` (le jar de sources échoue,
  c'est cosmétique). Avant un build central : `./gradlew --stop`, `rm -rf build`, vérifier qu'aucun
  autre java ne tourne — les builds concurrents corrompent le jar.
- Échelle écrans : `s = min(0.84f*h/IMG_H, 0.90f*w/IMG_W)` ; wordmark re-blitté EN DERNIER.
- Identifiers de textures en minuscules. Passes formes→items→texte avec `ctx.draw()` entre.
- Vente < achat structurel au shop (clamp buy−1).
- **Ne jamais annoncer un rendu comme validé sans l'avoir vu.**

## Prochaine action
Session de test visuel avec le patron. Rien de nouveau à coder tant que ce n'est pas fait.
