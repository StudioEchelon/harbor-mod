#!/usr/bin/env python3
"""Génère la texture 16x16 du Livre émeraude (aplat + ombrage doux + biseau)."""
from PIL import Image

# palette verte émeraude (aplat, ombrage doux, biseau clair)
COVER      = (23, 130, 82, 255)    # vert couverture
COVER_DARK = (16, 96, 61, 255)     # ombrage doux
COVER_LITE = (46, 170, 110, 255)   # biseau haut/gauche
SPINE      = (11, 66, 43, 255)     # tranche/reliure
PAGES      = (232, 226, 205, 255)  # papier
PAGES_DARK = (203, 195, 170, 255)
GEM        = (97, 219, 154, 255)   # gemme centrale
GEM_LITE   = (168, 245, 200, 255)
CLASP      = (215, 183, 90, 255)   # fermoir doré

def main(out):
    im = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    p = im.load()
    # corps du livre (couverture fermée, vue 3/4 comme le livre vanilla)
    for y in range(2, 14):
        for x in range(2, 14):
            p[x, y] = COVER
    # tranche de pages à droite
    for y in range(3, 13):
        p[13, y] = PAGES if y < 11 else PAGES_DARK
        p[12, y] = PAGES_DARK if y % 3 == 0 else PAGES
    # reliure à gauche
    for y in range(2, 14):
        p[2, y] = SPINE
        p[3, y] = COVER_DARK
    # biseau : lumière haut/gauche, ombre bas/droite
    for x in range(2, 14):
        p[x, 2] = COVER_LITE if x > 3 else SPINE
        p[x, 13] = COVER_DARK if x < 12 else PAGES_DARK
    for y in range(3, 13):
        p[11, y] = COVER_DARK if y > 9 else p[11, y]
    # fermoir doré
    for y in range(6, 10):
        p[2, y] = CLASP
        p[3, y] = CLASP
    # gemme émeraude au centre (losange)
    cx, cy = 7, 7
    for dx, dy in [(0, -2), (-1, -1), (0, -1), (1, -1), (-2, 0), (-1, 0), (0, 0), (1, 0), (2, 0),
                   (-1, 1), (0, 1), (1, 1), (0, 2)]:
        p[cx + dx, cy + dy] = GEM
    p[cx - 1, cy - 1] = GEM_LITE
    p[cx, cy - 2] = GEM_LITE
    im.save(out)
    print("ok:", out)

if __name__ == "__main__":
    main("src/main/resources/assets/harbor/textures/item/emerald_book.png")
