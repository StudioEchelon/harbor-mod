# Harbor — dossier de passation

Contexte pour reprendre le développement. Écrit pour être lu par un assistant qui
n'a **aucun** historique de ce projet.

---

## 1. Ce que c'est

**Harbor** = « Raft × Sea of Thieves », mod Minecraft **Fabric 1.21.1**, Java 21, en
français. Studio Echelon. Deux générations coexistent :

| | techno | dossier | état |
|---|---|---|---|
| **Harbor V2** | mod Fabric (client+serveur) | `harbor-mod/` | **actif, c'est celui-ci** |
| Harbor V1 | plugin Paper | `harbor-core/` | ancienne génération |

Autres projets du réseau inclus : `Peon/` (plugin idle-miner Paper), `MagnaBot/`
(faux joueurs, basé Citizens), `harbor-launcher/` (launcher Python autonome).

Le jeu se lance **sans launcher Minecraft** : `harbor-launcher/launcher.py`
télécharge MC + Fabric + Java 21 tout seul, puis le mod.

---

## 2. Build et déploiement (le point le plus important)

```bash
cd harbor-mod
./gradlew build -x test -q          # -> build/libs/harbor-1.0.0.jar
```

⚠️ **`harbor-mod` n'est PAS un dépôt git.** Pas de remote, pas de CI. Le seul
historique est le disque local. Sauvegarder avant toute refonte.

### Publier aux joueurs

```bash
cd echelon-launchers
./publish.sh harbor ~/test/harbor-mod/build/libs/harbor-1.0.0.jar 1.1.64
```

Script officiel — ne pas bricoler à la main. Il écrit un `manifest.json`
(version + sha256) dans une **GitHub Release** du dépôt
`StudioEchelon/echelon-launchers`, tag `harbor`. Les launchers des joueurs
comparent la version au lancement et retéléchargent si besoin. Le script préserve
`launcher_version` : ne jamais l'écraser.

