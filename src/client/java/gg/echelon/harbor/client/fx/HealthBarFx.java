package gg.echelon.harbor.client.fx;

import gg.echelon.harbor.client.HarborUi;
import gg.echelon.harbor.entity.CaptainEntity;
import gg.echelon.harbor.entity.KrakenEntity;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.text.Text;
import net.minecraft.text.TextColor;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import org.joml.Matrix4f;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * HEALTHBARS billboard au-dessus des entités blessées — habillées par la
 * TEXTURE OFFICIELLE de barre de vie ({@code textures/gui/hp/hpempty.png} +
 * {@code hpfull.png}), la même que {@link gg.echelon.harbor.client.TargetHud} :
 * une entité lit toujours le même objet, en panneau écran comme en monde.
 *
 * <h2>Clipping — jamais d'étirement</h2>
 * {@code hpempty} est posé en entier (cadre + liseré brun toujours complets des
 * deux côtés), puis {@code hpfull} est CLIPPÉ dans la région source : on ne
 * prend que la zone de remplissage (X 54..1245, Y 84..210) tronquée à la
 * fraction de vie, posée à la largeur locale correspondante (même px/pixel
 * source que le cadre). Les coins arrondis du remplissage gardent leur forme.
 *
 * <h2>Feedback</h2>
 * <ul>
 *   <li>Dégâts : le morceau perdu reste affiché en traîne fantôme (flash blanc
 *       → jaune ~400 ms) puis se résorbe vers la barre réelle (~300 ms).</li>
 *   <li>Soin : remplissage animé fluide (~250 ms).</li>
 *   <li>Vie basse : le remplissage texturé est TEINTÉ (multiplication, comme la
 *       flèche rouge de {@link WaypointFx}) — ambre puis rouge sombre.</li>
 *   <li>Apparition/disparition : fade-in à la première blessure, la barre reste
 *       4 s après le dernier dégât (1 s si resoignée à fond) puis fade-out.</li>
 *   <li>BOSS (Kraken, Capitaine) : barre plus large + liseré doré.</li>
 *   <li>Nom au-dessus (≤ 12 blocs), « 14/20 » à droite (≤ 6 blocs), échelle
 *       légèrement croissante avec la distance, fondu au bord de portée.</li>
 * </ul>
 *
 * <p>Exclusion mutuelle avec {@link gg.echelon.harbor.client.TargetHud} :
 * l'entité VISÉE a déjà sa barre en panneau écran, elle est sautée ici.
 * Zéro allocation par frame : états par UUID réutilisés, Texts en cache
 * invalidés à la valeur, purge des entités disparues (sweep).</p>
 */
public final class HealthBarFx {

    private static final Identifier HP_EMPTY =
            Identifier.of("harbor", "textures/gui/hp/hpempty.png");
    private static final Identifier HP_FULL =
            Identifier.of("harbor", "textures/gui/hp/hpfull.png");

    // ── géométrie SOURCE mesurée sur les PNG (identique à TargetHud) ──
    private static final float IMG_W = 1323f, IMG_H = 308f;
    private static final float FRAME_X = 34f, FRAME_Y = 64f, FRAME_W = 1231f, FRAME_H = 167f;
    private static final float FILL_X = 54f, FILL_Y = 84f, FILL_W = 1192f, FILL_H = 127f;

    // ── géométrie LOCALE (px billboard, avant scale) ──
    /** largeur du cadre en px locaux (le reste découle du ratio source). */
    private static final float BAR_W = 40f;
    private static final float PXL = BAR_W / FRAME_W;          // px local / pixel source
    private static final float BAR_H = FRAME_H * PXL;          // ≈ 5.43
    private static final float FILL_X0 = (FILL_X - FRAME_X) * PXL;   // bord gauche du fill
    private static final float FILL_Y0 = (FILL_Y - FRAME_Y) * PXL;
    private static final float FILL_HL = FILL_H * PXL;
    /** les boss ont une barre plus LARGE (hauteur inchangée : même objet, en plus long). */
    private static final float BOSS_W_MUL = 1.5f;

