package gg.echelon.harbor.client.fx;

import gg.echelon.harbor.client.HarborUi;
import gg.echelon.harbor.network.CrateOpenPayload;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.model.json.ModelTransformationMode;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.text.TextColor;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;

/**
 * CRATE FX — la roulette CS:GO, en WORLD-SPACE au-dessus du coffre.
 * Le panneau est un billboard (comme VoiceBubbleFx / HealthBarFx) : il vit à une
 * position 3D, fait face à la caméra, grossit/rétrécit avec la distance et est
 * occulté par la géométrie. Panneau navy Harbor à coins adoucis (octogone de
 * quads, pas de SDF possible ici), liseré accent, ombre portée, bande d'items
 * rendus en 3D (ItemRenderer FIXED), texte en font harbor:smooth.
 *
 * PASSES STRICTEMENT SÉPARÉES (jamais deux VertexConsumers entrelacés) :
 *   1. particules monde   (DebugQuads)
 *   2. panneau + curseur  (DebugQuads)
 *   3. items              (layers propres à l'ItemRenderer)
 *   4. texte              (layers du TextRenderer)
 *   5. glow / burst       (Lightning)
 */
public final class CrateFx {

    private static final double ROLL_S = 3.4;    // défilement (easing cubique)
    private static final double END_S = 5.0;     // fin du fade
    private static final int START_IDX = 2;      // slot de départ de la bande

    // ── géométrie du panneau, en unités "px" (multipliées par SCALE) ──
    private static final float SCALE = 0.022f;   // 1 px ≈ 2,2 cm
    private static final float HALF_W = 62f;     // demi-largeur du panneau
    private static final float HALF_H = 14f;     // demi-hauteur
    private static final float CORNER = 5.5f;    // rayon approximé des coins
    private static final float PITCH = 20f;      // écart entre icônes
    private static final float ICON = 15f;       // taille d'une icône
    private static final double HOVER_Y = 1.55;  // hauteur au-dessus du bloc

    private static final float RANGE = 40f, FADE_START = 30f;

    private static final int[] RARITY_COLOR = {0xFFFFFF, 0x4FA8FF, 0xB05CFF, 0xFFC94A};
    private static final String[] RARITY_NAME = {"Commun", "Rare", "Épique", "Légendaire"};

    private static Anim anim;   // une seule crate à la fois côté client

    private static final class Anim {
        final Vec3d pos;                 // centre du bloc
        final List<ItemStack> reel = new ArrayList<>();
        final int winIndex;
        final int rarity;
        final long startNanos = System.nanoTime();
        int lastTick = -1;               // dernier slot "cliqué" (son)
        Text nameLabel, rarityLabel;     // construits une seule fois

        Anim(CrateOpenPayload p) {
            this.pos = Vec3d.ofCenter(p.pos());
            this.winIndex = p.winIndex();
            this.rarity = Math.max(0, Math.min(RARITY_COLOR.length - 1, p.rarity()));
            for (Identifier id : p.reel()) reel.add(new ItemStack(Registries.ITEM.get(id)));
        }

        double age() { return (System.nanoTime() - startNanos) / 1e9; }

        ItemStack winner() {
            return winIndex >= 0 && winIndex < reel.size() ? reel.get(winIndex) : ItemStack.EMPTY;
        }
    }

    private CrateFx() {}

    public static void handle(CrateOpenPayload payload) { anim = new Anim(payload); }

    /**
     * Angle d'ouverture du couvercle (degrés) pour la crate à {@code pos} — piloté par
     * l'anim de roulette en cours. Interrogé par CrateRenderer (BER), pas d'état côté serveur.
     * Léger tremblement pendant le roll, ouverture franche à la révélation, refermeture.
     */
    public static float lidAngle(net.minecraft.util.math.BlockPos pos) {
        Anim a = anim;
        if (a == null) return 0f;
        if (Math.abs(a.pos.x - (pos.getX() + 0.5)) > 0.01
                || Math.abs(a.pos.y - (pos.getY() + 0.5)) > 0.01
                || Math.abs(a.pos.z - (pos.getZ() + 0.5)) > 0.01) return 0f;
        double t = a.age();
        if (t < ROLL_S) {
            // anticipation : le couvercle vibre, amplitude croissante
            return (float) (Math.sin(t * 42) * 2.5 * Math.min(1, t / ROLL_S));
        }
        double rt = t - ROLL_S;
        final float MAX = 46f;
        final double OPEN = 0.35, CLOSE = 0.6, HOLD = (END_S - ROLL_S) - OPEN - CLOSE;
        if (rt < OPEN) { float p = (float) (rt / OPEN); return MAX * (1f - (1f - p) * (1f - p)); }
        if (rt < OPEN + HOLD) return MAX;
        float p = (float) Math.min(1, (rt - OPEN - HOLD) / CLOSE);
        return MAX * (1f - p * p);
    }

