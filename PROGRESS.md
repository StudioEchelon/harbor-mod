# PROGRESS — Harbor (28/07/2026, nuit — session autonome pendant que le patron dort)

## Objectif
Vider la file des ~27 chantiers demandés, en vagues d'agents à périmètres disjoints.
Build + push après chaque vague. **Test visuel par le patron au réveil : rien n'a été vu à l'écran.**

## Poussé sur GitHub
- `7cc2045` v3 : shop Builder (110 art.), lune de sang, phare défensif, 12 mobs aquatiques,
  pêcheur enrichi, pâturages+laine, grue. Fix mixin appâts (yarn 1.21.1 : `luckOfTheSeaLevel`→
  `luckBonus`, `lureLevel`→`waitTimeReductionTicks`).
- `aff9080` v4 : potions + alambic (sphène — « spinelle » n'existe pas au repo), zircon
  feu/glace/magie, 20 types d'îles, table de runes (20), passe textures/modèles.
- `a977971` v5 : arsenal (3 marteaux 2 mains à onde de choc, 3 lances, 2 fouets, 3 arcs,
  4 pistolets, bombe d'encre), accessoires Curios (5 slots, 17 items, `/accessoires`),
  agriculture (arrosoir/totem/corbeaux/épouvantail) + tracteur 3D conduisible.
- `34b08d7` v6 : machines Create (foreuse/concasseur/scie, pièces animées BER), morts-vivants
  marins + 3 mini-boss + lanterne de nécromancien, structures flottantes (ponton-maison/taverne/
  cabane), grottes aquatiques, cailloux à minerais (14 variantes).

## Correctifs notables de cette nuit
- **Phare** : exigeait du carburant pour même scanner → muet à la pose, perçu comme cassé.
  Tire maintenant en veilleuse sans carburant ; le carburant est un boost. ⚠️ Le diagnostic
  « horloge Fantasy figée » est FAUX : `RuntimeWorldProperties` hérite de
  `UnmodifiableLevelProperties` sans redéfinir `getTime()` — seul `getTimeOfDay()` est figé.
  Ne PAS remplacer les gates `world.getTime() % n` ailleurs, ce n'est pas une source de bug.
- **Grue** : `rendersOutsideBoundingBox` manquant → le mât disparaissait dès qu'on levait les
  yeux. Boîte de sélection ramenée de 5 blocs à 2.
- **Cap requins** : ne comptait que `SharkEntity`, ignorait végétarien et taureau (3× trop).
- **Shop** : 7e catégorie ÉQUIPEMENT (19 art.), résolution par identifiant (survit aux renommages).

## En vol
quêtes quotidiennes + firestreak + voteparty · bestiaire Pokédex + tour de combat infinie ·
barils verrouillés/mimics/luckyblocks + scoreboard enrichi · reliques de métier + 15 flèches ·
phare sombre + soif retravaillée · baguette de construction + canons à visée libre.
Assaut par vagues (`RaftSiege`) livré, verrou bidirectionnel avec la lune de sang.

## Reste
Audit des crafts (#35) — gardé pour la fin, une fois que tous les agents ont fini d'ajouter
des recettes.

## Règles à maintenir
- Build : `./gradlew build -x test -x remapSourcesJar -x sourcesJar -q` (le jar de sources
  échoue toujours, c'est cosmétique). Avant un build central : `./gradlew --stop`, `rm -rf build`,
  vérifier `tasklist | grep java` — les builds concurrents corrompent le jar.
- Échelle écrans : `s = min(0.84f*h/IMG_H, 0.90f*w/IMG_W)` ; wordmark re-blitté EN DERNIER.
- Identifiers de textures en minuscules. Passes formes→items→texte avec `ctx.draw()` entre.
- Vente < achat structurel au shop (clamp buy−1).
- **Ne jamais annoncer un rendu comme validé sans l'avoir vu.**

## Prochaine action
Attendre les 6 agents → build central propre → push → audit des crafts.