    // ── portée / échelle ──
    private static final float RANGE = 26f;        // portée max (blocs)
    private static final float FADE_START = 18f;   // début du fondu distance
    private static final float NAME_RANGE = 12f;   // nom affiché en dessous de …
    private static final float HP_RANGE = 6f;      // chiffre « 14/20 » en dessous de …
    private static final float SC_BASE = 0.024f;
    /** l'échelle croît avec la distance (jusqu'à +55 % à la portée max). */
    private static final float SC_GROW = 0.55f;

    // ── timings (ms) ──
    private static final float HEAL_TAU = 70f;     // remontée du fill ≈ 250 ms (3τ)
    private static final float DROP_TAU = 30f;     // chute du fill (quasi instantanée)
    private static final long GHOST_HOLD = 400;    // la traîne reste pleine (blanc→jaune)
    private static final float GHOST_TAU = 90f;    // puis se résorbe ≈ 300 ms
    private static final long HOLD_MS = 4000;      // barre gardée après le dernier dégât
    private static final long FULL_HOLD_MS = 1000; // gardée après un resoin complet
    private static final float ALPHA_TAU = 110f;   // fade-in / fade-out (~350 ms)

    /** liseré doré des boss (multiplication rrect). */
    private static final float GOLD_R = 0.94f, GOLD_G = 0.76f, GOLD_B = 0.28f;

    /** état mutable par entité (réutilisé — pas d'allocation par frame). */
    private static final class State {
        float shown, ghost;      // fractions animées : barre lissée + traîne
        float lastPct = 1f;      // pour détecter le dégât (transition ↓)
        float alpha;             // fondu de vie lissé (0 → 1 → 0)
        long ghostAt;            // dernier dégât (départ de la traîne)
        long lastHurtAt;         // dernier dégât / hurtTime (fenêtre des 4 s)
        long fullAt;             // instant du retour à vie pleine (0 = pas plein)
        long lastSeen;           // pour le sweep
        // caches Text — invalidés à la valeur, jamais rebâtis par frame
        String nameRaw = "";
        Text nameLabel;
        int hpRaw = -1, maxRaw = -1;
        Text hpLabel;
    }

    private static final Map<UUID, State> SHOWN = new ConcurrentHashMap<>();
    private static long lastFrameMs;

    private HealthBarFx() {}

