#!/usr/bin/env python3
"""
Genere les VRAIES textures des 10 sets d'armure Harbor "autres" (hors gemmes),
avec le MEME traitement que recolor_harbor.py :
  - icones d'item 64x64 recolorees (colorize luminance -> teinte, ombrage preserve)
  - la texture de rendu 3D portee (textures/entity/armor/<set>.png, format biped 64x64)

Rendu : chaque set est rendu par un ArmorRenderer custom (HarborArmorRender.java)
qui construit une silhouette en cubes + echantillonne textures/entity/armor/<set>.png
avec TexturedModelData.of(data, 64, 64). La texture portee est donc un skin biped
64x64 : on la genere comme un remplissage OMBRE (degrade vertical + micro-grain +
occlusion des bords) teinte a la couleur du set -> pas d'aplat mort, coherent avec
le style colorize des gemmes.

Bases sources (dataset echelon-lora, icones 512px helmet/chestplate/leggings/boots) :
chaque set Harbor pointe vers une base d'armure du dataset (silhouette) puis est
recolore vers une couleur distincte crediblement liee a son theme.

Idempotent : reecrit toujours les memes fichiers.
"""
import os
import sys

from PIL import Image, ImageDraw

# reutilise la METHODE de recolor des gemmes
sys.path.insert(0, os.path.dirname(__file__))
from recolor_harbor import colorize_luminance, load, save_icon, mix  # noqa: E402

DATASET = "/Users/thomaslansade/test/echelon-lora-dataset"
ASSETS = "/Users/thomaslansade/test/harbor-mod/src/main/resources/assets/harbor"
ITEM_DIR = os.path.join(ASSETS, "textures/item")
ENTITY_ARMOR_DIR = os.path.join(ASSETS, "textures/entity/armor")

PIECES = ["helmet", "chestplate", "leggings", "boots"]

# set Harbor -> (base dataset, couleur cible RGB, theme)
SETS = {
    "sailcloth":    ("titane",     (0xE8, 0xDF, 0xC8)),  # etoffe de voile : beige toile
    "sharkskin":    ("acanthite",  (0x5E, 0x73, 0x85)),  # peau de requin : gris bleu
    "lanternscale": ("pyroxene",   (0xE3, 0x9A, 0x2B)),  # ecaille-lanterne : ambre
    "coral":        ("anubis",     (0xE8, 0x6A, 0x7A)),  # corail : rose-orange
    "turtleshell":  ("paradite",   (0x6E, 0x9E, 0x48)),  # carapace : vert olive
    "abyssbone":    ("erythrite",  (0xB8, 0xC2, 0xD4)),  # os des abysses : os / bleu nuit
    "bronze":       ("cyrus",      (0xB0, 0x70, 0x38)),  # metal repeche : bronze
    "krakenplate":  ("adamantium", (0x5A, 0x3A, 0x78)),  # kraken : violet-encre
    "captain":      ("titane",     (0x28, 0x49, 0x7A)),  # capitaine : bleu marine
    "wetsuit":      ("acanthite",  (0x2A, 0x2E, 0x34)),  # combinaison : noir
}


def shaded_fill(target, size=64):
    """Skin biped 64x64 opaque : degrade vertical + occlusion des bords + grain,
    teinte a `target`. Pas d'aplat : le rendu 3D porte lit du volume."""
    import random
    top = mix(target, (255, 255, 255), 0.28)   # haut eclaire
    bottom = mix(target, (0, 0, 0), 0.42)       # bas dans l'ombre
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    px = img.load()
    rnd = random.Random(hash(target) & 0xFFFFFFFF)
    for y in range(size):
        t = y / (size - 1)
        base = mix(top, bottom, t)
        for x in range(size):
            # micro-grain deterministe + leger assombrissement des bords de tuiles 8px
            g = rnd.randint(-8, 8)
            edge = -10 if (x % 8 == 0 or y % 8 == 0) else 0
            r = max(0, min(255, base[0] + g + edge))
            gr = max(0, min(255, base[1] + g + edge))
            b = max(0, min(255, base[2] + g + edge))
            px[x, y] = (r, gr, b, 255)
    return img


def main():
    os.makedirs(ITEM_DIR, exist_ok=True)
    os.makedirs(ENTITY_ARMOR_DIR, exist_ok=True)

    count = 0
    for set_id, (base, color) in SETS.items():
        # 1) icones d'item 64x64 recolorees, une par piece
        for piece in PIECES:
            src = os.path.join(DATASET, f"{base}_{piece}.png")
            out = os.path.join(ITEM_DIR, f"{set_id}_{piece}.png")
            save_icon(load(src), color, out)
            count += 1
        # 2) texture de rendu 3D portee (biped 64x64) — ombree
        shaded_fill(color).save(os.path.join(ENTITY_ARMOR_DIR, f"{set_id}.png"))
        count += 1

    print(f"OK - {count} textures generees ({len(SETS)} sets)")


if __name__ == "__main__":
    main()
