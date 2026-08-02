# Textures CoinZ

| fichier | dimensions | rôle |
|---|---|---|
| `coinz.png` | 3731 × 1981 | panneau + wordmark graffiti (écran CoinZ) |
| `coin.png` | 1024 × 1024 | **source** de l'icône de la monnaie (pièce 3D, clé en relief) |
| `coin-128.png` | 128 × 128 | **dérivé servi en jeu** (`CoinIcon`) |

## Pourquoi un dérivé 128 et pas la source 1024

L'icône s'affiche entre **9 et 16 px** (soldes, prix, bandeau de remerciement).
Charger la source 1024² coûterait ~4 Mo de VRAM (+ ses mipmaps) pour une image
qui n'occupe jamais plus de 16 px — sans aucun gain visible.

Le dérivé n'est pas une simple réduction : la source est **majoritairement
transparente** (le disque n'occupe que la boîte alpha `x 238…785 · y 229…786`,
548 × 558 px). Elle est donc **recadrée d'abord** sur un carré de 570 px centré
sur cette boîte, **puis** réduite à 128 — la pièce remplit le cadre et reste
lisible à 9 px. Ratio 1:1 conservé, aucune déformation.

Généré avec le même codec PNG Node pur que les dérivés du site
(cf. `echelon-store/public/img/README.md`) — les deux fichiers 128 px sont
identiques.

## Usage

`CoinIcon` (client) — **écrans et HUD uniquement**. En chat, fil d'infos,
toasts texte, logs et tooltips, le symbole `❖` (`CoinZ.SYMBOL`) reste en place :
on ne blit pas une texture dans une ligne de texte.
