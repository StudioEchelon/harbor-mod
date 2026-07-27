package gg.echelon.harbor.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;

/**
 * HUD HARBOR — les jauges vanilla (cœurs, armure, faim, air, XP) et la hotbar
 * redessinées à la DA du mod : icônes vectorielles lissées (sprites 64px
 * antialiasés, teintés au code) posées sur des socles SDF, panneau de hotbar
 * arrondi navy, barre d'XP pilule verte Harbor.
 *
 * Règles : lisibilité d'abord (positions vanilla conservées au pixel près pour
 * ne pas casser la mémoire musculaire ni la jauge de soif), zéro allocation par
 * frame (Text et mesures mis en cache), jamais deux VertexConsumers entrelacés
 * (toutes les formes SDF sont tracées AVANT les items).
 */
public final class HarborHud {

    // sprites lissés (assets/harbor/textures/gui/sprites/hud/*.png)
    private static final Identifier HEART = Identifier.of("harbor", "hud/heart");
    private static final Identifier SHIELD = Identifier.of("harbor", "hud/shield");
    private static final Identifier FOOD = Identifier.of("harbor", "hud/drumstick");
    private static final Identifier BUBBLE = Identifier.of("harbor", "hud/bubble");

    // palette (navy 0D181E / vert Harbor 5AE68C)
    private static final int NAVY = 0xD00D181E;
    private static final int NAVY_SOFT = 0x5A0D181E;
    private static final int GREEN = 0xFF5AE68C;
    private static final int EMPTY = 0x77050A0E;
    private static final int SHADOW = 0x66040709;

    private static final int C_HEART = 0xFFE8544A;
    private static final int C_ABSORB = 0xFFF2B33D;
    private static final int C_POISON = 0xFF9BD44A;
    private static final int C_WITHER = 0xFF6E6A7A;
    private static final int C_FROZEN = 0xFF7CDFFF;
    private static final int C_ARMOR = 0xFFB8CBD8;
    private static final int C_FOOD = 0xFFD8A05A;
    private static final int C_FOOD_BAD = 0xFF8FA05A;
    private static final int C_AIR = 0xFF7CDFFF;

    private static final int ICON = 9;    // taille d'une icône
    private static final int STEP = 8;    // pas horizontal (identique au vanilla)

    // ── caches (zéro allocation par frame) ────────────────────────────────
    private static int lastLevel = Integer.MIN_VALUE;
    private static Text levelText = Text.empty();
    private static int levelWidth = 0;
    private static int lastHp = Integer.MIN_VALUE, lastHpMax = Integer.MIN_VALUE;
    private static Text hpText = Text.empty();

    private HarborHud() {}

    // ── icône lissée : ombre portée + corps teinté, clipée pour les demis ──
    private static void icon(DrawContext ctx, Identifier sprite, int x, int y, int color) {
        ctx.drawGuiTexture(sprite, x + 1, y + 1, ICON, ICON, SHADOW);
        ctx.drawGuiTexture(sprite, x, y, ICON, ICON, color);
    }

    private static void iconHalf(DrawContext ctx, Identifier sprite, int x, int y, int color) {
        ctx.enableScissor(x, y, x + ICON / 2 + 1, y + ICON);
        icon(ctx, sprite, x, y, color);
        ctx.disableScissor();
    }

    /** rangée de 10 icônes : creux d'abord, pleins ensuite (un seul batch). */
    private static void row(DrawContext ctx, Identifier sprite, int x, int y, boolean rtl,
                            float ratio, int color, int emptyColor) {
        for (int i = 0; i < 10; i++) {
            int ix = rtl ? x - i * STEP - ICON : x + i * STEP;
            ctx.drawGuiTexture(sprite, ix, y, ICON, ICON, emptyColor);
        }
        float units = ratio * 10f;
        for (int i = 0; i < 10; i++) {
            int ix = rtl ? x - i * STEP - ICON : x + i * STEP;
            float lvl = units - i;
            if (lvl >= 0.75f) icon(ctx, sprite, ix, y, color);
            else if (lvl >= 0.25f) iconHalf(ctx, sprite, ix, y, color);
            else break;
        }
    }

    // ── JAUGES ────────────────────────────────────────────────────────────

