# PROGRESS — Harbor (28/07/2026, nuit — session autonome pendant que le patron dort)

## Objectif en cours
Vider la file des ~27 chantiers demandés, en vagues de 4 agents à périmètres disjoints.
Build + push après chaque vague. Test visuel par le patron au réveil.

## Fait (poussé sur GitHub)
- `7cc2045` vague 3 : shop Builder (110 art.), lune de sang, phare défensif, 12 mobs aquatiques,
  pêcheur enrichi (appâts/nasse/canne abysses), pâturages+laine, grue de récupération.
  Fix mixin appâts (yarn 1.21.1 : `luckOfTheSeaLevel`→`luckBonus`, `lureLevel`→`waitTimeReductionTicks`).
- `aff9080` vague 4 : potions Harbor + alambic (sphène — "spinelle" n'existe pas au repo),
  zircon feu/glace/magie (armure/hache/outils/arc/bâton/sorcier), 20 types d'îles, table de runes
  (20 runes), passe textures/modèles (phare, grue, pêche, 12 mobs, jeton labo).
- Donjons : audit confirme que les 20 gabarits + killstreak/combo étaient DÉJÀ livrés.

## Bugs connus
- **Phare : aucun dégât en jeu** (constaté par le patron) → agent de fix en vol.
- `remapSourcesJar` échoue toujours (cosmétique) → builder avec `-x remapSourcesJar -x sourcesJar`.
- Builds concurrents entre agents ⇒ jars corrompus / `NoClassDefFoundError` au runtime.
  Avant tout build central : `./gradlew --stop`, `rm -rf build`, vérifier `tasklist | grep java`.
- `game/SeaEvents.java` ignore les 2 nouveaux requins dans son cap (spawnShark ~L430) — à raccorder.

## Vague 5 en vol
armes mêlée (marteaux 2 mains/lances/fouets) + arcs + pistolets + bombe calamar · accessoires Curios
(5 slots) + 10 amulettes + lunettes plongée · agriculture (arrosoir/totem/corbeaux/épouvantail) +
tracteur 3D · morts-vivants marins + lanterne nécromancien + 3 mini-boss.

## Reste en file
machines Create (#17) · barils verrouillés+bannière+griffe+scoreboard (#20) · objets évolutifs+15 flèches
(#21) · firestreak/voteparty/donjons par joueur/outils bûcheron (#22) · quêtes quotidiennes (#23) ·
tour de combat infinie (#33) · cailloux à minerais (#34) · audit crafts (#35) · baguette construction
(#36) · canons visée libre (#37) · pontons/tavernes/cabanes (#38) · raid pirate (#42) · bestiaire (#43) ·
mimics (#44) · luckyblocks (#45) · grottes aquatiques (#46) · soif (#47) · phare sombre (#51) ·
vagues de zombies (#52).

## Règles à maintenir
- Échelle écrans : `s = min(0.84f*h/IMG_H, 0.90f*w/IMG_W)` ; wordmark re-blitté EN DERNIER.
- Identifiers de textures en minuscules. Passes formes→items→texte avec `ctx.draw()` entre.
- Vente < achat structurel au shop (clamp buy−1).
- **Ne jamais annoncer un rendu comme validé sans l'avoir vu.**

## Prochaine action
Attendre la vague 5 → build central propre → push → vague 6.
