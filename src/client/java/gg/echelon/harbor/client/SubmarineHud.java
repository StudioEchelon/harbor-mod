package gg.echelon.harbor.client;

import gg.echelon.harbor.entity.SubmarineEntity;
import gg.echelon.harbor.game.Pressure;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;

/**
 * HUD SOUS-MARIN immersif « poste de pilotage » (DA Harbor SDF) :
 *  — un cadre de hublot encadre l'écran (barres navy + vignette + coins verts),
 *    pour la sensation d'être VRAIMENT dans l'engin ;
 *  — un tableau de bord bas : profondeur (m) + jauge vers la profondeur sûre du
 *    sous-marin, intégrité de coque (vert→jaune→rouge), cap boussole, vitesse,
 *    et un mini-sonar balayant ;
 *  — un bandeau d'état de PRESSION piloté par {@link Pressure} (sûre / vigilance
 *    / bouclier / la coque encaisse).
 * En nage libre (hors sous-marin) : on retombe sur les alertes de pression.
 *
 * Perf : que du DrawContext/HarborShaders, aucune allocation d'entité, Text
 * statiques mis en cache ci-dessous (seuls les nombres se recomposent).
 */
public final class SubmarineHud {

    /** dernier état sync par PressurePayload. */
    public static volatile int depth = 0;
    public static volatile int danger = Pressure.DANGER_NONE;
    private static volatile long lastMs = 0;

    // palette Harbor
    private static final int NAVY = 0x0D181E;              // sans alpha
    private static final int GREEN = 0xFF5AE68C;
    private static final int CREAM = 0xFFF2E9DA;
    private static final int AMBER = 0xFFF2C14E;
    private static final int RED = 0xFFFF5A4E;
    private static final int CYAN = 0xFF9BD7FF;

    // labels statiques (pas d'alloc/frame)
    private static final Text L_DEPTH = HarborUi.t("PROFONDEUR");
    private static final Text L_HULL = HarborUi.t("COQUE");
    private static final Text L_HEADING = HarborUi.t("CAP");
    private static final Text L_SONAR = HarborUi.t("SONAR");
    private static final Text L_M = HarborUi.t("m");
    private static final String[] COMPASS = {"N", "NE", "E", "SE", "S", "SO", "O", "NO"};

    private SubmarineHud() {}

    public static void onPressure(int d, int dg) {
        depth = d;
        danger = dg;
        lastMs = System.currentTimeMillis();
    }

    public static void render(DrawContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null || mc.options.hudHidden) return;
        TextRenderer tr = mc.textRenderer;
        int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();
        boolean fresh = System.currentTimeMillis() - lastMs < 3000;
        boolean blink = (System.currentTimeMillis() / 400) % 2 == 0;

        if (mc.player.getVehicle() instanceof SubmarineEntity sub) {
            renderCockpit(ctx, tr, mc, sub, sw, sh, fresh, blink);
            return;
        }