    // ── easing : rapide puis décélère, s'arrête PILE sur le gagnant ──
    private static double reelCenter(Anim a) {
        double p = Math.min(1.0, a.age() / ROLL_S);
        double ease = 1.0 - Math.pow(1.0 - p, 3.0);
        return START_IDX + (a.winIndex - START_IDX) * ease;
    }

    // ══════════════════════════ RENDU ══════════════════════════
    public static void render(WorldRenderContext context) {
        Anim a = anim;
        if (a == null) return;
        double t = a.age();
        if (t > END_S) { anim = null; return; }
        MinecraftClient mc = MinecraftClient.getInstance();
        VertexConsumerProvider consumers = context.consumers();
        if (mc.world == null || consumers == null) return;
        // Provider immédiat : on flushe explicitement entre chaque passe (jamais deux
        // VertexConsumers entrelacés — convention du projet, cf. RaftRenderer/RaftMiniature).
        VertexConsumerProvider.Immediate imm =
                consumers instanceof VertexConsumerProvider.Immediate i ? i : null;

        Vec3d cam = context.camera().getPos();
        double distSq = a.pos.squaredDistanceTo(cam);
        float dist = (float) Math.sqrt(distSq);
        float distFade = MathHelper.clamp(1f - (dist - FADE_START) / (RANGE - FADE_START), 0f, 1f);
        float lifeFade = (float) Math.min(1, Math.min(t * 4, (END_S - t) / 0.5));
        float fade = distFade * lifeFade;

        double roll = Math.min(1.0, t / ROLL_S);
        boolean revealed = t >= ROLL_S;
        double rt = t - ROLL_S;

        // couleur : blanc → couleur de rareté au fil du roll
        int rc = RARITY_COLOR[a.rarity];
        float cr = lerp(1f, ((rc >> 16) & 255) / 255f, (float) roll);
        float cg = lerp(1f, ((rc >> 8) & 255) / 255f, (float) roll);
        float cb = lerp(1f, (rc & 255) / 255f, (float) roll);

        MatrixStack ms = context.matrixStack();

        // ═══ 1) PARTICULES MONDE (DebugQuads) ═══
        ms.push();
        ms.translate(-cam.x, -cam.y, -cam.z);
        Matrix4f wm = ms.peek().getPositionMatrix();
        worldParticles(consumers.getBuffer(RenderLayer.getDebugQuads()), wm,
                a, t, roll, revealed, rt, cr, cg, cb, cam);
        ms.pop();
        flush(imm);   // fin passe particules

        if (fade <= 0.02f) { ticks(a, t, mc); return; }

        // ═══ billboard : matrice partagée par les passes 2 → 5 ═══
        ms.push();
        ms.translate(a.pos.x - cam.x, a.pos.y + HOVER_Y - cam.y, a.pos.z - cam.z);
        ms.multiply(context.camera().getRotation());
        ms.scale(-SCALE, -SCALE, SCALE);      // convention nametag : +y vers le BAS
        Matrix4f m = ms.peek().getPositionMatrix();

        // ═══ 2) PANNEAU (DebugQuads) — une seule passe, rien d'entrelacé ═══
        VertexConsumer solid = consumers.getBuffer(RenderLayer.getDebugQuads());
        // ombre portée (légèrement plus grande, en arrière)
        rrect(solid, m, -HALF_W - 2.5f, -HALF_H - 2.5f, HALF_W + 2.5f, HALF_H + 2.5f,
                CORNER + 2f, 0.02f, 0.03f, 0.04f, 0.45f * fade, 0.35f);
        // liseré (accent vert, ou couleur de rareté après révélation)
        float br, bg, bb;
        if (revealed) { br = cr; bg = cg; bb = cb; }
        else { br = 0.353f; bg = 0.902f; bb = 0.549f; }
        rrect(solid, m, -HALF_W - 1.1f, -HALF_H - 1.1f, HALF_W + 1.1f, HALF_H + 1.1f,
                CORNER + 1f, br, bg, bb, 0.95f * fade, 0.18f);
        // corps navy 0x0D181E
        rrect(solid, m, -HALF_W, -HALF_H, HALF_W, HALF_H, CORNER,
                0.051f, 0.094f, 0.118f, 0.96f * fade, 0f);
        // rail interne un poil plus clair (assise des icônes)
        rrect(solid, m, -HALF_W + 3f, -HALF_H + 3f, HALF_W - 3f, HALF_H - 3f, CORNER - 1.5f,
                0.086f, 0.145f, 0.176f, 0.9f * fade, -0.05f);
        // dégradés d'occultation aux deux bords (fait "sortir" la bande du cadre)
        for (int i = 0; i < 6; i++) {
            float x = HALF_W - 3f - i * 2.4f;
            float al = (0.85f - i * 0.14f) * fade;
            quad(solid, m, x - 2.4f, -HALF_H + 3f, x, HALF_H - 3f, 0.051f, 0.094f, 0.118f, al, -0.10f);
            quad(solid, m, -x, -HALF_H + 3f, -x + 2.4f, HALF_H - 3f, 0.051f, 0.094f, 0.118f, al, -0.10f);
        }
        // curseur central
        quad(solid, m, -1.1f, -HALF_H - 3f, 1.1f, HALF_H + 3f,
                revealed ? cr : 1f, revealed ? cg : 1f, revealed ? cb : 1f, 0.95f * fade, -0.25f);

        flush(imm);   // fin passe panneau (DebugQuads) — AVANT d'ouvrir les layers d'items

        // ═══ 3) ITEMS (layers de l'ItemRenderer) ═══
        double center = reelCenter(a);
        var itemRenderer = mc.getItemRenderer();
        float clipX = HALF_W - 4f;
        for (int i = 0; i < a.reel.size(); i++) {
            float dx = (float) ((i - center) * PITCH);
            if (Math.abs(dx) > clipX + PITCH) continue;
            ItemStack st = a.reel.get(i);
            if (st.isEmpty()) continue;
            float edge = MathHelper.clamp((clipX - Math.abs(dx)) / PITCH, 0f, 1f);   // clip doux
            if (edge <= 0.02f) continue;
            float sc = ICON * (0.72f + 0.28f * edge) * edge;
            if (revealed && i == a.winIndex) {
                sc = ICON * (1f + 0.30f * (float) Math.abs(Math.sin(rt * 6)));       // pulse
            }
            ms.push();
            ms.translate(dx, 0, -0.6f);
            ms.scale(-sc, -sc, sc);   // annule le flip nametag : item droit, non miroité
            itemRenderer.renderItem(st, ModelTransformationMode.FIXED, 0xF000F0,
                    OverlayTexture.DEFAULT_UV, ms, consumers, null, 0);
            ms.pop();
        }
        flush(imm);   // fin passe items (inclut les items-mesh custom : harpon/tromblon/canon…)

        // ═══ 4) TEXTE (layers du TextRenderer) ═══
        if (revealed) {
            TextRenderer tr = mc.textRenderer;
            if (a.nameLabel == null) {
                a.nameLabel = Text.literal(a.winner().getName().getString())
                        .setStyle(HarborUi.FONT.withColor(TextColor.fromRgb(rc)));
                a.rarityLabel = Text.literal(RARITY_NAME[a.rarity])
                        .setStyle(HarborUi.FONT.withColor(TextColor.fromRgb(0x8FA3AD)));
            }
            int ta = (int) (Math.min(1f, (float) rt * 3f) * fade * 255) << 24;
            if (ta > 0x08000000) {
                ms.push();
                ms.translate(0, 0, -0.8f);
                Matrix4f tm = ms.peek().getPositionMatrix();
                tr.draw(a.nameLabel, -tr.getWidth(a.nameLabel) / 2f, -HALF_H - 14f,
                        0xFFFFFF | ta, false, tm, consumers,
                        TextRenderer.TextLayerType.SEE_THROUGH, 0, 0xF000F0);
                tr.draw(a.rarityLabel, -tr.getWidth(a.rarityLabel) / 2f, HALF_H + 5f,
                        0xFFFFFF | ta, false, tm, consumers,
                        TextRenderer.TextLayerType.SEE_THROUGH, 0, 0xF000F0);
                ms.pop();
            }
        }
        flush(imm);   // fin passe texte

        // ═══ 5) GLOW / BURST (Lightning) ═══
        VertexConsumer glow = consumers.getBuffer(RenderLayer.getLightning());
        // halo du curseur
        float cg2 = 0.35f + 0.4f * (float) roll;
        quad(glow, m, -2.6f, -HALF_H - 3f, 2.6f, HALF_H + 3f,
                (revealed ? cr : 1f) * cg2, (revealed ? cg : 1f) * cg2,
                (revealed ? cb : 1f) * cg2, 0.55f * fade, -0.30f);
        // liseré supérieur lumineux
        quad(glow, m, -HALF_W + CORNER, -HALF_H - 1.1f, HALF_W - CORNER, -HALF_H + 0.2f,
                br * 0.8f, bg * 0.8f, bb * 0.8f, 0.7f * fade, -0.30f);
        if (revealed && rt < 0.9) {
            float p = (float) (rt / 0.9);
            float ring = 14f + p * 52f;
            ringQuads(glow, m, ring, 2.2f + p * 1.5f, cr, cg, cb, (1 - p) * 0.85f * fade);
        }
        ms.pop();
        flush(imm);   // fin passe glow

        ticks(a, t, mc);
    }

