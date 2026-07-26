# Harbor — fiche technique

**Mod Fabric 1.21.1**, Java 21, français. Studio Echelon.
« Raft × Sea of Thieves » : survie maritime, radeau construit bloc par bloc,
contrats, plongée, événements en mer.

Dossier : `harbor-mod/` · dépôt : `StudioEchelon/harbor-mod` (privé)

---

## Identité technique

| | |
|---|---|
| loader | Fabric, `~1.21.1` |
| id du mod | `harbor` |
| entrypoints | `gg.echelon.harbor.Harbor` (main) · `gg.echelon.harbor.client.HarborClient` (client) |
| taille | **482 fichiers Java** |
| build | `./gradlew build -x test -q` → `build/libs/harbor-1.0.0.jar` |
| version publiée | `1.1.63` |
| serveur | **oui, en production** — `142.4.219.127:25600` |

---

## Ce qui distingue Harbor : le moteur d'UI

C'est le cœur du projet et sa particularité. **Toute l'interface est vectorielle,
calculée par un fragment shader maison.** Aucune texture d'UI.

```
src/main/resources/assets/harbor/shaders/core/harbor_rrect.fsh
src/client/java/gg/echelon/harbor/client/HarborShaders.java
```

`harbor_rrect` est un rectangle en **champ de distance signée (SDF)**, antialiasé
au pixel d'écran via `fwidth()` — donc net à toutes les échelles de GUI. Il est
piloté par uniforms :

| uniform | effet |
|---|---|
| `URadius` / `UChamfer` | coins ronds **ou** chanfreinés |
| `UToon` | contour et biseau dérivés du **gradient du SDF** (le relief suit la courbe) |
| `UHachure` | lignes gravées horizontales |
| `UPunch` | poinçon — perce **réellement** l'alpha |
| `UNoise` | grain riso, en espace écran |
| `UHalftone` | trame qui module la **couleur** |
| `UScreen` | trame qui module l'**alpha** — pour tramer une image |

API : `stamp()` panneau · `key()` touche · `toon()` · `screen()` · `halftone()`
· `vignette()` · `risoGrain()`.

⚠️ **Piège majeur** : un uniform GL garde sa valeur du draw précédent. Tout
nouvel uniform doit être écrit à **chaque** appel de `rrect`, sinon tout l'écran
hérite du material du dernier élément dessiné.

---

## Les trois fichiers qui gouvernent tout

```
HarborShaders.java    le moteur SDF et tous les materials
HarborUi.java         palette, folder(), fontes, onglets
HarborLayout.java     button(), rowBg(), slots, tokens d'espacement
```

**26 des 36 écrans passent par `HarborUi.folder()`**, dont 21 avec la même encre.
Changer `folder()` ou les constantes `CYAN`/`CYAN_DARK` rebascule tout le kit d'un
coup — c'est comme ça que la DA a été déployée. Corollaire : **aucune
modification n'est locale** dans ces trois fichiers.

---

## Structure

```
src/main/java/gg/echelon/harbor/
  game/         logique serveur : rafts, voyages, coffres, ranch, événements
  item/         armes à feu, outils, harpon
  network/      payloads client↔serveur
  mixin/        collisions du raft, anvil, entités
src/client/java/gg/echelon/harbor/client/
  *Screen.java  36 écrans
  *Hud.java     HUD (waila, événements, scoreboard, voyage)
  fx/           océan GPU, sonar, nuit, embruns
  render/       mesh maison, armures 3D
  mixin/        infobulles, chat, toasts, HUD
```

## Sous-systèmes notables

- **Océan GPU** (`fx/OceanRenderer`) : second shader (`harbor_ocean`), houle de
  Gerstner. ⚠️ constantes dupliquées entre le Java et le GLSL — les garder
  synchronisées.
- **Collision du raft** : par **bloc**, via mixin `adjustMovementForCollisions`.
  Jamais une box d'entité.
- **Miniature 3D du raft** (`RaftMiniature`) : bake des blocs réels du joueur,
  rendu en vitrine dans `/raft`.
- **Fontes** : `harbor:smooth` (Medium), `harbor:bold` (Bold), `harbor:title`
  (Glofin). `bold.json` **dérive** de `smooth.json` pour garder les 96 bitmaps
  emoji.

---

## Direction artistique

« Timbre / risograph » — voir `DESIGN/DA-timbre-risograph.md`.
Fond sombre obligatoire (tout le texte est clair dessus), une seule couleur de
marque par écran, poinçon et hachure réservés aux grandes surfaces.

---

## Chantiers ouverts

- `/voyages` : 3ᵉ carte coupée par le bord bas, aucune affordance de défilement.
- Panneau « EN COURS » à hauteur fixe → aux 2/3 vide.
- `ScoreboardHud`, `OceanEventHud`, `TpRequestHud` encore sur l'ancienne DA.
- Rien de la DA testé aux échelles GUI 1× / 3× / 4×.
- **Aucun rendu validé visuellement** : la DA 1.1.58 → 1.1.63 a été déployée sur
  des mesures de contraste et de géométrie, jamais sur capture.
