#!/usr/bin/env python3
"""Textures Ex Nihilo Harbor : aplat + ombrage doux + biseau, zéro bruit. 16x16."""
from PIL import Image, ImageDraw
import os

OUT_B = os.path.join(os.path.dirname(__file__), "../src/main/resources/assets/harbor/textures/block")
OUT_I = os.path.join(os.path.dirname(__file__), "../src/main/resources/assets/harbor/textures/item")


def new():
    im = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    return im, ImageDraw.Draw(im)


def bevel_rect(d, x0, y0, x1, y1, base, light, dark):
    """rectangle plein avec biseau haut/gauche clair, bas/droite sombre."""
    d.rectangle([x0, y0, x1, y1], fill=base)
    d.line([x0, y0, x1, y0], fill=light)
    d.line([x0, y0, x0, y1], fill=light)
    d.line([x0, y1, x1, y1], fill=dark)
    d.line([x1, y0, x1, y1], fill=dark)


# palettes
OAK = (162, 130, 78, 255); OAK_L = (185, 152, 98, 255); OAK_D = (128, 100, 58, 255); OAK_DD = (99, 76, 43, 255)
STONE = (126, 126, 126, 255); STONE_L = (148, 148, 148, 255); STONE_D = (100, 100, 100, 255); STONE_DD = (78, 78, 78, 255)
LAVA = (222, 105, 26, 255); LAVA_L = (247, 165, 62, 255)
WATER = (52, 108, 202, 255); WATER_L = (94, 148, 230, 255)
COMPOST = (96, 78, 40, 255); COMPOST_L = (118, 98, 54, 255)
DIRT = (121, 85, 58, 255); DIRT_L = (140, 101, 71, 255)


def plank_side(base, light, dark, darkest):
    """côté planches : 4 lattes horizontales biseautées."""
    im, d = new()
    for i, y in enumerate([0, 4, 8, 12]):
        bevel_rect(d, 0, y, 15, y + 3, base if i % 2 == 0 else tuple(max(0, c - 8) for c in base[:3]) + (255,), light, dark)
    d.line([0, 15, 15, 15], fill=darkest)
    return im


def sieve():
    # côté : cadre bois
    side = plank_side(OAK, OAK_L, OAK_D, OAK_DD)
    side.save(f"{OUT_B}/sieve_side.png")
    # top : cadre bois + grille
    im, d = new()
    bevel_rect(d, 0, 0, 15, 15, OAK, OAK_L, OAK_DD)
    d.rectangle([2, 2, 13, 13], fill=(58, 47, 30, 255))  # fond sombre sous la grille
    for i in range(3, 14, 2):  # grille fine
        d.line([i, 2, i, 13], fill=(205, 185, 140, 255))
        d.line([2, i, 13, i], fill=(184, 163, 118, 255))
    im.save(f"{OUT_B}/sieve_top.png")


def crucible(prefix, base, light, dark, darkest, fluid, fluid_l):
    side = plank_side(base, light, dark, darkest) if prefix == "wood_crucible" else None
    if side is None:
        im, d = new()
        bevel_rect(d, 0, 0, 15, 15, base, light, darkest)
        d.rectangle([0, 6, 15, 6], fill=dark)  # bande d'ombre douce
        d.rectangle([0, 11, 15, 11], fill=dark)
        side = im
    side.save(f"{OUT_B}/{prefix}_side.png")
    for lvl in range(5):
        im, d = new()
        bevel_rect(d, 0, 0, 15, 15, base, light, darkest)
        d.rectangle([2, 2, 13, 13], fill=tuple(max(0, c - 40) for c in base[:3]) + (255,))  # cuve creuse
        if lvl > 0:
            # le fluide "monte" : disque de plus en plus large et lumineux
            r = 2 + lvl * 2  # 4,6,8,10 px de large
            x0 = 8 - r // 2 - 1; x1 = 7 + r // 2 + 1
            d.rectangle([max(2, x0), max(2, x0), min(13, x1), min(13, x1)], fill=fluid)
            d.rectangle([max(3, x0 + 1), max(3, x0 + 1), min(12, x1 - 1), min(12, x1 - 1)], fill=fluid_l)
            d.rectangle([max(4, x0 + 2), max(4, x0 + 2), min(11, x1 - 2), min(11, x1 - 2)], fill=fluid)
        im.save(f"{OUT_B}/{prefix}_top_{lvl}.png")