    /** Flush explicite du batch immédiat : clôt la passe courante avant d'en ouvrir une autre. */
    private static void flush(VertexConsumerProvider.Immediate imm) {
        if (imm != null) imm.draw();
    }

    /** ticks sonores de roulette (note block, pitch montant). */
    private static void ticks(Anim a, double t, MinecraftClient mc) {
        int slot = (int) Math.floor(reelCenter(a) + 0.5);
        if (slot != a.lastTick && t < ROLL_S + 0.05) {
            a.lastTick = slot;
            float pitch = 0.7f + 1.1f * (float) Math.min(1, t / ROLL_S);
            mc.getSoundManager().play(PositionedSoundInstance.master(
                    SoundEvents.BLOCK_NOTE_BLOCK_HAT.value(), pitch, 0.5f));
        }
    }

    // ────────────────── particules world-space ──────────────────
    private static void worldParticles(VertexConsumer vc, Matrix4f mat, Anim a, double t,
                                       double roll, boolean revealed, double rt,
                                       float cr, float cg, float cb, Vec3d cam) {
        double x = a.pos.x, y0 = a.pos.y - 0.5, z = a.pos.z;
        double tt = t * 6.0;

        // spirales montantes (3 hélices)
        for (int h = 0; h < 3; h++) {
            double ph = h * Math.PI * 2 / 3;
            for (int i = 0; i < 16; i++) {
                double f = i / 16.0;
                double yy = y0 + f * 2.2 + 0.15 * Math.sin(tt + i);
                double ang = tt * 1.4 + ph + f * 5.0;
                double r = 0.85 - f * 0.35;
                float alpha = (float) ((0.35 + 0.25 * roll) * (1 - f) * Math.min(1, t * 2)
                        * (revealed ? Math.max(0, 1 - rt / 1.2) : 1));
                billboard(vc, mat, x + Math.cos(ang) * r, yy, z + Math.sin(ang) * r,
                        0.055f, cr, cg, cb, alpha, cam);
            }
        }

        // couvercle qui "tremble"
        if (!revealed) {
            double j = Math.sin(t * 55) * 0.02 * roll;
            flat(vc, mat, x + j, a.pos.y + 0.51 + Math.abs(j), z - j, 0.52f,
                    cr, cg, cb, (float) (0.18 + 0.15 * roll));
        }

        // RÉVÉLATION : flash + colonne + pluie d'étincelles
        if (revealed) {
            if (rt < 0.35) {
                flat(vc, mat, x, a.pos.y + 0.55, z, 1.4f, 1f, 1f, 1f, (float) (0.85 * (1 - rt / 0.35)));
            }
            float ca = (float) (0.55 * Math.max(0, 1 - rt / 1.4));
            column(vc, mat, x, a.pos.y + 0.5, z, 0.28f, (float) (6 + rt * 4), cr, cg, cb, ca);
            for (int i = 0; i < 26; i++) {
                double sd = i * 37.7;
                double ang = (sd % 6.283), spd = 1.4 + (sd % 1.7);
                double rr = spd * rt * 1.1;
                double yy = a.pos.y + 1.8 + spd * rt - 4.5 * rt * rt * 0.5;
                billboard(vc, mat, x + Math.cos(ang) * rr * 0.5, yy, z + Math.sin(ang) * rr * 0.5,
                        0.04f, cr, cg, cb, (float) Math.max(0, 0.8 - rt / 1.3), cam);
            }
        }
    }

