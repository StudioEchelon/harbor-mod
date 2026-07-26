#!/usr/bin/env python3
"""Textures noix de coco Harbor — 16x16, aplats + ombrage doux + biseau.

whole_coconut : noix entière brune fibreuse (lançable)
coconut_milk  : petite fiole de lait de coco blanc cassé
"""
from PIL import Image, ImageDraw
import os

OUT = os.path.join(os.path.dirname(__file__), "..",
                   "src/main/resources/assets/harbor/textures/item")

def shade(c, f):
    return tuple(max(0, min(255, int(v * f))) for v in c[:3]) + (255,)

HUSK = (124, 82, 46, 255)
HUSK_D = (86, 55, 30, 255)
HUSK_L = (166, 116, 68, 255)
FIBER = (146, 100, 58, 255)
MEAT = (245, 240, 228, 255)
MILK = (238, 234, 222, 255)
GLASS = (176, 198, 196, 255)
CORK = (150, 112, 62, 255)

# ── noix entière ─────────────────────────────────────────────────────
img = Image.new("RGBA", (16, 16))
d = ImageDraw.Draw(img)
# sphère un peu ovale : aplat + biseau clair haut-gauche, ombre bas-droite
d.ellipse([2, 2, 13, 14], fill=HUSK)
d.ellipse([3, 3, 12, 12], fill=FIBER)
d.ellipse([4, 4, 10, 10], fill=HUSK_L)
d.ellipse([5, 5, 9, 9], fill=shade(HUSK_L, 1.08))
# ombre douce en bas-droite (arc, pas de bruit)
d.arc([2, 2, 13, 14], start=300, end=140, fill=HUSK_D, width=2)
# contour foncé net
d.ellipse([2, 2, 13, 14], outline=shade(HUSK_D, 0.75))
# les 3 « yeux » de la coco
for px, py in ((6, 5), (8, 5), (7, 7)):
    d.point((px, py), fill=shade(HUSK_D, 0.65))
# fibres verticales discrètes (traits pleins, pas de dithering)
for fx in (5, 8, 11):
    d.line([fx, 5, fx, 12], fill=shade(FIBER, 0.88))
img.save(os.path.join(OUT, "whole_coconut.png"))

# ── lait de coco (fiole) ─────────────────────────────────────────────
img = Image.new("RGBA", (16, 16))
d = ImageDraw.Draw(img)
# col
d.rectangle([6, 3, 9, 5], fill=GLASS)
d.rectangle([6, 3, 6, 5], fill=shade(GLASS, 1.18))
d.rectangle([9, 3, 9, 5], fill=shade(GLASS, 0.74))
# bouchon
d.rectangle([6, 2, 9, 2], fill=CORK)
d.point((6, 2), fill=shade(CORK, 1.2))
# panse
d.ellipse([3, 5, 12, 14], fill=GLASS)
d.ellipse([4, 7, 11, 13], fill=MILK)
d.ellipse([5, 8, 8, 11], fill=shade(MEAT, 1.0))
# ombre de panse
d.arc([3, 5, 12, 14], start=310, end=120, fill=shade(GLASS, 0.7), width=1)
d.ellipse([3, 5, 12, 14], outline=shade(GLASS, 0.55))
# reflet en biseau
d.line([5, 7, 5, 10], fill=(255, 255, 255, 210))
img.save(os.path.join(OUT, "coconut_milk.png"))
print("ok")