        // ── ALERTE PRESSION (nage libre) ──────────────────────────────
        if (!fresh || danger == Pressure.DANGER_NONE || danger == Pressure.DANGER_SHIELDED) return;
        if (danger == Pressure.DANGER_WARN) {
            String s = "Profondeur " + depth + " m — la pression monte…";
            ctx.drawTextWithShadow(tr, s, sw / 2 - tr.getWidth(s) / 2, sh - 75, CYAN);
        } else if (danger == Pressure.DANGER_CRUSH && blink) {
            String s = "PRESSION ÉCRASANTE — remonte ! (" + depth + " m)";
            ctx.drawTextWithShadow(tr, s, sw / 2 - tr.getWidth(s) / 2, sh - 75, RED);
        }
    }

    // ══════════════════════════════════════════════════════════════════
    //  POSTE DE PILOTAGE
    // ══════════════════════════════════════════════════════════════════

    private static void renderCockpit(DrawContext ctx, TextRenderer tr, MinecraftClient mc,
                                      SubmarineEntity sub, int sw, int sh,
                                      boolean fresh, boolean blink) {
        // ── 1. CADRE DE HUBLOT : vignette + barres ────────────────────
        // vignette (assombrit les bords → sensation d'être dans la coque)
        int vig = sh / 6;
        ctx.fillGradient(0, 0, sw, vig, 0xB0000000 | NAVY, 0x00000000);                // haut
        ctx.fillGradient(0, sh - vig, sw, sh, 0x00000000, 0xC0000000 | NAVY);          // bas
        int vigX = sw / 8;
        ctx.fillGradient(0, 0, vigX, sh, 0x90000000 | NAVY, 0x00000000);               // gauche
        ctx.fillGradient(sw - vigX, 0, sw, sh, 0x00000000, 0x90000000 | NAVY);         // droite

        // barres navy encadrantes (structure de la coque)
        int barTop = 10, barSide = 8;
        HarborShaders.rrect(ctx, -6, -6, sw + 12, barTop + 6, 0, 0xF00D181E);
        HarborShaders.rrect(ctx, -6, -6, barSide + 6, sh + 12, 0, 0xE00D181E);
        HarborShaders.rrect(ctx, sw - barSide, -6, barSide + 6, sh + 12, 0, 0xE00D181E);

        // coins arrondis façon écoutille (accents verts)
        int c = 16;
        HarborShaders.outline(ctx, barSide + 2, barTop + 2, c, c, 7, 1.5f, GREEN);
        HarborShaders.outline(ctx, sw - barSide - 2 - c, barTop + 2, c, c, 7, 1.5f, GREEN);

        // liseré vert sous la barre haute (ligne d'horizon du cockpit)
        HarborShaders.rrect(ctx, barSide, barTop, sw - barSide * 2, 1.5f, 0, 0x805AE68C);

        // ── 2. DONNÉES ────────────────────────────────────────────────
        int hull = (int) Math.ceil(sub.getHull());
        int maxHull = (int) SubmarineEntity.MAX_HULL;
        float hullRatio = MathHelper.clamp(hull / (float) maxHull, 0f, 1f);

        var dimId = mc.world.getRegistryKey().getValue();
        boolean inOcean = dimId.getNamespace().equals("harbor");
        int shownDepth = fresh ? depth
                : inOcean ? Math.max(0, (int) (Pressure.SEA_LEVEL - sub.getY())) : 0;
        float depthRatio = MathHelper.clamp(shownDepth / (float) Pressure.SUB_SAFE, 0f, 1f);

        float speed = (float) (sub.getVelocity().horizontalLength() * 20.0);   // b/s
        float yawDeg = MathHelper.wrapDegrees(mc.player.getYaw());
        int compassIdx = Math.floorMod((int) Math.round((yawDeg + 180f) / 45f), 8);
        int headingDeg = Math.floorMod((int) (yawDeg + 180f), 360);

        // ── 3. TABLEAU DE BORD (panneau bas centré) ───────────────────
        int panelW = 264, panelH = 52;
        int px = sw / 2 - panelW / 2, py = sh - panelH - 10;
        HarborShaders.rrect(ctx, px - 1, py - 1, panelW + 2, panelH + 2, 9, 0x224E68C0);   // liseré froid
        HarborShaders.rrect(ctx, px, py, panelW, panelH, 8, 0xE60D181E);

        // -- cellule PROFONDEUR --
        int cx = px + 12, cy = py + 8;
        ctx.drawText(tr, L_DEPTH, cx, cy, 0xFF6E8B99, false);
        String ds = shownDepth + "";
        ctx.drawText(tr, ds, cx, cy + 10, CYAN, false);
        ctx.drawText(tr, L_M, cx + tr.getWidth(ds) + 3, cy + 14, 0xFF6E8B99, false);
        // jauge verticale vers la profondeur sûre du sous-marin (200 m)
        int gx = cx + 58, gyTop = cy, gh = 30;
        HarborShaders.rrect(ctx, gx, gyTop, 4, gh, 2, 0x40FFFFFF);
        int fillH = Math.max(1, (int) (gh * depthRatio));
        int depthCol = depthRatio < 0.6f ? GREEN : depthRatio < 0.9f ? AMBER : RED;
        HarborShaders.rrect(ctx, gx, gyTop + gh - fillH, 4, fillH, 2, depthCol);

        // -- cellule COQUE (centre) --
        int hx = px + 92, hw = 84;
        ctx.drawText(tr, L_HULL, hx, cy, 0xFF6E8B99, false);
        int barY = cy + 12, barH = 7;
        HarborShaders.rrect(ctx, hx, barY, hw, barH, 3, 0x50000000);
        int hullCol = hullRatio > 0.5f ? GREEN : hullRatio > 0.25f ? AMBER : RED;
        HarborShaders.rrect(ctx, hx, barY, Math.max(2, (int) (hw * hullRatio)), barH, 3, hullCol);
        String hp = hull + "/" + maxHull;
        ctx.drawText(tr, hp, hx, barY + barH + 3, hullCol, false);
        // vitesse à droite de la barre coque
        String sp = String.format("%.1f b/s", speed);
        ctx.drawText(tr, sp, hx + hw - tr.getWidth(sp), barY + barH + 3, 0xFF6E8B99, false);

        // -- cellule SONAR + CAP (droite) --
        int radR = 18;
        int rcx = px + panelW - radR - 14, rcy = py + panelH / 2;
        renderSonar(ctx, rcx, rcy, radR);
        ctx.drawText(tr, L_HEADING, px + panelW - 44, py + 4, 0xFF6E8B99, false);
        String hd = COMPASS[compassIdx] + " " + headingDeg + "°";
        ctx.drawText(tr, hd, px + panelW - 12 - tr.getWidth(hd), py + 4, CREAM, false);

        // ── 4. BANDEAU D'ÉTAT DE PRESSION ─────────────────────────────
        int state = fresh ? danger : (depthRatio > 0.9f ? Pressure.DANGER_HULL
                : shownDepth > Pressure.PLAYER_SAFE ? Pressure.DANGER_SHIELDED : Pressure.DANGER_NONE);
        String stLabel; int stCol;
        switch (state) {
            case Pressure.DANGER_HULL -> { stLabel = "COQUE SOUS PRESSION"; stCol = RED; }
            case Pressure.DANGER_SHIELDED -> { stLabel = "COQUE — BOUCLIER OK"; stCol = GREEN; }
            case Pressure.DANGER_WARN -> { stLabel = "PRESSION EN HAUSSE"; stCol = AMBER; }
            case Pressure.DANGER_CRUSH -> { stLabel = "PRESSION CRITIQUE"; stCol = RED; }
            default -> { stLabel = "PRESSION NOMINALE"; stCol = GREEN; }
        }
        boolean alarm = state == Pressure.DANGER_HULL || state == Pressure.DANGER_CRUSH;
        if (!alarm || blink) {
            int tw = tr.getWidth(stLabel);
            int bx = sw / 2 - tw / 2 - 8, by = py - 16;
            HarborShaders.rrect(ctx, bx, by, tw + 16, 13, 6, 0xD00D181E);
            HarborShaders.rrect(ctx, bx + 6, by + 4, 4, 5, 2, stCol);
            ctx.drawText(tr, stLabel, bx + 15, by + 3, stCol, false);
        }

        // alarme rouge plein écran si la coque cède
        if (state == Pressure.DANGER_HULL && blink) {
            HarborShaders.outline(ctx, 4, 4, sw - 8, sh - 8, 4, 3f, 0xC0FF3B30);
            String warn = "! LA COQUE CÈDE — REMONTE !";
            ctx.drawTextWithShadow(tr, warn, sw / 2 - tr.getWidth(warn) / 2, sh / 2 + 26, RED);
        }
    }

    /** mini-sonar : cadran vert, cercles concentriques, ligne de balayage + blips. */
    private static void renderSonar(DrawContext ctx, int cx, int cy, int r) {
        HarborShaders.rrect(ctx, cx - r, cy - r, r * 2, r * 2, r, 0xC0071019);
        HarborShaders.outline(ctx, cx - r, cy - r, r * 2, r * 2, r, 1f, 0x805AE68C);
        HarborShaders.outline(ctx, cx - r / 2, cy - r / 2, r, r, r / 2f, 0.7f, 0x405AE68C);

        // balayage tournant
        float sweep = (System.nanoTime() % 3_000_000_000L) / 3_000_000_000f * 360f;
        ctx.getMatrices().push();
        ctx.getMatrices().translate(cx, cy, 0);
        ctx.getMatrices().multiply(RotationAxis.POSITIVE_Z.rotationDegrees(sweep));
        ctx.fill(0, -1, r - 1, 1, 0x805AE68C);
        ctx.getMatrices().pop();

        // quelques blips qui pulsent
        long b = System.currentTimeMillis() / 300;
        int a1 = (int) (0x60 + 0x80 * Math.abs(Math.sin(b * 0.7))) << 24;
        ctx.fill(cx + r / 3, cy - r / 2, cx + r / 3 + 2, cy - r / 2 + 2, a1 | 0x5AE68C);
        ctx.fill(cx - r / 2, cy + r / 4, cx - r / 2 + 2, cy + r / 4 + 2, 0x805AE68C);
    }
}
