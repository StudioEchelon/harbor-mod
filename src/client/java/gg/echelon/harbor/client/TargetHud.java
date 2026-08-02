package gg.echelon.harbor.client;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.entity.LivingEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;

import java.util.UUID;

/**
 * CIBLE — panneau écran fixe pour l'entité VISÉE : son nom et sa barre de vie,
 * habillés par la texture officielle de barre de vie fournie par la DA
 * ({@code textures/gui/hp/hpempty.png} + {@code hpfull.png}).
 *
 * <h2>Doublon avec {@link gg.echelon.harbor.client.fx.HealthBarFx} — arbitrage</h2>
 * Les deux sont GARDÉS, avec des rôles disjoints et une exclusion mutuelle :
 * <ul>
 *   <li>{@code HealthBarFx} = billboard 3D au-dessus de <b>toutes</b> les entités
 *       blessées à portée. Rôle : conscience ambiante du champ de bataille.</li>
 *   <li>{@code TargetHud} = panneau écran fixe pour <b>une seule</b> entité, celle
 *       qu'on vise. Rôle : lecture précise, toujours au même endroit de l'écran,
 *       sans avoir à chercher un billboard qui bouge.</li>
 * </ul>
 * Pour qu'ils ne fassent jamais doublon <i>sur la même entité</i>,
 * {@code HealthBarFx} saute l'entité publiée ici par {@link #shownTarget()}
 * tant que ce HUD est actif. Une entité a donc toujours exactement UNE barre.
 *
 * <h2>Clipping de la barre</h2>
 * Les deux PNG ont la même géométrie, seul le remplissage change. On dessine
 * {@code hpempty} en entier (cadre + liseré toujours complets), puis
 * {@code hpfull} <b>clippé dans la RÉGION SOURCE</b> : on ne prend que la zone
 * de remplissage (X 54..1245, Y 84..210) tronquée à la fraction de vie, et on
 * la pose à la largeur écran correspondante. Clipping, jamais étirement : les
 * coins arrondis du remplissage gardent leur forme, et le liseré du cadre n'est
 * jamais recouvert ni comprimé.
 *
 * <p>Masqué par défaut, ancre par défaut haut-CENTRE.
 */
public final class TargetHud {

    private static final Identifier HP_EMPTY =
            Identifier.of("harbor", "textures/gui/hp/hpempty.png");
    private static final Identifier HP_FULL =
            Identifier.of("harbor", "textures/gui/hp/hpfull.png");

    // ── géométrie SOURCE mesurée sur les PNG (ne pas recalculer) ──
    private static final int IMG_W = 1323, IMG_H = 308;
    private static final int FRAME_X = 34, FRAME_Y = 64, FRAME_W = 1231, FRAME_H = 167;
    private static final int FILL_X = 54, FILL_Y = 84, FILL_W = 1192, FILL_H = 127;

    /** largeur écran de la barre (le reste en découle par le ratio source). */
    private static final int BAR_W = 116;
    private static final float S = BAR_W / (float) FRAME_W;
    private static final int BAR_H = Math.round(FRAME_H * S);

    private static final int NAVY = 0x0D181E, CREAM = 0xF2E9DA;
    private static final int PAD = 6;
    /** durée d'accroche : la cible reste affichée après qu'on a détourné le viseur. */
    private static final long STICKY_MS = 3000;

    private TargetHud() {}

    // ── état, rafraîchi au tick ───────────────────────────────────────
    private static volatile UUID targetId;
    private static long seenAt;
    private static float pct = 1f;
    private static String nameRaw = "";
    private static Text nameText = HarborUi.t("");
    private static String hpRaw = "";
    private static Text hpText = HarborUi.t("");
    private static int panelW = BAR_W + PAD * 2;

    /**
     * L'entité actuellement affichée par ce HUD, ou {@code null}. Lu par
     * {@link gg.echelon.harbor.client.fx.HealthBarFx} pour ne pas doubler la barre.
     */
    public static UUID shownTarget() {
        return HudOptions.target.visible ? targetId : null;
    }

    public static void init() {
        ClientPerf.tick("target-hud-calc", TargetHud::refresh);
        ClientPerf.hud("target-hud", (ctx, t) -> render(ctx));
    }

