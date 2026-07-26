#!/usr/bin/env python3
"""Textures munitions Harbor — 16x16, aplats + ombrage doux + biseau (pas de bruit).

light_bullets : 3 balles fines laiton clair
heavy_bullets : 2 grosses balles laiton foncé/plomb
cartridges    : 2 cartouches rouges à culot laiton
"""
from PIL import Image, ImageDraw
import os

OUT = os.path.join(os.path.dirname(__file__), "..",
                   "src/main/resources/assets/harbor/textures/item")

def shade(c, f):
    return tuple(max(0, min(255, int(v * f))) for v in c[:3]) + (255,)

def bullet(d, x, y, w, h, tip, body):
    """balle verticale : pointe + corps, ombrage doux gauche->droite + biseau."""
    tip_h = max(2, h // 3)
    # corps
    d.rectangle([x, y + tip_h, x + w - 1, y + h - 1], fill=body)
    # colonne claire (biseau gauche) / sombre (droite)
    d.rectangle([x, y + tip_h, x, y + h - 1], fill=shade(body, 1.25))
    d.rectangle([x + w - 1, y + tip_h, x + w - 1, y + h - 1], fill=shade(body, 0.72))
    # culot
    d.rectangle([x, y + h - 1, x + w - 1, y + h - 1], fill=shade(body, 0.6))
    # pointe
    for i in range(tip_h):
        inset = int(round((tip_h - 1 - i) * (w / 2 - 0.5) / max(1, tip_h - 1)))
        d.rectangle([x + inset, y + i, x + w - 1 - inset, y + i], fill=tip)
    d.point((x + w // 2 - 1, y + 1), fill=shade(tip, 1.3))

BRASS = (214, 175, 84, 255)
BRASS_D = (168, 128, 58, 255)
LEAD = (120, 122, 130, 255)
RED = (196, 70, 56, 255)

img = Image.new("RGBA", (16, 16))
d = ImageDraw.Draw(img)
bullet(d, 2, 4, 3, 10, LEAD, BRASS)
bullet(d, 7, 3, 3, 11, LEAD, BRASS)
bullet(d, 12, 5, 3, 9, LEAD, BRASS)
img.save(os.path.join(OUT, "light_bullets.png"))

img = Image.new("RGBA", (16, 16))
d = ImageDraw.Draw(img)
bullet(d, 2, 2, 5, 12, LEAD, BRASS_D)
bullet(d, 9, 3, 5, 11, LEAD, BRASS_D)
img.save(os.path.join(OUT, "heavy_bullets.png"))

img = Image.new("RGBA", (16, 16))
d = ImageDraw.Draw(img)
for x, y in ((2, 3), (9, 4)):
    w, h = 5, 11
    # corps rouge
    d.rectangle([x, y, x + w - 1, y + h - 4], fill=RED)
    d.rectangle([x, y, x, y + h - 4], fill=shade(RED, 1.25))
    d.rectangle([x + w - 1, y, x + w - 1, y + h - 4], fill=shade(RED, 0.7))
    # sommet
    d.rectangle([x + 1, y, x + w - 2, y], fill=shade(RED, 0.85))
    # culot laiton
    d.rectangle([x, y + h - 3, x + w - 1, y + h - 1], fill=BRASS)
    d.rectangle([x, y + h - 3, x, y + h - 1], fill=shade(BRASS, 1.2))
    d.rectangle([x + w - 1, y + h - 3, x + w - 1, y + h - 1], fill=shade(BRASS, 0.7))
    # amorce
    d.point((x + w // 2, y + h - 2), fill=shade(BRASS, 0.6))
img.save(os.path.join(OUT, "cartridges.png"))
print("ok ->", OUT)
