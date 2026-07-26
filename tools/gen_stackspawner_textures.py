#!/usr/bin/env python3
"""Spawner custom Harbor : cage sombre + cœur d'énergie verte. 16x16.
Style maison : aplat + ombrage doux + biseau, zéro bruit."""
from PIL import Image, ImageDraw
import os

OUT_B = os.path.join(os.path.dirname(__file__),
                     "../src/main/resources/assets/harbor/textures/block")

# palette
DARK   = (26, 34, 40, 255)     # cage navy sombre 0x1A2228
DARK_L = (42, 54, 62, 255)     # biseau clair
DARK_D = (16, 22, 27, 255)     # biseau sombre 0x10161B (navy Harbor)
BAR    = (58, 74, 84, 255)     # barreaux
BAR_L  = (84, 104, 116, 255)
GREEN  = (90, 230, 140, 255)   # énergie Harbor 0x5AE68C
GREEN_D= (46, 150, 92, 255)
GREEN_L= (170, 255, 205, 255)
VOID   = (10, 16, 20, 255)     # fond du cœur


def new():
    im = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    return im, ImageDraw.Draw(im)


def bevel(d, x0, y0, x1, y1, base, light, dark):
    d.rectangle([x0, y0, x1, y1], fill=base)
    d.line([x0, y0, x1, y0], fill=light)
    d.line([x0, y0, x0, y1], fill=light)
    d.line([x0, y1, x1, y1], fill=dark)
    d.line([x1, y0, x1, y1], fill=dark)


def frame(d):
    """cadre biseauté sombre sur tout le bord."""
    bevel(d, 0, 0, 15, 15, DARK, DARK_L, DARK_D)


def side():
    im, d = new()
    frame(d)
    # fenêtre du cœur (fond void)
    d.rectangle([3, 3, 12, 12], fill=VOID)
    # barreaux verticaux de la cage
    for x in (5, 8, 11):
        d.line([x, 2, x, 13], fill=BAR)
        d.line([x - 1, 2, x - 1, 13], fill=BAR_L)
    # cœur d'énergie : losange vert lumineux au centre
    cx, cy = 8, 8
    for r, col in ((3, GREEN_D), (2, GREEN), (1, GREEN_L)):
        d.polygon([(cx, cy - r), (cx + r, cy), (cx, cy + r), (cx - r, cy)], fill=col)
    d.point((cx, cy), fill=(230, 255, 240, 255))
    im.save(f"{OUT_B}/stack_spawner_side.png")


def top():
    im, d = new()
    frame(d)
    # grille (vue du dessus de la cage)
    d.rectangle([3, 3, 12, 12], fill=VOID)
    for i in range(4, 13, 3):
        d.line([i, 3, i, 12], fill=BAR)
        d.line([3, i, 12, i], fill=BAR)
    # cœur vert vu de dessus
    cx, cy = 8, 8
    for r, col in ((2, GREEN_D), (1, GREEN)):
        d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=col)
    d.point((cx, cy), fill=GREEN_L)
    im.save(f"{OUT_B}/stack_spawner_top.png")


if __name__ == "__main__":
    side()
    top()
    print("stack_spawner textures ->", OUT_B)
