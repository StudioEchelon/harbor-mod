#!/usr/bin/env python3
"""Génère textures 16x + JSON (models/blockstates/loot/recipes/lang/tags)
pour les 5 sets de gemmes Harbor : larimar, rhodonite, malachite, amber, sphene.
Style : aplat propre + ombrage doux + biseau, pas de bruit/dithering."""

import json, os, random
from PIL import Image, ImageDraw

ROOT = os.path.join(os.path.dirname(__file__), "..", "src", "main", "resources")
ASSETS = os.path.join(ROOT, "assets", "harbor")
DATA = os.path.join(ROOT, "data", "harbor")
TAGS = os.path.join(ROOT, "data", "minecraft", "tags", "block")

# (id, nom FR, (sombre, base, clair, très clair))
MATS = [
    ("larimar",   "Larimar",   ((22, 96, 128), (64, 182, 210), (140, 224, 234), (200, 245, 248))),
    ("rhodonite", "Rhodonite", ((142, 36, 82), (228, 84, 142), (246, 158, 194), (252, 208, 226))),
    ("malachite", "Malachite", ((10, 62, 40),  (22, 128, 80),  (78, 190, 130),  (150, 226, 178))),
    ("amber",     "Ambre",     ((158, 78, 8),  (238, 148, 38), (250, 196, 104), (255, 228, 168))),
    ("sphene",    "Sphène",    ((150, 112, 8), (230, 186, 40), (248, 222, 110), (255, 242, 180))),
]

STONE = {"D": (96, 96, 96), "B": (126, 126, 126), "L": (150, 150, 150)}


def img16():
    return Image.new("RGBA", (16, 16), (0, 0, 0, 0))


def px(im, x, y, c):
    if 0 <= x < im.width and 0 <= y < im.height:
        im.putpixel((x, y), c + (255,))


def save(im, *path):
    p = os.path.join(ASSETS, "textures", *path)
    os.makedirs(os.path.dirname(p), exist_ok=True)
    im.save(p)


# ── blocs ────────────────────────────────────────────────────────────
def stone_base(rnd):
    im = Image.new("RGBA", (16, 16), STONE["B"] + (255,))
    d = ImageDraw.Draw(im)
    # gros pans plats de pierre, pas de bruit
    for _ in range(5):
        x, y = rnd.randint(0, 12), rnd.randint(0, 12)
        w, h = rnd.randint(3, 6), rnd.randint(2, 4)
        d.rectangle([x, y, x + w, y + h], fill=STONE["L"] + (255,))
    for _ in range(4):
        x, y = rnd.randint(0, 12), rnd.randint(0, 12)
        w, h = rnd.randint(2, 5), rnd.randint(1, 3)
        d.rectangle([x, y, x + w, y + h], fill=STONE["D"] + (255,))
    return im


def ore_tex(pal, seed):
    rnd = random.Random(seed)
    im = stone_base(rnd)
    dark, base, light, xlight = pal
    # 4 veines : petit losange biseauté
    spots = [(3, 3), (10, 4), (4, 10), (11, 11)]
    for cx, cy in spots:
        px(im, cx, cy, light)
        px(im, cx + 1, cy, base)
        px(im, cx, cy + 1, base)
        px(im, cx + 1, cy + 1, dark)
        px(im, cx - 1, cy, dark)
        px(im, cx, cy - 1, xlight)
    return im


def block_tex(pal):
    dark, base, light, xlight = pal
    im = Image.new("RGBA", (16, 16), base + (255,))
    d = ImageDraw.Draw(im)
    # biseau externe
    d.line([(0, 0), (15, 0)], fill=xlight + (255,))
    d.line([(0, 0), (0, 15)], fill=light + (255,))
    d.line([(15, 0), (15, 15)], fill=dark + (255,))
    d.line([(0, 15), (15, 15)], fill=dark + (255,))
    # tuile centrale biseautée
    d.rectangle([3, 3, 12, 12], fill=base + (255,))
    d.line([(3, 3), (12, 3)], fill=light + (255,))
    d.line([(3, 3), (3, 12)], fill=light + (255,))
    d.line([(12, 4), (12, 12)], fill=dark + (255,))
    d.line([(4, 12), (12, 12)], fill=dark + (255,))
    d.rectangle([6, 6, 9, 9], fill=light + (255,))
    px(im, 6, 6, xlight[:3])
    return im


# ── items ────────────────────────────────────────────────────────────
def gem_tex(pal):
    dark, base, light, xlight = pal
    im = img16()
    # losange facetté
    for y in range(3, 13):
        w = 6 - abs(y - 8) if y <= 8 else 6 - abs(y - 8)
        w = max(1, 6 - abs(y - 8))
        for x in range(8 - w, 8 + w):
            c = base
            if x < 8 and y < 8: c = light
            if x >= 8 and y >= 8: c = dark
            px(im, x, y, c)
    # arête + éclat
    for y in range(3, 13):
        w = max(1, 6 - abs(y - 8))
        px(im, 8 - w, y, dark)
        px(im, 8 + w - 1, y, dark)
    px(im, 6, 5, xlight); px(im, 7, 4, xlight)
    return im