    private static void refresh(MinecraftClient mc) {
        if (!HudOptions.target.visible || mc.player == null) { targetId = null; return; }
        long now = System.currentTimeMillis();

        LivingEntity le = mc.targetedEntity instanceof LivingEntity l && l.isAlive()
                && l != mc.player ? l : null;
        if (le != null) { targetId = le.getUuid(); seenAt = now; }
        else if (targetId != null && now - seenAt > STICKY_MS) { targetId = null; return; }

        // cible accrochée : on la relit dans le monde tant qu'elle existe
        if (le == null && targetId != null && mc.world != null) {
            for (var e : mc.world.getEntities()) {
                if (e instanceof LivingEntity l && targetId.equals(l.getUuid()) && l.isAlive()) {
                    le = l; break;
                }
            }
            if (le == null) { targetId = null; return; }
        }
        if (le == null) return;

        pct = MathHelper.clamp(le.getHealth() / Math.max(1f, le.getMaxHealth()), 0f, 1f);

        String n = le.getDisplayName() != null ? le.getDisplayName().getString() : "?";
        if (!n.equals(nameRaw)) { nameRaw = n; nameText = Text.literal(n).setStyle(HarborUi.BOLD); }
        String h = (int) Math.ceil(le.getHealth()) + " / " + (int) le.getMaxHealth();
        if (!h.equals(hpRaw)) { hpRaw = h; hpText = Text.literal(h).setStyle(HarborUi.FONT); }

        TextRenderer tr = mc.textRenderer;
        panelW = Math.max(BAR_W, tr.getWidth(nameText) + tr.getWidth(hpText) + 10) + PAD * 2;
    }

    private static void render(DrawContext ctx) {
        HudOptions.Hud o = HudOptions.target;
        if (!o.visible || targetId == null || nameRaw.isEmpty()) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.options.hudHidden) return;
        HudAnchors.push(ctx, o);
        float[] p = base(ctx, panelW);
        draw(ctx, mc.textRenderer, o, p[0], p[1], panelW, nameText, hpText, pct);
        HudAnchors.pop(ctx);
    }

    /** position naturelle : haut-centre (ancre TC). */
    private static float[] base(DrawContext ctx, int w) {
        return new float[]{ctx.getScaledWindowWidth() / 2f - w / 2f, 8};
    }

    private static final int PANEL_H = BAR_H + 20;

    private static void draw(DrawContext ctx, TextRenderer tr, HudOptions.Hud o,
                             float x, float y, int w, Text name, Text hp, float f) {
        // style HUD unifié : panneau noir translucide arrondi
        HarborShaders.rrect(ctx, x, y, w, PANEL_H, 6f, 0x99000000 | o.rgb(0x000000));
        ctx.drawText(tr, name, (int) (x + PAD), (int) (y + 4), 0xFFFFFFFF, false);
        ctx.drawText(tr, hp, (int) (x + w - PAD - tr.getWidth(hp)), (int) (y + 4),
                0xFFFFFFFF, false);
        bar(ctx, o, x + (w - BAR_W) / 2f, y + 15, f);
    }

    /**
     * La barre : {@code hpempty} en entier, puis {@code hpfull} clippé dans la
     * région SOURCE à la fraction {@code f}. La teinte de l'éditeur module la
     * texture par multiplication RGB (même recette que {@link HarborSidebar}).
     */
    private static void bar(DrawContext ctx, HudOptions.Hud o, float fx, float fy, float f) {
        int x = Math.round(fx), y = Math.round(fy);

        float tr_ = 1f, tg = 1f, tb = 1f;
        if (o.tint != -1) {
            tr_ = ((o.tint >> 16) & 0xFF) / 255f;
            tg = ((o.tint >> 8) & 0xFF) / 255f;
            tb = (o.tint & 0xFF) / 255f;
        }

        ctx.draw();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(tr_, tg, tb, 1f);

        // cadre complet (liseré entier des deux côtés, quelle que soit la vie)
        ctx.drawTexture(HP_EMPTY, x, y, BAR_W, BAR_H,
                FRAME_X, FRAME_Y, FRAME_W, FRAME_H, IMG_W, IMG_H);

        // remplissage : région source tronquée — on CLIPPE, on n'étire pas
        int srcW = Math.round(FILL_W * MathHelper.clamp(f, 0f, 1f));
        if (srcW > 0) {
            int dx = x + Math.round((FILL_X - FRAME_X) * S);
            int dy = y + Math.round((FILL_Y - FRAME_Y) * S);
            int dw = Math.max(1, Math.round(srcW * S));
            int dh = Math.max(1, Math.round(FILL_H * S));
            ctx.drawTexture(HP_FULL, dx, dy, dw, dh,
                    FILL_X, FILL_Y, srcW, FILL_H, IMG_W, IMG_H);
        }

        ctx.draw();
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
    }

    /** aperçu pour l'éditeur : une cible factice à 60 % de vie. */
    public static float[] renderPreview(DrawContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        HudOptions.Hud o = HudOptions.target;
        Text n = Text.translatable("harbor.ui.hudedit.sample.target").setStyle(HarborUi.BOLD);
        Text h = HarborUi.t("12 / 20");
        int w = Math.max(BAR_W, mc.textRenderer.getWidth(n) + mc.textRenderer.getWidth(h) + 10) + PAD * 2;
        HudAnchors.push(ctx, o);
        float[] p = base(ctx, w);
        draw(ctx, mc.textRenderer, o, p[0], p[1], w, n, h, 0.6f);
        HudAnchors.pop(ctx);
        return HudAnchors.mapBox(o, ctx.getScaledWindowWidth(), ctx.getScaledWindowHeight(),
                p[0], p[1], w, PANEL_H);
    }
}