    public static void render(WorldRenderContext context) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null || mc.player == null || mc.options.hudHidden) return;
        if (context.consumers() == null) return;
        long now = net.minecraft.util.Util.getMeasuringTimeMs();
        float dt = lastFrameMs == 0 ? 16f : MathHelper.clamp(now - lastFrameMs, 0f, 100f);
        lastFrameMs = now;
        // constantes d'easing exponentiel time-based (indépendantes du framerate)
        float kHeal = 1f - (float) Math.exp(-dt / HEAL_TAU);
        float kDrop = 1f - (float) Math.exp(-dt / DROP_TAU);
        float kGhost = 1f - (float) Math.exp(-dt / GHOST_TAU);
        float kAlpha = 1f - (float) Math.exp(-dt / ALPHA_TAU);

        float tickDelta = context.tickCounter().getTickDelta(false);
        var cam = context.camera();
        var cp = cam.getPos();
        MatrixStack ms = context.matrixStack();
        TextRenderer tr = mc.textRenderer;
        UUID excluded = gg.echelon.harbor.client.TargetHud.shownTarget();

        // sweep : purge des entités plus vues (déchargées / mortes / hors portée)
        SHOWN.entrySet().removeIf(e -> now - e.getValue().lastSeen > 6000);

        for (Entity ent : mc.world.getEntities()) {
            if (!(ent instanceof LivingEntity le) || !le.isAlive()) continue;
            if (le == mc.player && mc.options.getPerspective().isFirstPerson()) continue;
            double distSq = le.squaredDistanceTo(cp.x, cp.y, cp.z);
            if (distSq > RANGE * RANGE) continue;
            if (le.isInvisible()) continue;
            // ── pas de doublon avec TargetHud : l'entité VISÉE a déjà sa barre ──
            if (excluded != null && excluded.equals(le.getUuid())) continue;

            float pct = MathHelper.clamp(le.getHealth() / Math.max(1f, le.getMaxHealth()), 0f, 1f);
            boolean hurtNow = pct < 0.999f || le.hurtTime > 0;
            State s = SHOWN.get(le.getUuid());
            if (s == null) {
                if (!hurtNow) continue;            // jamais blessée : pas de barre
                s = new State();
                s.shown = pct;
                s.ghost = pct;
                s.lastPct = pct;
                s.lastHurtAt = now;                // créée parce que blessée
                s.alpha = 0f;                      // fade-in depuis zéro
                SHOWN.put(le.getUuid(), s);
            }
            s.lastSeen = now;

            // ── détection du dégât : la traîne fantôme part de l'ancienne barre ──
            if (pct < s.lastPct - 0.001f) {
                s.ghost = Math.max(s.ghost, s.shown);
                s.ghostAt = now;
                s.lastHurtAt = now;
            }
            if (le.hurtTime > 0) s.lastHurtAt = now;
            s.lastPct = pct;

            // ── animation du fill : soin fluide (~250 ms), chute rapide ──
            s.shown += (pct - s.shown) * (pct > s.shown ? kHeal : kDrop);
            if (Math.abs(pct - s.shown) < 0.002f) s.shown = pct;
            // ── traîne : pleine pendant GHOST_HOLD, puis se résorbe ──
            if (s.ghost > s.shown) {
                if (now - s.ghostAt > GHOST_HOLD) {
                    s.ghost += (s.shown - s.ghost) * kGhost;
                    if (s.ghost - s.shown < 0.003f) s.ghost = s.shown;
                }
            } else s.ghost = s.shown;

            // ── cycle de vie : 4 s après le dernier dégât, 1 s si resoignée à fond ──
            if (pct >= 0.999f) { if (s.fullAt == 0) s.fullAt = now; }
            else s.fullAt = 0;
            long hideAt = s.lastHurtAt + HOLD_MS;
            if (s.fullAt != 0) hideAt = Math.min(hideAt, s.fullAt + FULL_HOLD_MS);
            float target = now < hideAt ? 1f : 0f;
            s.alpha += (target - s.alpha) * kAlpha;
            if (target == 0f && s.alpha < 0.02f) { SHOWN.remove(le.getUuid()); continue; }

            // ── fondu + échelle distance ──
            float dist = (float) Math.sqrt(distSq);
            float distFade = MathHelper.clamp(1f - (dist - FADE_START) / (RANGE - FADE_START), 0f, 1f);
            float fade = distFade * s.alpha;
            if (fade <= 0.02f) continue;
            float sc = SC_BASE * (1f + SC_GROW * MathHelper.clamp(dist / RANGE, 0f, 1f));

            boolean boss = le instanceof KrakenEntity || le instanceof CaptainEntity;
            float wMul = boss ? BOSS_W_MUL : 1f;
            float hw = BAR_W * wMul * 0.5f;        // demi-largeur du cadre
            float pxl = PXL * wMul;                // px local / pixel source (élargi boss)

            var p = le.getLerpedPos(tickDelta);
            double y = le.getHeight() + (le.hasCustomName()
                    || le instanceof net.minecraft.entity.player.PlayerEntity ? 0.70 : 0.44);

            ms.push();
            ms.translate(p.x - cp.x, p.y + y - cp.y, p.z - cp.z);
            ms.multiply(cam.getRotation());
            ms.scale(-sc, -sc, sc);                // flip nametag : +y local = bas écran
            Matrix4f m = ms.peek().getPositionMatrix();

            // repère local : cadre de x -hw..+hw, y -BAR_H..0 (la barre vit AU-DESSUS de l'ancre)
            float fy0 = -BAR_H + FILL_Y0;          // haut du remplissage
            float fy1 = fy0 + FILL_HL;             // bas du remplissage
            float fx0 = -hw + FILL_X0 * wMul;      // bord gauche du remplissage

            // ═══ 1) liseré doré des BOSS (DebugQuads, DERRIÈRE la texture) ═══
            if (boss) {
                VertexConsumer solid = context.consumers().getBuffer(RenderLayer.getDebugQuads());
                float bw = 1.1f;                   // épaisseur du liseré
                BillboardText.rrect(solid, m, -hw - bw, -BAR_H - bw, hw + bw, bw,
                        BAR_H * 0.5f + bw, GOLD_R, GOLD_G, GOLD_B, 0.95f * fade, 0.25f);
            }

            // ═══ 2) hpempty EN ENTIER : cadre + liseré brun toujours complets ═══
            int a255 = (int) (fade * 255f);
            VertexConsumer tex = context.consumers().getBuffer(RenderLayer.getText(HP_EMPTY));
            texQuad(tex, m, -hw, -BAR_H, hw, 0f,
                    FRAME_X / IMG_W, FRAME_Y / IMG_H,
                    (FRAME_X + FRAME_W) / IMG_W, (FRAME_Y + FRAME_H) / IMG_H,
                    255, 255, 255, a255, 0f);

            // ═══ 3) hpfull CLIPPÉ à la fraction de vie + traîne fantôme ═══
            // Région source tronquée : srcW = FILL_W · f ; largeur locale = srcW · pxl.
            // CLIPPING, jamais étirement — même px/pixel source que le cadre.
            tex = context.consumers().getBuffer(RenderLayer.getText(HP_FULL));
            float f = MathHelper.clamp(s.shown, 0f, 1f);
            if (f > 0.003f) {
                float srcW = FILL_W * f;
                // teinte par palier (multiplication) : info-couleur conservée
                float tR, tG, tB;
                if (f > 0.55f) { tR = 1f; tG = 1f; tB = 1f; }                    // texture telle quelle
                else if (f > 0.28f) {                                            // → ambre
                    float t = (0.55f - f) / 0.27f;
                    tR = 1f; tG = MathHelper.lerp(t, 1f, 0.82f); tB = MathHelper.lerp(t, 1f, 0.42f);
                } else {                                                          // → rouge sombre
                    float t = MathHelper.clamp((0.28f - f) / 0.28f, 0f, 1f);
                    tR = MathHelper.lerp(t, 1f, 0.62f);
                    tG = MathHelper.lerp(t, 0.82f, 0.30f);
                    tB = MathHelper.lerp(t, 0.42f, 0.26f);
                }
                texQuad(tex, m, fx0, fy0, fx0 + srcW * pxl, fy1,
                        FILL_X / IMG_W, FILL_Y / IMG_H,
                        (FILL_X + srcW) / IMG_W, (FILL_Y + FILL_H) / IMG_H,
                        (int) (tR * 255), (int) (tG * 255), (int) (tB * 255), a255, -0.1f);
            }
            // traîne fantôme : le morceau perdu (f..ghost), texture hpfull teintée
            // blanc → jaune pendant GHOST_HOLD, puis résorbée par l'animation.
            if (s.ghost > f + 0.004f) {
                float gt = MathHelper.clamp((now - s.ghostAt) / (float) GHOST_HOLD, 0f, 1f);
                float gR = 1f;                                     // blanc → jaune chaud
                float gG = MathHelper.lerp(gt, 1f, 0.86f);
                float gB = MathHelper.lerp(gt, 0.95f, 0.30f);
                float gA = fade * MathHelper.lerp(gt, 0.98f, 0.80f);
                float su0 = FILL_X + FILL_W * f, su1 = FILL_X + FILL_W * s.ghost;
                texQuad(tex, m, fx0 + FILL_W * f * pxl, fy0, fx0 + FILL_W * s.ghost * pxl, fy1,
                        su0 / IMG_W, FILL_Y / IMG_H, su1 / IMG_W, (FILL_Y + FILL_H) / IMG_H,
                        (int) (gR * 255), (int) (gG * 255), (int) (gB * 255),
                        (int) (gA * 255), -0.1f);
            }

            // ═══ 4) TEXTE (flush des formes AVANT — jamais deux passes entrelacées) ═══
            boolean wantName = dist <= NAME_RANGE;
            boolean wantHp = dist <= HP_RANGE;
            if (wantName || wantHp) {
                BillboardText.flush(context.consumers());
                if (wantName) {
                    String n = le.getDisplayName() != null ? le.getDisplayName().getString() : "?";
                    if (!n.equals(s.nameRaw)) {
                        s.nameRaw = n;
                        s.nameLabel = Text.literal(n).setStyle(
                                HarborUi.FONT.withColor(TextColor.fromRgb(boss ? 0xFFD75A : 0xF2E9DA)));
                    }
                    float nx = -tr.getWidth(s.nameLabel) / 2f;
                    float ny = -BAR_H - 11.5f;
                    // fondu du nom sur les 3 derniers blocs de sa portée (pas de pop)
                    float nf = fade * MathHelper.clamp((NAME_RANGE - dist) / 3f, 0f, 1f);
                    if (nf > 0.03f) {
                        // ombre portée : même texte décalé, sombre, puis le texte
                        BillboardText.draw(tr, s.nameLabel, nx + 0.8f, ny + 0.8f,
                                0x000000 | ((int) (nf * 160) << 24), ms, context.consumers());
                        BillboardText.draw(tr, s.nameLabel, nx, ny,
                                BillboardText.whiteAlpha(nf), ms, context.consumers());
                    }
                }
                if (wantHp) {
                    int hp = (int) Math.ceil(le.getHealth());
                    int max = (int) le.getMaxHealth();
                    if (hp != s.hpRaw || max != s.maxRaw) {
                        s.hpRaw = hp;
                        s.maxRaw = max;
                        s.hpLabel = Text.literal(hp + "/" + max).setStyle(
                                HarborUi.FONT.withColor(TextColor.fromRgb(0xF2E9DA)));
                    }
                    // fondu du chiffre sur les 2 derniers blocs de sa portée
                    float hf = fade * MathHelper.clamp((HP_RANGE - dist) / 2f, 0f, 1f);
                    if (hf > 0.03f) {
                        ms.push();
                        ms.translate(hw + 2.5f, -BAR_H * 0.5f, 0f);
                        ms.scale(0.72f, 0.72f, 1f);    // discret : plus petit que le nom
                        BillboardText.draw(tr, s.hpLabel, 0f, -4f,
                                BillboardText.whiteAlpha(hf * 0.9f), ms, context.consumers());
                        ms.pop();
                    }
                }
            }
            ms.pop();
        }
    }

    /** quad texturé teinté (repère billboard local), z négatif = vers la caméra. */
    private static void texQuad(VertexConsumer vc, Matrix4f m,
                                float x0, float y0, float x1, float y1,
                                float u0, float v0, float u1, float v1,
                                int r, int g, int b, int a, float z) {
        if (a < 2 || x1 - x0 < 1e-4f) return;
        vc.vertex(m, x0, y0, z).color(r, g, b, a).texture(u0, v0).light(0xF000F0);
        vc.vertex(m, x0, y1, z).color(r, g, b, a).texture(u0, v1).light(0xF000F0);
        vc.vertex(m, x1, y1, z).color(r, g, b, a).texture(u1, v1).light(0xF000F0);
        vc.vertex(m, x1, y0, z).color(r, g, b, a).texture(u1, v0).light(0xF000F0);
    }
}
