package gg.echelon.harbor.client;

import gg.echelon.harbor.network.NightPayload;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.LightType;

/**
 * ÉTAT DE NUIT côté client (sync par NightPayload, décidé serveur).
 *
 * Grades : 0 claire (pleine lune) · 1 normale · 2 noire · 3 d'encre.
 *
 * Tout passe par une intensité 0..1 lissée dans le temps (fondu ~7 s) : le
 * crépuscule et l'aube sont donc des transitions douces, jamais un à-coup.
 * Trois leviers, tous gratuits en perf :
 *   — brouillard : NightFogMixin resserre start/end (min avec la brume météo) ;
 *   — ciel       : SkyFx assombrit/éclaircit ses nuages via skyDim() ;
 *   — obscurité  : voile + vignette en HUD (quelques quads plats), atténué par
 *                  la lumière de bloc autour du joueur → les lampes colorées
 *                  Harbor redeviennent le seul vrai refuge.
 * Zéro allocation par frame.
 */
public final class NightFx {

    public static final int CLEAR = 0, NORMAL = 1, DARK = 2, INK = 3;

    private static volatile int grade = NORMAL;
    private static volatile boolean active = false;

    private static float intensity = 0f;    // 0..1, fondu crépuscule/aube
    private static float lightEase = 0f;    // 0..1, lumière de bloc lissée
    private static long lastNanos = 0;

    private NightFx() {}

    public static void handle(NightPayload payload) {
        grade = payload.grade();
        active = payload.active();
    }

    public static void reset() {
        grade = NORMAL;
        active = false;
        intensity = 0f;
        lightEase = 0f;
        lastNanos = 0;
    }

    public static int grade() { return grade; }

    /** 0..1 : à quel point la nuit courante est « installée ». */
    public static float intensity() {
        advance();
        return intensity;
    }

    private static void advance() {
        long now = System.nanoTime();
        float dt = lastNanos == 0 ? 0.016f : Math.min(0.1f, (now - lastNanos) / 1e9f);
        lastNanos = now;
        float k = Math.min(1f, dt * 0.15f);      // constante ~7 s : fondu bien lisible
        intensity += ((active ? 1f : 0f) - intensity) * k;
        if (intensity < 0.002f) intensity = 0f;

        // lumière de bloc autour du joueur (lampes/torches Harbor), lissée
        MinecraftClient mc = MinecraftClient.getInstance();
        float target = 0f;
        if (mc.world != null && mc.player != null) {
            target = mc.world.getLightLevel(LightType.BLOCK, mc.player.getBlockPos()) / 15f;
        }
        lightEase += (target - lightEase) * Math.min(1f, dt * 2.5f);
    }

    // ── leviers de rendu ──────────────────────────────────────────────

    /** multiplicateur de luminosité des nuages (SkyFx). 1 = inchangé. */
    public static float skyDim() {
        float i = intensity();
        float target = switch (grade) {
            case CLEAR -> 1.45f;    // lune franche : les nuages restent lisibles
            case DARK  -> 0.50f;
            case INK   -> 0.18f;
            default    -> 1f;
        };
        return MathHelper.lerp(i, 1f, target);
    }

    /**
     * Distance de fog voulue par la nuit, en blocs, ou -1 si la nuit ne doit
     * pas toucher au brouillard (claire/normale, ou fondu quasi nul).
     * Le mixin ne fait que RÉDUIRE : il prend le min avec la brume météo.
     */
    public static float fogEnd(float viewDistance) {
        float i = intensity();
        if (i <= 0.01f) return -1f;
        float target = switch (grade) {
            case DARK -> 58f;
            case INK  -> 20f;
            default   -> -1f;
        };
        if (target < 0f) return -1f;
        // une lampe à côté de soi ne perce pas le fog, mais adoucit un peu
        target += lightEase * (grade == INK ? 8f : 14f);
        return MathHelper.lerp(i, viewDistance, Math.min(target, viewDistance));
    }

    /** 0..1 : voile sombre appliqué en HUD (0 = rien). */
    private static float veil() {
        float i = intensity();
        if (i <= 0.01f) return 0f;
        float target = switch (grade) {
            case CLEAR -> 0f;       // pleine lune : aucun voile, on laisse respirer
            case DARK  -> 0.34f;
            case INK   -> 0.72f;
            default    -> 0f;
        };
        // les lampes colorées Harbor repoussent le voile (jusqu'à -70 %)
        target *= 1f - 0.70f * lightEase;
        return i * target;
    }

    /**
     * Voile + vignette. Appelé par HudRenderCallback : quelques fill() plats,
     * pas de texture, pas d'allocation.
     */
    public static void renderOverlay(DrawContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null) return;
        if (mc.player.isSpectator()) return;
        float v = veil();
        if (v <= 0.004f) return;

        int w = ctx.getScaledWindowWidth(), h = ctx.getScaledWindowHeight();

        // 1) voile uniforme, teinté bleu nuit très froid
        int a = (int) (MathHelper.clamp(v, 0f, 0.82f) * 255f);
        ctx.fill(0, 0, w, h, (a << 24) | 0x02040A);

        // 2) vignette : dégradés haut/bas (fillGradient est vertical) +
        //    bandes latérales dégressives (8 quads/côté) pour fermer le tunnel
        float vv = MathHelper.clamp(v * 0.9f, 0f, 0.85f);
        int edge = ((int) (vv * 255f) << 24) | 0x000205;
        int band = Math.max(24, Math.min(w, h) / 3);
        ctx.fillGradient(0, 0, w, band, edge, 0x00000205);
        ctx.fillGradient(0, h - band, w, h, 0x00000205, edge);
        final int STEPS = 8;
        int side = Math.max(16, w / 4);
        for (int s = 0; s < STEPS; s++) {
            float f = 1f - s / (float) STEPS;                 // 1 au bord → 0 au centre
            int sa = (int) (vv * f * f * 255f / STEPS * 2.2f);
            if (sa <= 1) continue;
            int col = (Math.min(255, sa) << 24) | 0x000205;
            int x0 = s * side / STEPS, x1 = (s + 1) * side / STEPS;
            ctx.fill(x0, 0, x1, h, col);
            ctx.fill(w - x1, 0, w - x0, h, col);
        }
    }
}