def raw_tex(pal):
    dark, base, light, _ = pal
    im = img16()
    d = ImageDraw.Draw(im)
    # caillou irrégulier, aplats
    d.polygon([(4, 3), (11, 2), (14, 7), (12, 13), (5, 13), (2, 8)], fill=base + (255,))
    d.polygon([(5, 4), (9, 3), (8, 7), (5, 8)], fill=light + (255,))
    d.polygon([(9, 9), (12, 8), (11, 12), (7, 12)], fill=dark + (255,))
    # contour
    for x, y in [(4, 3), (11, 2), (14, 7), (12, 13), (5, 13), (2, 8)]:
        px(im, x, y, dark)
    return im


WOOD_D, WOOD_B = (94, 62, 28), (140, 96, 48)


def draw_grid(grid, colors):
    im = img16()
    for y, row in enumerate(grid):
        for x, ch in enumerate(row):
            if ch in colors:
                px(im, x, y, colors[ch])
    return im


def tool_colors(pal):
    dark, base, light, xlight = pal
    return {"d": dark, "b": base, "l": light, "x": xlight, "W": WOOD_D, "w": WOOD_B}


SWORD = [
    "..............l.",
    ".............lb.",
    "............lb..",
    "...........lbd.",
    "..........lbd...",
    ".........lbd....",
    "........lbd.....",
    ".......lbd......",
    "..w...lbd.......",
    "...w.lbd........",
    "....wbd.........",
    "....ww..........",
    "...w..w.........",
    "..w.............",
    "................",
    "................",
]
PICKAXE = [
    "....dbbbbbd.....",
    "...dblllllbd....",
    "..db..www..bd...",
    "..b...w.w...b...",
    ".db..w...w..bd..",
    ".b...w...w...b..",
    ".b..w.....w..b..",
    "....w.....w.....",
    "...w.......w....",
    "...w.......w....",
    "..w.........w...",
    "..w.........w...",
    ".w...........w..",
    "................",
    "................",
    "................",
]
AXE = [
    "....dbbd........",
    "...dbllbd.......",
    "..dbl..wbd......",
    "..bl..w..b......",
    "..b...w..b......",
    "..db.w..bd......",
    "...dbwbbd.......",
    ".....w..........",
    "....w...........",
    "....w...........",
    "...w............",
    "...w............",
    "..w.............",
    "..w.............",
    ".w..............",
    "................",
]
SHOVEL = [
    ".....dbd........",
    "....dblbd.......",
    "....blllb.......",
    "....bllib.......",
    "....dblbd.......",
    ".....dwd........",
    ".....w..........",
    "....w...........",
    "....w...........",
    "...w............",
    "...w............",
    "..w.............",
    "..w.............",
    ".w..............",
    ".w..............",
    "................",
]
HOE = [
    "....dbbbd.......",
    "...dbfllbd......",
    "...d...www......",
    "........w.......",
    ".......w........",
    ".......w........",
    "......w.........",
    "......w.........",
    ".....w..........",
    ".....w..........",
    "....w...........",
    "....w...........",
    "...w............",
    "...w............",
    "..w.............",
    "................",
]
HELMET = [
    "................",
    "................",
    "................",
    "....dbbbbbd.....",
    "...dblllllbd....",
    "..dbllbbbllbd...",
    "..dblbbbbblbd...",
    "..dbbbbbbbbbd...",
    "..dbb.....bbd...",
    "..dbb.....bbd...",
    "..ddd.....ddd...",
    "................",
    "................",
    "................",
    "................",
    "................",
]
CHESTPLATE = [
    "................",
    "................",
    "..ddd.....ddd...",
    "..dbb.....bbd...",
    "..dbbd...dbbd...",
    "..dbbbbbbbbbd...",
    "..dblbbbbbbbd...",
    "..dbllbbbbbbd...",
    "..dbllbbbbbbd...",
    "..dblbbbbbbbd...",
    "..dbbbbbbbbbd...",
    "...dbbbbbbbd....",
    "................",
    "................",
    "................",
    "................",
]
LEGGINGS = [
    "................",
    "................",
    "...dbbbbbbbd....",
    "...dblllllbd....",
    "...dbbbbbbbd....",
    "...dbbd.dbbd....",
    "...dbbd.dbbd....",
    "...dbbd.dbbd....",
    "...dbbd.dbbd....",
    "...dbbd.dbbd....",
    "...dbbd.dbbd....",
    "...ddd...ddd....",
    "................",
    "................",
    "................",
    "................",
]
BOOTS = [
    "................",
    "................",
    "................",
    "................",
    "................",
    "...dbd...dbd....",
    "...dbd...dbd....",
    "...dlbd..dlbd...",
    "...dbbbd.dbbbd..",
    "...dbbbd.dbbbd..",
    "...ddddd.ddddd..",
    "................",
    "................",
    "................",
    "................",
    "................",
]


