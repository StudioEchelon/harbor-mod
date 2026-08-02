package gg.echelon.harbor.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

/**
 * OVERLAYS PvP « à chiffres » — FPS, CPS, PING, COORDONNÉES, VITESSE. Cinq
 * pastilles navy translucides arrondies (kit {@link HarborShaders#rrect}, fonte
 * {@link HarborUi}), toutes éditables dans {@link HudEditScreen} et toutes
 * MASQUÉES par défaut (opt-in : on n'impose rien à l'écran d'un joueur).
 *
 * <p><b>Zéro allocation par frame.</b> C'est le piège de ces overlays-là : leur
 * valeur change 20 à 60 fois par seconde. La recette tenue ici est celle de
 * {@link JoinFeedHud} poussée d'un cran :
 * <ol>
 *   <li>tout le calcul vit dans UN handler de tick client (20 Hz), jamais dans
 *       la frame — {@link #tick};</li>
 *   <li>chaque ligne est une {@link Line} qui garde la chaîne AFFICHÉE ; le
 *       {@link Text} n'est reconstruit que si la chaîne a réellement changé
 *       (un FPS stable à 142 n'alloue donc rien du tout, même au tick) ;</li>
 *   <li>le handler de frame ne fait que lire {@code Line.text} et dessiner.</li>
 * </ol>
 *
 * <p>Le compteur de CPS est alimenté en événementiel par
 * {@link gg.echelon.harbor.client.mixin.MouseClickMixin} (hook sur
 * {@code Mouse#onMouseButton}) — pas de sondage de touche, qui raterait les
 * clics multiples dans un même tick et volerait les presses à vanilla.
 */
public final class PvpHuds {

    private static final int NAVY = 0x0D181E;
    private static final int CREAM = 0xF2E9DA;
    private static final int GREEN = 0x5AE68C, GOLD = 0xF2B33D, RED = 0xE0705C;

    private PvpHuds() {}

    // ── ligne de texte mise en cache ─────────────────────────────────────
    /** une valeur affichée : le {@link Text} n'est réalloué qu'au CHANGEMENT. */
    static final class Line {
        String raw = "";
        Text text = HarborUi.t("");
        int color = CREAM;

        void set(String s, int c) {
            if (!s.equals(raw)) { raw = s; text = Text.literal(s).setStyle(HarborUi.FONT); }
            color = c;
        }
    }

    private static final Line FPS = new Line(), CPS = new Line(),
                              PING = new Line(), COORDS = new Line(), SPEED = new Line();

    // ── compteurs de clics (fenêtre glissante d'1 s) ─────────────────────
    private static final int RING = 64;
    private static final long[] LEFT = new long[RING], RIGHT = new long[RING];
    private static int lPos, rPos;
    /** CPS courants, relus par {@link KeystrokesHud} pour ses pavés de clic. */
    public static volatile int cpsLeft, cpsRight;

    /** appelé par le mixin souris, sur PRESS uniquement (bouton 0 = gauche, 1 = droit). */
    public static void onMousePress(int button) {
        long now = System.currentTimeMillis();
        if (button == 0) { LEFT[lPos] = now; lPos = (lPos + 1) % RING; }
        else if (button == 1) { RIGHT[rPos] = now; rPos = (rPos + 1) % RING; }
    }

    private static int countWithin(long[] ring, long now) {
        int n = 0;
        for (long t : ring) if (t != 0 && now - t <= 1000) n++;
        return n;
    }

    // ── vitesse : position du tick précédent ─────────────────────────────
    private static double lastX, lastZ;
    private static boolean hasLast;

    public static void init() {
        ClientPerf.tick("pvp-huds-calc", c -> tick(c));
        ClientPerf.hud("fps-hud", (ctx, t) -> drawLine(ctx, HudOptions.fps, FPS, 4, 4));
        ClientPerf.hud("cps-hud", (ctx, t) -> drawLine(ctx, HudOptions.cps, CPS, 4, 20));
        ClientPerf.hud("ping-hud", (ctx, t) -> drawLine(ctx, HudOptions.ping, PING, 4, 36));
        ClientPerf.hud("coords-hud", (ctx, t) -> drawLine(ctx, HudOptions.coords, COORDS, 4, 52));
        ClientPerf.hud("speed-hud", (ctx, t) -> drawLine(ctx, HudOptions.speed, SPEED, 4, 68));
    }