    /** cœurs + absorption + armure + faim + air, aux coordonnées vanilla. */
    public static void statusBars(DrawContext ctx, PlayerEntity player, int ticks) {
        int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();
        int left = sw / 2 - 91, right = sw / 2 + 91;
        int y = sh - 39;

        float maxHp = Math.max(1f, player.getMaxHealth());
        float hp = MathHelper.clamp(player.getHealth(), 0f, maxHp);
        float absorb = player.getAbsorptionAmount();

        int heartCol = C_HEART;
        if (player.hasStatusEffect(StatusEffects.POISON)) heartCol = C_POISON;
        else if (player.hasStatusEffect(StatusEffects.WITHER)) heartCol = C_WITHER;
        else if (player.isFrozen()) heartCol = C_FROZEN;

        // sous 30 % de vie : la rangée respire (alerte lisible sans gêner)
        if (hp / maxHp <= 0.3f) {
            float pulse = 0.72f + 0.28f * MathHelper.sin(ticks * 0.35f);
            heartCol = tint(heartCol, pulse);
        }

        // socle discret pour décoller les icônes de l'eau claire
        HarborShaders.rrect(ctx, left - 3, y - 2, 10 * STEP + 5, ICON + 4, 6, NAVY_SOFT);
        row(ctx, HEART, left, y, false, hp / maxHp, heartCol, EMPTY);

        // absorption : liseré or au-dessus de la rangée (jamais un 2e étage)
        if (absorb > 0) {
            float pa = MathHelper.clamp(absorb / maxHp, 0f, 1f);
            HarborShaders.rrect(ctx, left - 1, y - 4.5f, 10 * STEP - 1, 2f, 1f, 0x55000000);
            HarborShaders.rrect(ctx, left - 1, y - 4.5f, Math.max(2f, (10 * STEP - 1) * pa), 2f, 1f, C_ABSORB);
        }

        // valeur chiffrée : lecture exacte en combat, à droite de la rangée
        int ihp = MathHelper.ceil(hp + absorb), imax = MathHelper.ceil(maxHp);
        if (ihp != lastHp || imax != lastHpMax) {
            lastHp = ihp; lastHpMax = imax;
            hpText = HarborUi.t(ihp + "/" + imax);
        }
        TextRenderer tr = MinecraftClient.getInstance().textRenderer;
        ctx.drawText(tr, hpText, left + 10 * STEP + 3, y + 1, 0xFFE6F2EC, true);

        // armure au-dessus des cœurs
        int armor = player.getArmor();
        if (armor > 0) {
            row(ctx, SHIELD, left, y - 10, false, armor / 20f, C_ARMOR, EMPTY);
        }

        // faim (masquée à cheval, comme le vanilla)
        boolean mounted = player.getVehicle() instanceof LivingEntity;
        if (!mounted) {
            int food = player.getHungerManager().getFoodLevel();
            int fc = player.hasStatusEffect(StatusEffects.HUNGER) ? C_FOOD_BAD : C_FOOD;
            HarborShaders.rrect(ctx, right - 10 * STEP - 6, y - 2, 10 * STEP + 5, ICON + 4, 6, NAVY_SOFT);
            row(ctx, FOOD, right - ICON, y, true, food / 20f, fc, EMPTY);
        }

        // air : bulles au-dessus de la faim
        int air = player.getAir(), maxAir = player.getMaxAir();
        if (player.isSubmergedInWater() || air < maxAir) {
            float pa = MathHelper.clamp(air / (float) maxAir, 0f, 1f);
            for (int i = 0; i < 10; i++) {
                float lvl = pa * 10f - i;
                if (lvl <= 0.15f) break;
                int ix = right - ICON - i * STEP;
                float s = lvl >= 1f ? 7f : 4f + 3f * lvl;
                float off = (7f - s) / 2f;
                HarborShaders.rrect(ctx, ix + 1 + off, y - 10 + 1 + off, s, s, s / 2f, C_AIR, 0.5f, 0);
            }
        }
    }

    /** barre d'XP : pilule navy + remplissage vert Harbor à tête lumineuse. */
    public static void experienceBar(DrawContext ctx, PlayerEntity player, int barX) {
        int sh = ctx.getScaledWindowHeight();
        float p = MathHelper.clamp(player.experienceProgress, 0f, 1f);
        float w = 182f, h = 5f, y = sh - 32.5f;
        HarborShaders.rrect(ctx, barX, y, w, h, h / 2f, NAVY);
        if (p > 0.001f) {
            float fw = Math.max(h, w * p);
            HarborShaders.rrect(ctx, barX, y, fw, h, h / 2f, GREEN);
            HarborShaders.rrect(ctx, barX + fw - 4f, y + 0.8f, 4f, h - 1.6f, (h - 1.6f) / 2f, 0xCCFFFFFF);
        }
    }