# ── layers d'armure (64x32) : silhouette vanilla simplifiée en aplats ─
def armor_layers(pal):
    dark, base, light, _ = pal

    def fill(d, box, c):
        d.rectangle(box, fill=c + (255,))

    # layer 1 : tête + torse + bras + bottes
    l1 = Image.new("RGBA", (64, 32), (0, 0, 0, 0))
    d = ImageDraw.Draw(l1)
    fill(d, (0, 8, 31, 15), base)      # tête côtés
    fill(d, (8, 0, 23, 7), light)      # tête haut/bas
    fill(d, (16, 20, 39, 31), base)    # torse
    fill(d, (16, 20, 39, 22), light)   # épaules
    fill(d, (40, 20, 55, 31), base)    # bras
    fill(d, (0, 20, 15, 31), dark)     # bottes (jambes zone basse)
    fill(d, (0, 16, 15, 19), light)    # dessus bottes/jambes
    fill(d, (40, 16, 55, 19), light)
    fill(d, (16, 16, 39, 19), light)

    # layer 2 : jambières
    l2 = Image.new("RGBA", (64, 32), (0, 0, 0, 0))
    d2 = ImageDraw.Draw(l2)
    fill(d2, (0, 20, 15, 31), base)
    fill(d2, (0, 16, 15, 19), light)
    fill(d2, (16, 20, 39, 27), base)   # ceinture/haut torse
    fill(d2, (16, 20, 39, 21), dark)
    return l1, l2


# ── JSON helpers ─────────────────────────────────────────────────────
def wjson(path, obj):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w") as f:
        json.dump(obj, f, indent=1, ensure_ascii=False)
        f.write("\n")


def gen_json(mid):
    A, D = ASSETS, DATA
    # blockstates + models blocs
    for b in (f"{mid}_ore", f"{mid}_block"):
        wjson(f"{A}/blockstates/{b}.json", {"variants": {"": {"model": f"harbor:block/{b}"}}})
        wjson(f"{A}/models/block/{b}.json",
              {"parent": "minecraft:block/cube_all", "textures": {"all": f"harbor:block/{b}"}})
        wjson(f"{A}/models/item/{b}.json", {"parent": f"harbor:block/{b}"})
    # models items
    for it in (f"raw_{mid}", mid):
        wjson(f"{A}/models/item/{it}.json",
              {"parent": "minecraft:item/generated", "textures": {"layer0": f"harbor:item/{it}"}})
    for t in ("sword", "pickaxe", "axe", "shovel", "hoe"):
        wjson(f"{A}/models/item/{mid}_{t}.json",
              {"parent": "minecraft:item/handheld", "textures": {"layer0": f"harbor:item/{mid}_{t}"}})
    for a in ("helmet", "chestplate", "leggings", "boots"):
        wjson(f"{A}/models/item/{mid}_{a}.json",
              {"parent": "minecraft:item/generated", "textures": {"layer0": f"harbor:item/{mid}_{a}"}})

    # loot tables : minerai (silk touch / fortune) + bloc de stockage
    wjson(f"{D}/loot_table/blocks/{mid}_ore.json", {
        "type": "minecraft:block",
        "pools": [{"rolls": 1, "entries": [{"type": "minecraft:alternatives", "children": [
            {"type": "minecraft:item", "name": f"harbor:{mid}_ore",
             "conditions": [{"condition": "minecraft:match_tool", "predicate": {"predicates": {
                 "minecraft:enchantments": [{"enchantments": "minecraft:silk_touch",
                                             "levels": {"min": 1}}]}}}]},
            {"type": "minecraft:item", "name": f"harbor:raw_{mid}",
             "functions": [
                 {"function": "minecraft:apply_bonus", "enchantment": "minecraft:fortune",
                  "formula": "minecraft:ore_drops"},
                 {"function": "minecraft:explosion_decay"}]}
        ]}]}]})
    wjson(f"{D}/loot_table/blocks/{mid}_block.json", {
        "type": "minecraft:block",
        "pools": [{"rolls": 1, "entries": [{"type": "minecraft:item", "name": f"harbor:{mid}_block"}],
                   "conditions": [{"condition": "minecraft:survives_explosion"}]}]})

    # recettes
    R = f"{D}/recipe"
    wjson(f"{R}/{mid}_from_smelting.json", {
        "type": "minecraft:smelting", "ingredient": {"item": f"harbor:raw_{mid}"},
        "result": {"id": f"harbor:{mid}"}, "experience": 0.8, "cookingtime": 200})
    wjson(f"{R}/{mid}_block.json", {
        "type": "minecraft:crafting_shaped", "pattern": ["GGG", "GGG", "GGG"],
        "key": {"G": {"item": f"harbor:{mid}"}}, "result": {"id": f"harbor:{mid}_block"}})
    wjson(f"{R}/{mid}_from_block.json", {
        "type": "minecraft:crafting_shapeless", "ingredients": [{"item": f"harbor:{mid}_block"}],
        "result": {"id": f"harbor:{mid}", "count": 9}})
    shaped = {
        "sword":  (["G", "G", "S"], None),
        "pickaxe": (["GGG", " S ", " S "], None),
        "axe":    (["GG", "GS", " S"], None),
        "shovel": (["G", "S", "S"], None),
        "hoe":    (["GG", " S", " S"], None),
        "helmet": (["GGG", "G G"], None),
        "chestplate": (["G G", "GGG", "GGG"], None),
        "leggings": (["GGG", "G G", "G G"], None),
        "boots":  (["G G", "G G"], None),
    }
    for name, (pattern, _) in shaped.items():
        key = {"G": {"item": f"harbor:{mid}"}}
        if "S" in "".join(pattern):
            key["S"] = {"item": "minecraft:stick"}
        wjson(f"{R}/{mid}_{name}.json", {
            "type": "minecraft:crafting_shaped", "pattern": pattern, "key": key,
            "result": {"id": f"harbor:{mid}_{name}"}})


