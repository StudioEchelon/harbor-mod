package gg.echelon.harbor.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;

/**
 * DURABILITÉ ARMURE + MAIN — cinq cases (casque, plastron, jambières, bottes,
 * main principale) : l'item rendu par {@code ctx.drawItem}, sa durabilité
 * restante en % dessous. Sous 10 % le chiffre CLIGNOTE en rouge avarie.
 *
 * <p>Zéro allocation par frame : les cinq {@link ItemStack} et les cinq
 * pourcentages sont relus au tick client, et le {@link Text} du pourcentage
 * n'est reconstruit que si le chiffre affiché a changé. La frame ne fait que
 * dessiner. Masqué par défaut, ancre par défaut bas-DROITE (au-dessus du fil
 * de connexions).
 */
public final class ArmorHud {

    private static final int NAVY = 0x0D181E, CREAM = 0xF2E9DA, RED = 0xE0705C, GOLD = 0xF2B33D;
    private static final int CELL = 20, GAP = 2, SLOTS = 6;
    static final int W = CELL * SLOTS + GAP * (SLOTS - 1);   // 108
    static final int H = 28;

    private ArmorHud() {}

    /** un emplacement : la pile + son pourcentage mis en cache. */
    private static final class Slot {
        ItemStack stack = ItemStack.EMPTY;
        String raw = "";
        Text text = HarborUi.t("");
        int pct = 100;
        void set(ItemStack s, int p) {
            stack = s;
            pct = p;
            String v = p + "%";
            if (!v.equals(raw)) { raw = v; text = Text.literal(v).setStyle(HarborUi.FONT); }
        }
        void clear() { stack = ItemStack.EMPTY; raw = ""; }
    }

    private static final Slot[] SLOT = new Slot[SLOTS];
    static { for (int i = 0; i < SLOTS; i++) SLOT[i] = new Slot(); }

    public static void init() {
        ClientPerf.tick("armor-hud-calc", ArmorHud::refresh);
        ClientPerf.hud("armor-hud", (ctx, t) -> render(ctx));
    }

    private static void refresh(MinecraftClient mc) {
        if (!HudOptions.armor.visible || mc.player == null) return;
        var inv = mc.player.getInventory();
        // getArmorStack : 0 = bottes … 3 = casque. Affichage casque → bottes.
        put(0, inv.getArmorStack(3));
        put(1, inv.getArmorStack(2));
        put(2, inv.getArmorStack(1));
        put(3, inv.getArmorStack(0));
        put(4, mc.player.getMainHandStack());
        put(5, mc.player.getOffHandStack());
    }

    private static void put(int i, ItemStack s) {
        if (s == null || s.isEmpty() || !s.isDamageable()) { SLOT[i].clear(); return; }
        int max = s.getMaxDamage();
        int left = max - s.getDamage();
        SLOT[i].set(s, max <= 0 ? 100 : Math.max(0, Math.round(left * 100f / max)));
    }

    private static void render(DrawContext ctx) {
        HudOptions.Hud o = HudOptions.armor;
        if (!o.visible) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.options.hudHidden) return;
        HudAnchors.push(ctx, o);
        float[] p = base(ctx);
        draw(ctx, mc.textRenderer, o, p[0], p[1], SLOT, blink());
        HudAnchors.pop(ctx);
    }

    /** position naturelle : bas-droite, au-dessus du fil de connexions. */
    private static float[] base(DrawContext ctx) {
        return new float[]{ctx.getScaledWindowWidth() - W - 6,
                           ctx.getScaledWindowHeight() - 82};
    }

    /** phase de clignotement (2,9 Hz) — partagée par toutes les cases critiques. */
    private static boolean blink() {
        return (System.currentTimeMillis() / 350) % 2 == 0;
    }

    private static void draw(DrawContext ctx, TextRenderer tr, HudOptions.Hud o,
                             float x, float y, Slot[] slots, boolean blink) {
        boolean any = false;
        for (Slot s : slots) if (!s.stack.isEmpty()) { any = true; break; }
        if (!any) return;

        // style HUD unifié : panneau noir translucide arrondi
        HarborShaders.rrect(ctx, x - 3, y - 3, W + 6, H + 6, 6f, 0x99000000 | o.rgb(0x000000));
        for (int i = 0; i < slots.length; i++) {
            Slot s = slots[i];
            if (s.stack.isEmpty()) continue;
            int cx = (int) (x + i * (CELL + GAP));
            ctx.drawItem(s.stack, cx + 2, (int) y);
            int col = s.pct <= 10 ? (blink ? RED : 0x7A2C24) : s.pct <= 30 ? GOLD : CREAM;
            int tw = tr.getWidth(s.text);
            ctx.drawText(tr, s.text, cx + (CELL - tw) / 2, (int) y + 18, 0xFF000000 | col, false);
        }
    }

    /** aperçu pour l'éditeur : casque/plastron/épée factices, dont un critique. */
    public static float[] renderPreview(DrawContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        HudOptions.Hud o = HudOptions.armor;
        Slot[] fake = new Slot[SLOTS];
        ItemStack[] items = {
                new ItemStack(Items.DIAMOND_HELMET), new ItemStack(Items.DIAMOND_CHESTPLATE),
                new ItemStack(Items.DIAMOND_LEGGINGS), new ItemStack(Items.DIAMOND_BOOTS),
                new ItemStack(Items.DIAMOND_SWORD), new ItemStack(Items.SHIELD),
        };
        int[] pcts = {92, 64, 41, 7, 100, 83};
        for (int i = 0; i < SLOTS; i++) { fake[i] = new Slot(); fake[i].set(items[i], pcts[i]); }

        HudAnchors.push(ctx, o);
        float[] p = base(ctx);
        draw(ctx, mc.textRenderer, o, p[0], p[1], fake, blink());
        HudAnchors.pop(ctx);
        return HudAnchors.mapBox(o, ctx.getScaledWindowWidth(), ctx.getScaledWindowHeight(),
                p[0] - 3, p[1] - 3, W + 6, H + 6);
    }
}