    // ────────────────── helpers ──────────────────
    private static float lerp(float a, float b, float t) { return a + (b - a) * t; }

    /** quad plan (repère billboard local), z négatif = plus proche de la caméra. */
    private static void quad(VertexConsumer vc, Matrix4f m, float x0, float y0, float x1, float y1,
                             float r, float g, float b, float a, float z) {
        if (a <= 0.004f) return;
        vc.vertex(m, x0, y0, z).color(r, g, b, a);
        vc.vertex(m, x0, y1, z).color(r, g, b, a);
        vc.vertex(m, x1, y1, z).color(r, g, b, a);
        vc.vertex(m, x1, y0, z).color(r, g, b, a);
    }

    /** rectangle à coins adoucis : octogone approximé en 3 quads (équivalent SDF cheap). */
    private static void rrect(VertexConsumer vc, Matrix4f m, float x0, float y0, float x1, float y1,
                              float c, float r, float g, float b, float a, float z) {
        if (a <= 0.004f) return;
        c = Math.min(c, Math.min((x1 - x0), (y1 - y0)) * 0.45f);
        float h = c * 0.45f;
        quad(vc, m, x0, y0 + c, x1, y1 - c, r, g, b, a, z);          // pleine largeur
        quad(vc, m, x0 + c, y0, x1 - c, y1, r, g, b, a, z);          // pleine hauteur
        quad(vc, m, x0 + h, y0 + h, x1 - h, y1 - h, r, g, b, a, z);  // diagonale des coins
    }

