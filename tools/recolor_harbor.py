#!/usr/bin/env python3
"""
Genere les VRAIES textures des equipements des gemmes Harbor par recolor
d'assets sources neutres (gris) + les layers d'armure portee.

Methode recolor : on convertit la base neutre en niveaux de gris (luminance),
puis on mappe la luminance sur un degrade sombre -> teinte -> clair via
PIL.ImageOps.colorize (mid = couleur cible). L'ombrage/les details de la base
sont preserves ; seul le canal alpha original est reapplique.

Bases sources (dataset echelon-lora) :
  - outils/armes : metal_sword/pickaxe/axe/shovel/hoe.png (gris neutre, ideal)
  - gemme (icone) : metal.png
  - armure (icones) : titane_helmet/chestplate/leggings/boots.png (silhouette propre)
Layers d'armure portee : recolor des layers vanilla diamant (64x32) extraits du jar MC.
"""
import os
from PIL import Image, ImageOps

DATASET = "/Users/thomaslansade/test/echelon-lora-dataset"
ASSETS = "/Users/thomaslansade/test/harbor-mod/src/main/resources/assets/harbor"
ITEM_DIR = os.path.join(ASSETS, "textures/item")
ARMOR_DIR = os.path.join(ASSETS, "textures/models/armor")
VANILLA = os.path.join(os.path.dirname(__file__), "vanilla_layers")

ICON = 64  # icones d'item HD 64x64 (garde le detail du recolor)

# gemme -> couleur cible RGB
GEMS = {
    "larimar":    (0x35, 0xC0, 0xD6),
    "rhodonite":  (0xC6, 0x5B, 0x7C),
    "malachite":  (0x2E, 0xA6, 0x5C),
    "amber":      (0xE3, 0x9A, 0x2B),
    "sphene":     (0xC4, 0xCE, 0x4B),
    "echelonium": (0x6A, 0x4C, 0xE0),
}

TOOLS = {
    "sword":   "metal_sword.png",
    "pickaxe": "metal_pickaxe.png",
    "axe":     "metal_axe.png",
    "shovel":  "metal_shovel.png",
    "hoe":     "metal_hoe.png",
}
ARMOR = {
    "helmet":     "titane_helmet.png",
    "chestplate": "titane_chestplate.png",
    "leggings":   "titane_leggings.png",
    "boots":      "titane_boots.png",
}
GEM_BASE = "metal.png"


def mix(c, other, t):
    return tuple(round(a * (1 - t) + b * t) for a, b in zip(c, other))


def colorize_luminance(rgba, target):
    """Recolore une image RGBA vers `target` en preservant ombrage + alpha."""
    alpha = rgba.getchannel("A")
    gray = ImageOps.grayscale(rgba.convert("RGB"))
    # etale un peu le contraste pour eviter un gris plat -> teinte plus lisible
    gray = ImageOps.autocontrast(gray, cutoff=1)
    dark = mix(target, (0, 0, 0), 0.62)      # ombres teintees
    light = mix(target, (255, 255, 255), 0.62)  # hautes lumieres teintees
    colored = ImageOps.colorize(gray, black=dark, white=light,
                                mid=target, midpoint=128).convert("RGBA")
    colored.putalpha(alpha)
    return colored


def load(path):
    return Image.open(path).convert("RGBA")


def save_icon(img, target, out):
    small = img.resize((ICON, ICON), Image.LANCZOS)
    # nettoie les pixels quasi-transparents issus du downscale
    r, g, b, a = small.split()
    a = a.point(lambda v: 0 if v < 40 else (255 if v > 200 else v))
    small = Image.merge("RGBA", (r, g, b, a))
    colorize_luminance(small, target).save(out)


def main():
    os.makedirs(ITEM_DIR, exist_ok=True)
    os.makedirs(ARMOR_DIR, exist_ok=True)

    tool_bases = {k: load(os.path.join(DATASET, v)) for k, v in TOOLS.items()}
    armor_bases = {k: load(os.path.join(DATASET, v)) for k, v in ARMOR.items()}
    gem_base = load(os.path.join(DATASET, GEM_BASE))
    lay1 = load(os.path.join(VANILLA, "diamond_layer_1.png"))
    lay2 = load(os.path.join(VANILLA, "diamond_layer_2.png"))

    count = 0
    for gem, color in GEMS.items():
        # icone gemme
        save_icon(gem_base, color, os.path.join(ITEM_DIR, f"{gem}.png"))
        count += 1

        # echelonium : gemme seule (pas d'outils/armure enregistres)
        if gem == "echelonium":
            continue

        for name, base in tool_bases.items():
            save_icon(base, color, os.path.join(ITEM_DIR, f"{gem}_{name}.png"))
            count += 1
        for name, base in armor_bases.items():
            save_icon(base, color, os.path.join(ITEM_DIR, f"{gem}_{name}.png"))
            count += 1

        # layers d'armure portee (pleine resolution 64x32)
        colorize_luminance(lay1, color).save(os.path.join(ARMOR_DIR, f"{gem}_layer_1.png"))
        colorize_luminance(lay2, color).save(os.path.join(ARMOR_DIR, f"{gem}_layer_2.png"))
        count += 2

    print(f"OK - {count} textures generees")


if __name__ == "__main__":
    main()