def gen_lang():
    fr = {
        "larimar": ("Larimar", "de Larimar"), "rhodonite": ("Rhodonite", "de Rhodonite"),
        "malachite": ("Malachite", "de Malachite"), "amber": ("Ambre", "d'Ambre"),
        "sphene": ("Sphène", "de Sphène"),
    }
    path = f"{ASSETS}/lang/fr_fr.json"
    with open(path) as f:
        lang = json.load(f)
    for mid, (nom, de) in fr.items():
        lang[f"block.harbor.{mid}_ore"] = f"Minerai {de}"
        lang[f"block.harbor.{mid}_block"] = f"Bloc {de}"
        lang[f"item.harbor.raw_{mid}"] = f"{nom} brut" if mid != "malachite" else "Malachite brute"
        lang[f"item.harbor.{mid}"] = nom
        for t, n in [("sword", "Épée"), ("pickaxe", "Pioche"), ("axe", "Hache"),
                     ("shovel", "Pelle"), ("hoe", "Houe"),
                     ("helmet", "Casque"), ("chestplate", "Plastron"),
                     ("leggings", "Jambières"), ("boots", "Bottes")]:
            lang[f"item.harbor.{mid}_{t}"] = f"{n} {de}"
    wjson(path, lang)


def gen_tags():
    pick, iron = [], []
    for mid, _, _ in [(m[0], 0, 0) for m in MATS]:
        pick += [f"harbor:{mid}_ore", f"harbor:{mid}_block"]
        iron += [f"harbor:{mid}_ore", f"harbor:{mid}_block"]
    for name, values in (("mineable/pickaxe", pick), ("needs_iron_tool", iron)):
        p = os.path.join(TAGS, name + ".json")
        if os.path.exists(p):
            with open(p) as f:
                existing = json.load(f).get("values", [])
            values = existing + [v for v in values if v not in existing]
        wjson(p, {"replace": False, "values": values})


def main():
    for i, (mid, _, pal) in enumerate(MATS):
        save(ore_tex(pal, seed=42 + i), "block", f"{mid}_ore.png")
        save(block_tex(pal), "block", f"{mid}_block.png")
        save(gem_tex(pal), "item", f"{mid}.png")
        save(raw_tex(pal), "item", f"raw_{mid}.png")
        cols = tool_colors(pal)
        cols["f"] = cols["l"]; cols["i"] = cols["x"]
        for name, grid in (("sword", SWORD), ("pickaxe", PICKAXE), ("axe", AXE),
                           ("shovel", SHOVEL), ("hoe", HOE),
                           ("helmet", HELMET), ("chestplate", CHESTPLATE),
                           ("leggings", LEGGINGS), ("boots", BOOTS)):
            save(draw_grid(grid, cols), "item", f"{mid}_{name}.png")
        l1, l2 = armor_layers(pal)
        save(l1, "models", "armor", f"{mid}_layer_1.png")
        save(l2, "models", "armor", f"{mid}_layer_2.png")
        gen_json(mid)
    gen_lang()
    gen_tags()
    print("OK : 5 sets générés")


if __name__ == "__main__":
    main()