def compost_barrel():
    plank_side(OAK, OAK_L, OAK_D, OAK_DD).save(f"{OUT_B}/compost_barrel_side.png")
    for lvl in range(6):
        im, d = new()
        bevel_rect(d, 0, 0, 15, 15, OAK, OAK_L, OAK_DD)
        d.rectangle([2, 2, 13, 13], fill=(74, 58, 36, 255))  # intérieur creux
        if 1 <= lvl <= 4:  # matière qui monte
            pad = 6 - lvl
            bevel_rect(d, 2 + pad // 2, 2 + pad // 2, 13 - pad // 2, 13 - pad // 2, COMPOST, COMPOST_L, (70, 56, 28, 255))
        elif lvl == 5:  # terre prête
            bevel_rect(d, 2, 2, 13, 13, DIRT, DIRT_L, (92, 63, 42, 255))
        im.save(f"{OUT_B}/compost_barrel_top_{lvl}.png")


def hammer(name, head, head_l, head_d):
    im, d = new()
    # manche diagonal
    for i in range(7):
        x = 4 + i; y = 8 + i
        if y < 15:
            d.rectangle([x, y, x + 1, y + 1], fill=(139, 105, 61, 255))
            d.point((x, y), fill=(165, 129, 80, 255))
    # tête massive en haut à droite
    bevel_rect(d, 6, 1, 13, 7, head, head_l, head_d)
    d.rectangle([9, 1, 10, 7], fill=head_l)  # reflet doux central
    im.save(f"{OUT_I}/{name}.png")


def pebble(name, base, light, dark):
    im, d = new()
    # petit galet arrondi centré
    d.rectangle([5, 7, 10, 11], fill=base)
    d.rectangle([4, 8, 11, 10], fill=base)
    d.line([5, 7, 9, 7], fill=light)
    d.line([4, 8, 4, 10], fill=light)
    d.line([6, 11, 10, 11], fill=dark)
    d.line([11, 8, 11, 10], fill=dark)
    im.save(f"{OUT_I}/{name}.png")


def dust():
    im, d = new()
    # petit tas de poudre beige, 3 étages doux
    beige = (214, 196, 158, 255); beige_l = (232, 217, 184, 255); beige_d = (183, 163, 126, 255)
    d.rectangle([3, 11, 12, 13], fill=beige)
    d.rectangle([5, 9, 10, 11], fill=beige)
    d.rectangle([7, 8, 8, 9], fill=beige_l)
    d.line([3, 13, 12, 13], fill=beige_d)
    d.line([5, 9, 10, 9], fill=beige_l)
    im.save(f"{OUT_I}/dust.png")


if __name__ == "__main__":
    os.makedirs(OUT_B, exist_ok=True); os.makedirs(OUT_I, exist_ok=True)
    sieve()
    crucible("crucible", STONE, STONE_L, STONE_D, STONE_DD, LAVA, LAVA_L)
    crucible("wood_crucible", OAK, OAK_L, OAK_D, OAK_DD, WATER, WATER_L)
    compost_barrel()
    hammer("hammer_wood", (162, 130, 78, 255), (185, 152, 98, 255), (128, 100, 58, 255))
    hammer("hammer_stone", STONE, STONE_L, STONE_DD)
    hammer("hammer_iron", (216, 216, 216, 255), (238, 238, 238, 255), (168, 168, 168, 255))
    hammer("hammer_diamond", (98, 219, 214, 255), (146, 240, 235, 255), (62, 172, 168, 255))
    pebble("pebble_stone", STONE, STONE_L, STONE_DD)
    pebble("pebble_andesite", (136, 136, 140, 255), (158, 158, 162, 255), (104, 104, 108, 255))
    pebble("pebble_diorite", (207, 207, 209, 255), (228, 228, 230, 255), (168, 168, 172, 255))
    pebble("pebble_granite", (159, 110, 90, 255), (181, 132, 110, 255), (124, 84, 67, 255))
    dust()
    print("ok")