    /** anneau de burst : 20 segments autour du centre du panneau. */
    private static void ringQuads(VertexConsumer vc, Matrix4f m, float radius, float thick,
                                  float r, float g, float b, float a) {
        if (a <= 0.004f) return;
        for (int i = 0; i < 20; i++) {
            double a0 = i * Math.PI * 2 / 20, a1 = (i + 1) * Math.PI * 2 / 20;
            float i0 = radius - thick, i1 = radius + thick;
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            vc.vertex(m, c0 * i0, s0 * i0 * 0.55f, -0.35f).color(r, g, b, a);
            vc.vertex(m, c0 * i1, s0 * i1 * 0.55f, -0.35f).color(r, g, b, a);
            vc.vertex(m, c1 * i1, s1 * i1 * 0.55f, -0.35f).color(r, g, b, a);
            vc.vertex(m, c1 * i0, s1 * i0 * 0.55f, -0.35f).color(r, g, b, a);
        }
    }

    /** petit quad billboard en coordonnées monde (particules). */
    private static void billboard(VertexConsumer vc, Matrix4f m, double x, double y, double z,
                                  float s, float r, float g, float b, float a, Vec3d cam) {
        if (a <= 0.004f) return;
        double dx = x - cam.x, dz = z - cam.z;
        double len = Math.hypot(dx, dz);
        if (len < 1e-4) return;
        float rx = (float) (-dz / len) * s, rz = (float) (dx / len) * s;
        vc.vertex(m, (float) (x - rx), (float) (y - s), (float) (z - rz)).color(r, g, b, a);
        vc.vertex(m, (float) (x - rx), (float) (y + s), (float) (z - rz)).color(r, g, b, a);
        vc.vertex(m, (float) (x + rx), (float) (y + s), (float) (z + rz)).color(r, g, b, a);
        vc.vertex(m, (float) (x + rx), (float) (y - s), (float) (z + rz)).color(r, g, b, a);
    }

    /** quad horizontal (halo / couvercle / flash). */
    private static void flat(VertexConsumer vc, Matrix4f m, double x, double y, double z,
                             float s, float r, float g, float b, float a) {
        if (a <= 0.004f) return;
        vc.vertex(m, (float) (x - s), (float) y, (float) (z - s)).color(r, g, b, a);
        vc.vertex(m, (float) (x - s), (float) y, (float) (z + s)).color(r, g, b, a);
        vc.vertex(m, (float) (x + s), (float) y, (float) (z + s)).color(r, g, b, a);
        vc.vertex(m, (float) (x + s), (float) y, (float) (z - s)).color(r, g, b, a);
    }

    /** colonne de lumière : deux plans verticaux croisés, alpha nul en haut. */
    private static void column(VertexConsumer vc, Matrix4f m, double x, double y, double z,
                               float w, float h, float r, float g, float b, float a) {
        if (a <= 0.004f) return;
        float x0 = (float) x, y0 = (float) y, z0 = (float) z;
        vc.vertex(m, x0 - w, y0, z0).color(r, g, b, a);
        vc.vertex(m, x0 - w, y0 + h, z0).color(r, g, b, 0f);
        vc.vertex(m, x0 + w, y0 + h, z0).color(r, g, b, 0f);
        vc.vertex(m, x0 + w, y0, z0).color(r, g, b, a);
        vc.vertex(m, x0, y0, z0 - w).color(r, g, b, a);
        vc.vertex(m, x0, y0 + h, z0 - w).color(r, g, b, 0f);
        vc.vertex(m, x0, y0 + h, z0 + w).color(r, g, b, 0f);
        vc.vertex(m, x0, y0, z0 + w).color(r, g, b, a);
    }
}
