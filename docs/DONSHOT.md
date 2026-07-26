# Don Shot — fiche technique

**Mod Fabric 1.21.1**, Java 21, français. Studio Echelon.
Hero shooter tactique (ex-« Règne ») : héros, cartes, decks, ultimes, matchs.

Dossier : `~/test/donshot/` · dépôt : `StudioEchelon/donshot` (privé)

---

## Identité technique

| | |
|---|---|
| loader | Fabric, `~1.21.1` — **comme Harbor** |
| id du mod | `donshot` |
| entrypoints | `gg.echelon.donshot.DonShot` · `gg.echelon.donshot.client.DonShotClient` |
| taille | **82 fichiers Java** |
| build | `./gradlew build -x test -q` → `build/libs/donshot-1.0.0.jar` |
| version publiée | `1.0.0` |
| serveur | `66.70.176.150:25567` — **autre machine que Harbor** |

---

## Structure

Squelette **identique** à Harbor — même convention de paquets :

```
src/main/java/gg/echelon/donshot/
  game/       Heroes, Cards, Decks, HeroCards, Ults, Match, GameManager,
              Combat, Upgrades, BotEntity          (10 fichiers)
  item/       1 fichier
  network/    28 payloads client↔serveur           ← le plus gros bloc
  data/       3 fichiers
src/client/java/gg/echelon/donshot/client/
  20 écrans   Shop, Hero, Collection, Upgrade, Missions, Coop, Leagues,
              MatchEnd, CardPick, ChestOpen, Title, Pause, Options, Keybinds
  AmmoHud, ClientState, DeckStore, CollectionStore, HeadCache, DiscordRPC
  fx/ mixin/ render/
```

Le poids est dans le **réseau** (28 classes) et les **écrans** (20) : c'est un
jeu de match en ligne, pas un bac à sable. La logique de partie tient en 10
fichiers.

---

## LA différence avec Harbor : le rendu de l'UI

C'est le point à comprendre avant de toucher au code.

| | Harbor | Don Shot |
|---|---|---|
| moteur d'UI | **shader SDF maison** (`harbor_rrect`) | **aucun shader custom** |
| primitives | `stamp()`, `key()`, `toon()`… | `ctx.fill` (223×), `fillGradient` (30×), `drawTexture` (30×) |
| formes | coins chanfreinés, poinçon, hachure, grain | **rectangles pleins** |
| helpers partagés | `HarborShaders` / `HarborUi` / `HarborLayout` | **aucun** — chaque écran dessine seul |
| DA | « timbre / risograph », teal | à-plats verts |
| écrans | 36, dont 26 via `folder()` | 20, indépendants |

**Conséquence pratique :** dans Harbor, modifier `HarborUi.folder()` rebascule 26
écrans d'un coup. Dans Don Shot, **il n'y a pas de levier** — un changement de
DA doit être appliqué écran par écran, 20 fois.

**Ne pas** copier le moteur de Harbor dans Don Shot sans y réfléchir : il
faudrait porter le shader, ses 14 uniforms et ses pièges. C'est faisable (même
loader, même version MC, même arborescence) mais ce n'est pas un copier-coller.

### Palette Don Shot

```
#54E63C  vert principal (accent)
#EAFFE8  texte clair
#E6B23C  or / valeurs
#2FA84C  vert sombre
#06180A  fond
#0A0E11  fond neutre
#AACCC0  texte secondaire (souvent en 0x88 / 0x99 d'alpha)
```

---

## Ce que les deux mods partagent

- Loader Fabric, MC 1.21.1, Java 21, Gradle avec wrapper inclus
- Convention `gg.echelon.<projet>`, séparation `src/main` (serveur) / `src/client`
- Mixins déclarés dans deux configs (`<projet>.mixins.json` et `.client.mixins.json`)
- Publication par le **même** script : `echelon-launchers/publish.sh`
- Chacun son launcher dédié, plus un launcher universel commun

---

## Chantiers / inconnues

- **Le serveur `66.70.176.150:25567` n'a jamais été inspecté** dans ce contexte :
  ni ses accès SSH, ni son hébergement, ni sa procédure de déploiement. À
  documenter avant toute mise en production.
- Pas de fiche de DA écrite pour Don Shot (contrairement à Harbor).
