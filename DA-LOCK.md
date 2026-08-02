# DA-LOCK — Harbor

Verrouillé le 02/08/2026. Mesuré sur ~35 assets ouverts directement en pixels (items,
blocs, GUI, capes) + grep exhaustif sur 311 textures d'items, 127 de blocs, 108 de GUI,
81 fichiers `models/item/*.json`, et les constantes `HarborUi.java`.
Modifier ce fichier = changer la DA du projet. Ne pas le faire pour sauver un asset.

## Axes porteurs (durs — aucune exception)

1. **Palette** — CREAM `#F2E9DA` (papier/fond) · INK `#17242A` (encre, texte, contours) ·
   TEAL `#2AA88C` / GREEN `#1E8A6E` (mer, accents secondaires) · GOLD `#C77E1F` /
   ORANGE `#F25C2A` / YELLOW `#F2B33D` (accent chaud, or, feu) · CYAN UI `#0F5244` /
   `#0A3A30` (accent d'interface — en réalité un teal foncé malgré le nom, ne pas
   corriger le nom, corriger sa lecture).
   Interdits : noir pur `#000000`, blanc pur `#FFFFFF`, toute couleur saturée hors de
   cette gamme (pas de néon, pas de chrome froid, pas de violet/rose non listé).
2. **Contour** — présent, encre, épais (net à 16×16, se lit en hotbar) sur les items à
   icône plate (parents `item/generated` et `item/handheld`, 330/350 modèles). Absent
   sur les blocs (convention vanilla normale) et sur les 19 items en modèle 3D
   (`builtin/entity`) — voir Axes libres.
3. **Niveau de détail** — 2 à 3 valeurs par surface sur les icônes plates : un aplat,
   un highlight diagonal, une ombre. Pas de dégradé peint, pas de bruit/grain sur les
   items.

## Axes libres

- **Le style « prop 3D peint »** des 19 items `builtin/entity` (armes à feu, canon,
  submarine, rum_bottle, helm, pirate_hat, raft_hook, crate, explosive_barrel,
  canteen, harpoon/harpoon_gun) : légitime techniquement — armes qui visent/reculent,
  objets tenus qui doivent se lire sous tous les angles. Le choix 3D n'est pas remis
  en cause. Seul le **traitement de la texture** doit se rapprocher du canon (voir
  Interdits).
- **Naming thématique** — le vocabulaire « expédition/survie » (sonar, antenne,
  ordinateur, foreuse, labo, recherche) à côté du vocabulaire pirate pur (amulettes,
  tricorne, capitaine, ancre, tonneau) : les deux coexistent tant que le traitement
  visuel (palette, grain de bloc) reste dans la ligne. Ce n'est pas un axe porteur —
  Harbor est un survival de radeau (à la Raft/Stranded Deep) sous un vernis pirate, pas
  un pur pirate-fantasy ; la tech d'épave/expédition est cohérente avec ce genre-là.
- **Résolution des icônes plates** — 16×16 et 64×64 coexistent (`black_flag` en 16×16,
  `rapier` en 64×64) sans conflit visible au rendu final, puisque tout est redimensionné
  au même slot en jeu. Pas l'axe qui porte la reconnaissance ici.

## Références CANON

- `textures/item/rapier.png`, `amber_sword.png`, `admiral_tricorne.png`, `black_flag.png`
  — contour net, 2-3 valeurs, palette teal/or/encre.
- `HarborUi.java` (constantes `CREAM`/`INK`/`TEAL`/`GOLD`/`CYAN`) — la palette de
  référence de toute l'UI et, par extension, de tout le mod.
- `textures/block/echelonium_ore.png`, `lighthouse_side.png` — grain pixel-art vanilla,
  palette dans la gamme, aucun contour (normal pour un bloc).

## Interdits

- **Texture UI (PNG) hors du shader vectoriel** `harbor_rrect.fsh`. 81 fichiers dans
  `textures/gui/sprites/` (`btn_*`, `pill_*`, `tab_*`, `paper*`, `frame*`, `card*`,
  `slot.png`, `grain.png`) datent du 26/07/2026 — avant la règle « zéro texture UI » —
  et ne sont référencés **nulle part** dans `src/client`. Ne jamais les réutiliser comme
  base d'un nouvel écran ; ils contredisent la convention actuelle.
- **Peindre un nouvel item 3D sans contrainte de valeurs.** `cannon_item.png` et
  `pirate_pistol_palette.png` (256×256, aucun contour, 6-8+ valeurs dégradées) sont
  l'écart le plus visible constaté sur tout le projet — ne pas reproduire ce traitement
  sur les prochains items `builtin/entity`.
- Noir pur / blanc pur en dehors des rôles INK/CREAM déjà définis.

## Échelle de jugement

Hotbar remplie de 9 slots, en jeu, résolution GUI par défaut — jamais zoomé dans
l'éditeur. Pour les blocs : mur 4×4 minimum, pas une texture isolée. Pour l'UI : un
écran complet parmi les 55, pas un `rrect` isolé.

**Rien de ce DA-LOCK n'a été vérifié à cette échelle.** Toutes les mesures ci-dessus
viennent de fichiers PNG ouverts isolément hors moteur — marquées `[VU fichier isolé]`,
jamais `[VU en jeu]`. La prochaine session de test à l'écran doit revalider ces axes
dans le contexte réel (éclairage, échelle, shader) avant de les considérer définitifs.

## Historique

- v1 — 02/08/2026 — premier verrouillage, à partir de l'inventaire ci-dessus.