Vérifier après publication (le CDN GitHub met en cache, l'API est la vérité) :

```bash
gh release download harbor -R StudioEchelon/echelon-launchers -p manifest.json -O - 
```

### Déployer sur le serveur

Le serveur tourne dans un **conteneur Pterodactyl**. Pas de git, pas de panel API :
accès SSH par clé + `sudo` sans mot de passe.

```bash
V=/var/lib/pterodactyl/volumes/<UUID>          # voir ACCES-PRIVE.md
scp harbor-1.0.0.jar ubuntu@<IP>:/tmp/harbor-new.jar
ssh ubuntu@<IP> "sudo cp \$V/mods/harbor.jar /tmp/harbor-backup.jar
                 sudo cp /tmp/harbor-new.jar \$V/mods/harbor.jar
                 sudo chown pterodactyl:pterodactyl \$V/mods/harbor.jar
                 sudo docker restart <UUID>"
```

**Toujours** : sauvegarder l'ancien jar, vérifier le sha256 en place, et
**vérifier que 0 joueur est connecté avant de redémarrer** (ping du protocole MC,
ou `docker logs`). Des joueurs réels sont dessus.

Le serveur et le launcher doivent porter **le même sha256**, sinon désynchro.

---

## 3. Direction artistique — « timbre / risograph »

C'est le chantier en cours et il est **fortement contraint**. Tout est vectoriel,
calculé par un fragment shader. Aucune texture d'UI.

### Le shader unique

`src/main/resources/assets/harbor/shaders/core/harbor_rrect.fsh` — un rectangle
SDF antialiasé au pixel écran, piloté par uniforms. Java : `HarborShaders`.

| uniform | effet |
|---|---|
| `URadius` / `UChamfer` | coins ronds **ou** chanfreinés (chanfrein = la DA actuelle) |
| `UToon` | material logo : contour dérivé, biseau éclairé par le gradient du SDF |
| `UHachure` | lignes gravées horizontales (taille-douce) |
| `UPunch` | poinçon : **perce réellement l'alpha** (période, rayon) |
| `UNoise` | grain riso plein écran (mouchetures signées) |
| `UHalftone` | demi-ton : module la **couleur** |
| `UScreen` | trame en voile : porte la trame dans l'**alpha** → seule façon de tramer une image |

API Java : `stamp()` (panneau), `key()` (touche chanfreinée), `toon()`,
`screen()`, `halftone()`, `vignette()`, `risoGrain()`.

### Pièges vérifiés, à ne pas rejouer

1. **Un uniform garde sa valeur du draw précédent.** Tout nouvel uniform doit être
   écrit à **chaque** appel de `rrect`, sinon tout l'écran hérite du material du
   dernier élément dessiné.
2. **Jamais d'ombre portée derrière une surface poinçonnée.** Le poinçon perce
   l'alpha : l'ombre se voit à travers chaque trou → demi-disques noirs. Une
   impression ne projette pas d'ombre de toute façon.
3. **Le fond d'un dossier doit rester SOMBRE.** Tous les écrans écrivent en clair
   dessus (crème, pâle, vert, or). Un teal moyen (`#2AA88C`) fait tomber ces
   quatre couleurs entre 1,6:1 et 2,5:1 — illisible. Un ton moyen est le pire fond
   possible : ni le clair ni le sombre n'y tient.
4. **Les couleurs de rareté de Minecraft sont indépassables.** `#AA00AA` (épique)
   plafonne à **3,29:1 même sur du noir pur**. Sur un fond teal franc il tombe à
   1,4:1. D'où le corps d'infobulle très sombre `#061F19`. Pour porter la rareté
   proprement, utiliser un **liseré de surface**, pas la couleur du texte.
5. `ScreenEvents.AFTER_INIT` refire sur la **même instance** d'écran à chaque
   redimensionnement → garder un `WeakHashMap` des écrans déjà équipés, sinon les
   listeners s'empilent (grain cumulé). Voir `RisoOverlay`.
6. `embossTop`/`embossInset` coûtent ~10 quads et dessinent des **bandes droites**
   qui débordent des coins chanfreinés. Préférer `stamp()`/`key()` : 1 quad.

### Palette (source de vérité : `HarborUi`, `HarborLayout`)

```
corps de dossier   #0F5244   (CYAN/CYAN_DARK — noms historiques, valeurs teal)
languette inactive #0A3A30
accent teal        #2AA88C   ← accents seulement, JAMAIS un fond
ocre (actions)     #C08A3E
crème (texte)      #F3EEE3
encre              #17130E
signal (avarie)    #B0483A   rationné : perte/dégât, jamais un bouton
épique             #7A4FB8
infobulle / waila  #061F19
voiles internes    noir translucide (PANEL_BG, SLOT_BG) — neutres exprès, pour
                   marcher aussi sur les dossiers or/orange
```

### Le levier à connaître

**26 des 36 écrans passent par `HarborUi.folder()`**, dont 21 en `CYAN`. Changer
`folder()` ou les constantes `CYAN`/`CYAN_DARK` rebascule tout le kit d'un coup,
sans toucher un seul écran. C'est comme ça que la DA a été déployée.

### Polices

`assets/harbor/font/` — providers JSON :
- `harbor:smooth` → `zalando.ttf` (Medium) — texte courant
- `harbor:bold` → `zalando_bold.ttf` (Bold) — libellés d'action
- `harbor:title` → `glofin.ttf` — titres display

⚠️ `bold.json` **dérive de `smooth.json`** pour conserver les 96 bitmaps emoji.
Un provider bold créé de zéro casserait les libellés contenant des emoji
(`🗺 ZONE MAP`). ⚠️ `inter.ttf` est un doublon octet-pour-octet de
`zalando_bold.ttf`, mal nommé — ce n'est pas Inter, il peut être supprimé.

---

## 4. Façon de travailler attendue

- **Mesurer, pas estimer.** Les contrastes se calculent (WCAG), la géométrie du
  poinçon se simule, le GLSL se valide (`brew install glslang` →
  `glslangValidator fichier.frag`). Plusieurs bugs de cette DA ont été trouvés
  comme ça, et plusieurs de mes propres tests se sont révélés faux avant le code.
- **Ne jamais annoncer un rendu comme validé sans l'avoir vu.** Un serveur qui
  démarre sans erreur ne prouve rien sur l'affichage : le shader est **client**.
- **Composants partagés = effet de bord global.** `HarborUi`, `HarborLayout`,
  `HarborShaders` sont utilisés par les 36 écrans. Une retouche y touche tout.
- Réponses **courtes**, en français, à l'os. L'auteur est TDAH : bullets, gras,
  une question à la fois.
- Convention du réseau (sur les projets Maven, pas sur harbor-mod) : `mvn package`
  déclenche commit + push GitHub automatique via `autopush.sh`.

---

## 5. Où regarder en premier

```
harbor-mod/src/client/java/gg/echelon/harbor/client/
  HarborShaders.java      le moteur SDF + tous les materials
  HarborUi.java           palette, folder(), fonte, onglets
  HarborLayout.java       button(), rowBg(), slots, tokens d'espacement
  RisoOverlay.java        grain riso global (ScreenEvents)
  *Screen.java            36 écrans
  mixin/                  tooltips vanilla, chat, toasts, HUD
harbor-mod/src/main/resources/assets/harbor/shaders/core/
  harbor_rrect.fsh/.json  LE shader + déclaration des uniforms
```

---

## 6. Chantiers ouverts

- `/voyages` : la 3ᵉ carte de la liste est **coupée** par le bord bas, et aucune
  affordance de défilement (ni masque de fondu ni scrollbar).
- Le panneau « EN COURS » est à hauteur fixe → aux 2/3 vide avec 3 items.
- Deux boutons « MAP LOCKED » traités différemment pour le même état.
- `ScoreboardHud`, `OceanEventHud`, `TpRequestHud` encore sur l'ancienne DA.
- Rien de la DA n'a été testé aux échelles GUI 1× / 3× / 4×.