    /** TOUT le calcul est ici : 20 Hz, jamais par frame. */
    private static void tick(MinecraftClient mc) {
        long now = System.currentTimeMillis();

        // ── CPS : toujours compté (le pavé Keystrokes s'en sert aussi) ──
        cpsLeft = countWithin(LEFT, now);
        cpsRight = countWithin(RIGHT, now);
        if (HudOptions.cps.visible || HudOptions.keystrokes.visible) {
            CPS.set(cpsRight > 0 ? cpsLeft + " | " + cpsRight + " CPS" : cpsLeft + " CPS",
                    cpsLeft >= 8 ? GREEN : cpsLeft >= 4 ? GOLD : CREAM);
        }

        if (HudOptions.fps.visible) {
            int fps = mc.getCurrentFps();
            FPS.set(fps + " FPS", fps >= 60 ? GREEN : fps >= 30 ? GOLD : RED);
        }

        if (mc.player == null) { hasLast = false; return; }

        if (HudOptions.ping.visible) {
            int ms = -1;
            if (mc.getNetworkHandler() != null) {
                PlayerListEntry pe = mc.getNetworkHandler().getPlayerListEntry(mc.player.getUuid());
                if (pe != null) ms = Math.max(0, pe.getLatency());
            }
            PING.set(ms < 0 ? "— ms" : ms + " ms",
                    ms < 0 ? CREAM : ms < 80 ? GREEN : ms < 160 ? GOLD : RED);
        }

        if (HudOptions.coords.visible) {
            int x = MathHelper.floor(mc.player.getX());
            int y = MathHelper.floor(mc.player.getY());
            int z = MathHelper.floor(mc.player.getZ());
            StringBuilder sb = new StringBuilder(48);
            sb.append("X ").append(x).append(" · Y ").append(y).append(" · Z ").append(z)
              .append("  ").append(HarborUi.tr(cardinalKey(mc.player.getYaw())));
            // profondeur sous la surface : même règle que Pressure/Logbook côté
            // serveur (Rafts.seaSurfaceY), rejouée ici avec la clé de monde client.
            int depth = surfaceY(mc) - y;
            if (depth > 0) sb.append("  ▾ ").append(depth).append(" m");
            COORDS.set(sb.toString(), CREAM);
        }

        if (HudOptions.speed.visible) {
            double dx = mc.player.getX() - lastX, dz = mc.player.getZ() - lastZ;
            double bps = hasLast ? Math.sqrt(dx * dx + dz * dz) * 20.0 : 0;
            SPEED.set(String.format(java.util.Locale.ROOT, "%.1f b/s", bps), CREAM);
        }
        lastX = mc.player.getX(); lastZ = mc.player.getZ(); hasLast = true;
    }

    /** surface d'eau du monde courant, côté CLIENT (cf. {@code Rafts.seaSurfaceY}). */
    static int surfaceY(MinecraftClient mc) {
        if (mc.world == null) return gg.echelon.harbor.game.Rafts.OCEAN_SURFACE_Y;
        return mc.world.getRegistryKey().equals(gg.echelon.harbor.game.Rafts.HAUTEMER)
                ? gg.echelon.harbor.game.Rafts.HAUTEMER_SURFACE_Y
                : gg.echelon.harbor.game.Rafts.OCEAN_SURFACE_Y;
    }

    /** yaw → clé de lang de la direction cardinale (yaw 0 = Sud, sens horaire). */
    private static String cardinalKey(float yaw) {
        int i = MathHelper.floor(yaw / 45f + 0.5f) & 7;
        return switch (i) {
            case 0 -> "harbor.hud.dir.s";
            case 1 -> "harbor.hud.dir.sw";
            case 2 -> "harbor.hud.dir.w";
            case 3 -> "harbor.hud.dir.nw";
            case 4 -> "harbor.hud.dir.n";
            case 5 -> "harbor.hud.dir.ne";
            case 6 -> "harbor.hud.dir.e";
            default -> "harbor.hud.dir.se";
        };
    }

    // ── rendu ────────────────────────────────────────────────────────────
    private static void drawLine(DrawContext ctx, HudOptions.Hud o, Line l, float x, float y) {
        if (!o.visible || l.raw.isEmpty()) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.options.hudHidden) return;
        HudAnchors.push(ctx, o);
        pill(ctx, mc.textRenderer, o, x, y, l.text, l.color);
        HudAnchors.pop(ctx);
    }

    /** pastille navy + texte (repère par défaut) ; retourne sa boîte {x,y,w,h}. */
    static float[] pill(DrawContext ctx, TextRenderer tr, HudOptions.Hud o,
                        float x, float y, Text label, int rgb) {
        int w = tr.getWidth(label) + 12, h = 13;
        // style HUD unifié : pastille noire translucide arrondie
        HarborShaders.rrect(ctx, x, y, w, h, 6f, 0x99000000 | o.rgb(0x000000));
        ctx.drawText(tr, label, (int) (x + 6), (int) (y + 3), 0xFF000000 | rgb, false);
        return new float[]{x, y, w, h};
    }

    // ── aperçus pour l'éditeur de HUD (données factices, jamais du vide) ──
    private static float[] preview(DrawContext ctx, HudOptions.Hud o, float x, float y,
                                   String sample, int rgb) {
        MinecraftClient mc = MinecraftClient.getInstance();
        HudAnchors.push(ctx, o);
        float[] b = pill(ctx, mc.textRenderer, o, x, y, HarborUi.t(sample), rgb);
        HudAnchors.pop(ctx);
        return HudAnchors.mapBox(o, ctx.getScaledWindowWidth(), ctx.getScaledWindowHeight(),
                b[0], b[1], b[2], b[3]);
    }

    public static float[] previewFps(DrawContext ctx) {
        return preview(ctx, HudOptions.fps, 4, 4, "142 FPS", GREEN);
    }

    public static float[] previewCps(DrawContext ctx) {
        return preview(ctx, HudOptions.cps, 4, 20, "8 | 2 CPS", GREEN);
    }

    public static float[] previewPing(DrawContext ctx) {
        return preview(ctx, HudOptions.ping, 4, 36, "45 ms", GREEN);
    }

    public static float[] previewCoords(DrawContext ctx) {
        return preview(ctx, HudOptions.coords, 4, 52,
                "X 124 · Y 386 · Z -47  " + HarborUi.tr("harbor.hud.dir.ne"), CREAM);
    }

    public static float[] previewSpeed(DrawContext ctx) {
        return preview(ctx, HudOptions.speed, 4, 68, "5.6 b/s", CREAM);
    }
}