    /** niveau : chiffre vert Harbor sur pastille navy (fini le contour pixel). */
    public static void experienceLevel(DrawContext ctx, PlayerEntity player) {
        int lvl = player.experienceLevel;
        if (lvl <= 0) return;
        TextRenderer tr = MinecraftClient.getInstance().textRenderer;
        if (lvl != lastLevel) {
            lastLevel = lvl;
            levelText = HarborUi.t(Integer.toString(lvl));
            levelWidth = tr.getWidth(levelText);
        }
        int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();
        float cx = sw / 2f, cy = sh - 40f;
        float pw = Math.max(15f, levelWidth + 9f);
        HarborShaders.rrect(ctx, cx - pw / 2f, cy - 1f, pw, 13f, 6.5f, NAVY);
        HarborShaders.outline(ctx, cx - pw / 2f, cy - 1f, pw, 13f, 6.5f, 1f, 0x265AE68C);
        ctx.drawText(tr, levelText, (int) (cx - levelWidth / 2f), (int) (cy + 2f), GREEN, false);
    }

    // ── HOTBAR ────────────────────────────────────────────────────────────

    /** socle de la hotbar : panneau SDF + alvéoles + sélection verte.
     *  Trace TOUTES les formes ; les items sont posés ensuite par le mixin. */
    public static void hotbarFrame(DrawContext ctx, int selected, boolean offhandLeft,
                                   boolean hasOffhand) {
        int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();
        float x = sw / 2f - 91f, y = sh - 22f;

        HarborShaders.rrect(ctx, x - 3, y + 3, 188, 22, 11, 0x55040709, 4f, 0);   // ombre douce
        HarborShaders.rrect(ctx, x - 3, y - 1, 188, 24, 11, NAVY, 0, 0, 0.05f);
        HarborShaders.embossTop(ctx, x - 3, y - 1, 188, 24, 11);   // relief moderne discret
        HarborShaders.outline(ctx, x - 3, y - 1, 188, 24, 11, 1.1f, 0x2AFFFFFF);

        for (int i = 0; i < 9; i++) {
            HarborShaders.rrect(ctx, x + 1 + i * 20, y + 1, 18, 20, 6, 0x12FFFFFF);
        }

        float sx = x + selected * 20f;
        // halo doux derrière le slot sélectionné : la sélection « respire »
        HarborShaders.rrect(ctx, sx - 3, y - 3, 26, 28, 9, 0x1E5AE68C);
        HarborShaders.rrect(ctx, sx - 1, y - 1, 22, 24, 7, 0x2A5AE68C);
        HarborShaders.outline(ctx, sx - 1, y - 1, 22, 24, 7, 1.5f, GREEN);

        if (hasOffhand) {
            float ox = offhandLeft ? x - 29 : x + 189;
            HarborShaders.rrect(ctx, ox, y + 3, 22, 22, 8, 0x55040709, 3.5f, 0);
            HarborShaders.rrect(ctx, ox, y - 1, 22, 24, 8, NAVY, 0, 0, 0.05f);
            HarborShaders.outline(ctx, ox, y - 1, 22, 24, 8, 1.1f, 0x22FFFFFF);
        }
    }

    /** jauge d'attaque : petite pilule verte, posée à côté de la hotbar. */
    public static void attackIndicator(DrawContext ctx, float x, float y, float progress) {
        float w = 18f, h = 3f;
        HarborShaders.rrect(ctx, x, y, w, h, h / 2f, 0x99060B0F);
        HarborShaders.rrect(ctx, x, y, Math.max(h, w * progress), h, h / 2f,
                progress >= 1f ? GREEN : 0xCCE6F2EC);
    }

    private static int tint(int argb, float k) {
        int r = (int) (((argb >> 16) & 0xFF) * k);
        int g = (int) (((argb >> 8) & 0xFF) * k);
        int b = (int) ((argb & 0xFF) * k);
        return (argb & 0xFF000000) | (r << 16) | (g << 8) | b;
    }
}
