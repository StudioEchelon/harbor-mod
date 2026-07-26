#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Génère les atlas de coffre 64x64 pour les coffres-minerais Harbor.

Le modèle de coffre vanilla (single chest) mappe base/couvercle/loquet sur un
atlas 64x64. On remplit tout l'atlas avec la texture <gem>_block.png tuilée
(16x16 -> 64x64), puis on marque légèrement le loquet (face avant du cuboid
"lock", UV x1..3 / y1..5) d'un ton plus sombre pour qu'il reste lisible.

Sortie : assets/harbor/textures/entity/chest/ore/<gem>.png (6 fichiers).
Lance : python3 tools/gen_ore_chest_atlas.py
"""
import os
from PIL import Image

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
BLOCK_DIR = os.path.join(ROOT, "src/main/resources/assets/harbor/textures/block")
OUT_DIR = os.path.join(ROOT, "src/main/resources/assets/harbor/textures/entity/chest/ore")

# minerai -> texture source (echelonium n'a pas de _block, on prend _ore)
GEMS = {
    "larimar": "larimar_block.png",
    "rhodonite": "rhodonite_block.png",
    "malachite": "malachite_block.png",
    "amber": "amber_block.png",
    "sphene": "sphene_block.png",
    "echelonium": "echelonium_ore.png",
}

ATLAS = 64


def tile(src: Image.Image, size: int) -> Image.Image:
    """Tuile une petite texture jusqu'à couvrir un carré size x size."""
    src = src.convert("RGBA")
    w, h = src.size
    out = Image.new("RGBA", (size, size))
    for y in range(0, size, h):
        for x in range(0, size, w):
            out.paste(src, (x, y))
    return out


def shade_latch(img: Image.Image):
    """Assombrit légèrement la face avant du loquet pour la faire ressortir."""
    px = img.load()
    # face avant du cuboid lock (UV origine 0,0 ; profondeur 1 ; largeur 2 ; hauteur 4)
    # -> pixels x in [1,3), y in [1,5)
    for y in range(1, 5):
        for x in range(1, 3):
            r, g, b, a = px[x, y]
            px[x, y] = (int(r * 0.55), int(g * 0.55), int(b * 0.55), a)


def main():
    os.makedirs(OUT_DIR, exist_ok=True)
    for gem, fname in GEMS.items():
        src_path = os.path.join(BLOCK_DIR, fname)
        src = Image.open(src_path)
        atlas = tile(src, ATLAS)
        shade_latch(atlas)
        out_path = os.path.join(OUT_DIR, gem + ".png")
        atlas.save(out_path)
        print("écrit", out_path)


if __name__ == "__main__":
    main()
