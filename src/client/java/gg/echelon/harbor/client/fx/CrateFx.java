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
import java.util.Iterator;
import java.util.List;

/**
 * CRATE FX — la roulette CS:GO, en WORLD-SPACE au-dessus du coffre.
 * L'habillage est le billboard texturé {@code coffre.png} (panneau orange graffiti
 * « COFFRE », flèche pointant vers la caisse). La roulette d'items défile DANS la
 * zone intérieure brun foncé du panneau (« zone shadow »), clippée en douceur par
 * un voile dégradé couleur du fond, jamais hors cadre.
 *
 * Mesures source (coffre.png, 2278×1250, scannées à l'alpha/teinte) :
 *   pointe de flèche : (1138.5, 1226)      panneau : x 222..2056, y 424..1168
 *   zone shadow (fill 193,120,46) : x 312..1966, y 524..1072 (coffre graffiti
 *   jusqu'à y≈662 au centre → bande utile y 670..1072)
 * Mapping : panneau = 2,2 blocs de large → PX = 0.05453 unité-billboard / pixel
 * source (l'espace billboard reste le « px » historique : SCALE=0.022 bloc/px).
 * Origine locale = pointe de la flèche, ancrée 0,5 bloc au-dessus du bloc.
 *
 * PASSES STRICTEMENT SÉPARÉES, flush entre chaque (jamais deux VertexConsumers
 * entrelacés — convention du projet) :
 *   1. particules monde       (DebugQuads)
 *   2. panneau texturé        (getText(coffre.png))
 *   3. curseur                (DebugQuads)
 *   4. items                  (layers de l'ItemRenderer)
 *   5. voiles de clip bords   (DebugQuads, par-dessus les items)
 *   6. texte                  (layers du TextRenderer)
 *   7. glow / burst           (Lightning)
 *
 * Anti-empilement : liste d'anims (une par caisse) ; ré-ouvrir la même caisse
 * remplace son anim ; deux caisses proches (< 2,6 blocs) empilent leurs
 * billboards verticalement (+1,45 bloc) au lieu de se superposer.
 *
 * Apparition : scale 0→1 ease-out back (overshoot), 300 ms, ancrée sur la pointe
 * (le panneau « pousse » depuis la caisse) + fondu alpha. Le défilement ne
 * démarre qu'après. Disparition inverse en 150 ms.
 */
public final class CrateFx {

    private static final Identifier TEX = Identifier.of("harbor", "textures/gui/harbor/coffre.png");

    // ── timeline (secondes) ──
    private static final double APPEAR = 0.30;   // pop scale 0→1 (ease-out back)
    private static final double ROLL_S = 3.4;    // défilement (après APPEAR)
    private static final double END_S = APPEAR + ROLL_S + 1.6;   // fin totale
    private static final double VANISH = 0.15;   // repli final (inverse, plus court)
    private static final int START_IDX = 2;      // slot de départ de la bande

    // ── géométrie, en unités "px billboard" (multipliées par SCALE) ──
    private static final float SCALE = 0.022f;   // 1 px ≈ 2,2 cm
    private static final float PX = 0.05453f;    // px billboard / pixel de coffre.png (panneau = 2,2 blocs)
    private static final float TEX_W = 2278f, TEX_H = 1250f;
    private static final float TIP_X = 1138.5f, TIP_Y = 1226f;   // pointe de flèche (source)
    // zone shadow, relative à la pointe (origine locale, +y vers le BAS après flip nametag)
    private static final float IN_L = (312f - TIP_X) * PX;    // ≈ -45.1
    private static final float IN_R = (1966f - TIP_X) * PX;   // ≈ +45.1
    private static final float IN_T = (524f - TIP_Y) * PX;    // ≈ -38.3 (haut, sous liseré)
    private static final float IN_B = (1072f - TIP_Y) * PX;   // ≈ -8.4  (bas)
    private static final float SAFE_T = (670f - TIP_Y) * PX;  // ≈ -30.3 (sous le coffre graffiti)
    private static final float REEL_Y = -22.5f;  // centre de la bande d'icônes
    private static final float PITCH = 20f;      // écart entre icônes
    private static final float ICON = 14f;       // taille d'une icône
    private static final float CLIP_X = 41f;     // demi-largeur utile de la bande
    private static final double TIP_HOVER = 1.0; // pointe à +0,5 au-dessus du bloc (pos = centre bloc)
    private static final double STACK_STEP = 1.45;  // décalage vertical si caisses proches

    // fill de la zone shadow (193,120,46) — pour les voiles de clip
    private static final float INK_R = 193f / 255f, INK_G = 120f / 255f, INK_B = 46f / 255f;

    private static final float RANGE = 40f, FADE_START = 30f;

    private static final int[] RARITY_COLOR = {0xFFFFFF, 0x4FA8FF, 0xB05CFF, 0xFFC94A};
    private static final String[] RARITY_NAME = {"Commun", "Rare", "Épique", "Légendaire"};

    /** anims actives, une par caisse (jamais deux au même bloc). */
    private static final List<Anim> ANIMS = new ArrayList<>();

    private static final class Anim {
        final Vec3d pos;                 // centre du bloc
        final double stackY;             // décalage vertical anti-superposition
        final List<ItemStack> reel = new ArrayList<>();
        final int winIndex;
        final int rarity;
        final long startNanos = System.nanoTime();
        int lastTick = -1;               // dernier slot "cliqué" (son)
        Text label;                      // « Nom · Rareté », construit une seule fois

        Anim(CrateOpenPayload p, double stackY) {
            this.pos = Vec3d.ofCenter(p.pos());
            this.stackY = stackY;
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

    public static void handle(CrateOpenPayload payload) {
        Vec3d pos = Vec3d.ofCenter(payload.pos());
        // ré-ouverture de la même caisse : on remplace (jamais deux anims au même bloc)
        ANIMS.removeIf(a -> a.pos.squaredDistanceTo(pos) < 0.01);
        // caisses voisines déjà animées : on empile verticalement au lieu de superposer
        double stack = 0;
        boolean moved = true;
        while (moved) {
            moved = false;
            for (Anim a : ANIMS) {
                double dx = a.pos.x - pos.x, dz = a.pos.z - pos.z;
                double dy = (a.pos.y + a.stackY) - (pos.y + stack);
                if (dx * dx + dz * dz < 2.6 * 2.6 && Math.abs(dy) < STACK_STEP * 0.9) {
                    stack += STACK_STEP;
                    moved = true;
                }
            }
        }
        ANIMS.add(new Anim(payload, stack));
    }

    /**
     * Angle d'ouverture du couvercle (degrés) pour la crate à {@code pos} — piloté par
     * l'anim de roulette en cours. Interrogé par CrateRenderer (BER), pas d'état côté serveur.
     * Léger tremblement pendant le roll, ouverture franche à la révélation, refermeture.
     */
    public static float lidAngle(net.minecraft.util.math.BlockPos pos) {
        Anim a = null;
        for (Anim c : ANIMS) {
            if (Math.abs(c.pos.x - (pos.getX() + 0.5)) < 0.01
                    && Math.abs(c.pos.y - (pos.getY() + 0.5)) < 0.01
                    && Math.abs(c.pos.z - (pos.getZ() + 0.5)) < 0.01) { a = c; break; }
        }
        if (a == null) return 0f;
        double t = a.age() - APPEAR;         // le couvercle ne bouge qu'une fois le panneau posé
        if (t < 0) return 0f;
        if (t < ROLL_S) {
            // anticipation : le couvercle vibre, amplitude croissante
            return (float) (Math.sin(t * 42) * 2.5 * Math.min(1, t / ROLL_S));
        }
        double rt = t - ROLL_S;
        final float MAX = 46f;
        final double OPEN = 0.35, CLOSE = 0.6, HOLD = (END_S - APPEAR - ROLL_S) - OPEN - CLOSE;
        if (rt < OPEN) { float p = (float) (rt / OPEN); return MAX * (1f - (1f - p) * (1f - p)); }
        if (rt < OPEN + HOLD) return MAX;
        float p = (float) Math.min(1, (rt - OPEN - HOLD) / CLOSE);
        return MAX * (1f - p * p);
    }

    // ── easing : rapide puis décélère, s'arrête PILE sur le gagnant ──
    private static double reelCenter(Anim a, double tRoll) {
        double p = MathHelper.clamp(tRoll / ROLL_S, 0.0, 1.0);
        double ease = 1.0 - Math.pow(1.0 - p, 3.0);
        return START_IDX + (a.winIndex - START_IDX) * ease;
    }

    /** ease-out back (overshoot léger) — apparition du panneau. */
    private static float easeOutBack(float p) {
        final float c3 = 1.70158f;
        float q = p - 1f;
        return 1f + (c3 + 1f) * q * q * q + c3 * q * q;
    }

    // ══════════════════════════ RENDU ══════════════════════════
    public static void render(WorldRenderContext context) {
        if (ANIMS.isEmpty()) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        VertexConsumerProvider consumers = context.consumers();
        if (mc.world == null || consumers == null) { return; }
        for (Iterator<Anim> it = ANIMS.iterator(); it.hasNext(); ) {
            Anim a = it.next();
            if (a.age() > END_S) it.remove();
        }
        // copie de travail : renderOne peut jouer des sons mais ne modifie pas la liste
        for (Anim a : List.copyOf(ANIMS)) renderOne(context, mc, consumers, a);
    }

    private static void renderOne(WorldRenderContext context, MinecraftClient mc,
                                  VertexConsumerProvider consumers, Anim a) {
        double t = a.age();
        // Provider immédiat : on flushe explicitement entre chaque passe (jamais deux
        // VertexConsumers entrelacés — convention du projet, cf. RaftRenderer/RaftMiniature).
        VertexConsumerProvider.Immediate imm =
                consumers instanceof VertexConsumerProvider.Immediate i ? i : null;

        Vec3d cam = context.camera().getPos();
        float dist = (float) Math.sqrt(a.pos.squaredDistanceTo(cam));
        float distFade = MathHelper.clamp(1f - (dist - FADE_START) / (RANGE - FADE_START), 0f, 1f);

        // ── apparition / disparition : scale ancré sur la pointe + fondu alpha ──
        float pop;      // scale du panneau (0→1 overshoot→1→0)
        float lifeFade; // alpha
        if (t < APPEAR) {
            float p = (float) (t / APPEAR);
            pop = easeOutBack(p);
            lifeFade = Math.min(1f, p * 2f);
        } else if (t > END_S - VANISH) {
            float p = (float) ((END_S - t) / VANISH);   // 1 → 0
            pop = p * p;
            lifeFade = p;
        } else {
            pop = 1f;
            lifeFade = 1f;
        }
        float fade = distFade * lifeFade;

        double tRoll = Math.max(0.0, t - APPEAR);       // le défilement attend la fin du pop
        double roll = MathHelper.clamp(tRoll / ROLL_S, 0.0, 1.0);
        boolean revealed = tRoll >= ROLL_S;
        double rt = tRoll - ROLL_S;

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
                a, tRoll, roll, revealed, rt, cr, cg, cb, cam);
        ms.pop();
        flush(imm);   // fin passe particules

        if (fade <= 0.02f || pop <= 0.01f) { ticks(a, tRoll, mc); return; }

        // ═══ billboard : origine = POINTE DE LA FLÈCHE, +y vers le BAS (flip nametag).
        // Le pop scale s'applique ici → le panneau grandit depuis la pointe, donc
        // depuis la caisse. Matrice partagée par les passes 2 → 7. ═══
        ms.push();
        ms.translate(a.pos.x - cam.x, a.pos.y + TIP_HOVER + a.stackY - cam.y, a.pos.z - cam.z);
        ms.multiply(context.camera().getRotation());
        ms.scale(-SCALE, -SCALE, SCALE);
        ms.scale(pop, pop, pop);
        Matrix4f m = ms.peek().getPositionMatrix();

        // ═══ 2) PANNEAU TEXTURÉ coffre.png (getText — translucide, respecte l'alpha) ═══
        int pa = (int) (255 * fade);
        VertexConsumer tex = consumers.getBuffer(RenderLayer.getText(TEX));
        float qx0 = -TIP_X * PX, qx1 = (TEX_W - TIP_X) * PX;
        float qy0 = -TIP_Y * PX, qy1 = (TEX_H - TIP_Y) * PX;
        // face avant + dos (uv miroir) — même pattern que OverheadFx (emotes)
        texQuad(tex, m, qx0, qy0, qx1, qy1, 0f, 0f, 1f, 1f, pa, false);
        texQuad(tex, m, qx0, qy0, qx1, qy1, 0f, 0f, 1f, 1f, pa, true);
        flush(imm);   // fin passe panneau texturé

        // ═══ 3) CURSEUR (DebugQuads) — repère central de la bande ═══
        VertexConsumer solid = consumers.getBuffer(RenderLayer.getDebugQuads());
        quad(solid, m, -1.1f, SAFE_T, 1.1f, IN_B,
                revealed ? cr : 0.96f, revealed ? cg : 0.93f, revealed ? cb : 0.88f,
                0.9f * fade, -0.25f);
        flush(imm);   // fin passe curseur — AVANT d'ouvrir les layers d'items

        // ═══ 4) ITEMS (layers de l'ItemRenderer) — DANS la zone shadow ═══
        double center = reelCenter(a, tRoll);
        var itemRenderer = mc.getItemRenderer();
        for (int i = 0; i < a.reel.size(); i++) {
            float dx = (float) ((i - center) * PITCH);
            if (Math.abs(dx) > CLIP_X + PITCH) continue;
            ItemStack st = a.reel.get(i);
            if (st.isEmpty()) continue;
            float edge = MathHelper.clamp((CLIP_X - Math.abs(dx)) / PITCH, 0f, 1f);   // clip doux
            if (edge <= 0.02f) continue;
            float sc = ICON * (0.72f + 0.28f * edge) * edge;
            if (revealed && i == a.winIndex) {
                sc = ICON * (1f + 0.22f * (float) Math.abs(Math.sin(rt * 6)));        // pulse
            }
            ms.push();
            ms.translate(dx, REEL_Y, -0.6f);
            ms.scale(-sc, -sc, sc);   // annule le flip nametag : item droit, non miroité
            itemRenderer.renderItem(st, ModelTransformationMode.FIXED, 0xF000F0,
                    OverlayTexture.DEFAULT_UV, ms, consumers, null, 0);
            ms.pop();
        }
        flush(imm);   // fin passe items (inclut les items-mesh custom : harpon/tromblon/canon…)

        // ═══ 5) VOILES DE CLIP (DebugQuads) — dégradés couleur du fond, PAR-DESSUS
        // les items : la bande meurt dans le cadre, rien ne déborde de la zone. ═══
        solid = consumers.getBuffer(RenderLayer.getDebugQuads());
        for (int i = 0; i < 5; i++) {
            float x = CLIP_X + 1.5f - i * 2.2f;
            float al = (0.9f - i * 0.17f) * fade;
            quad(solid, m, x - 2.2f, SAFE_T, x, IN_B, INK_R, INK_G, INK_B, al, -0.70f);
            quad(solid, m, -x, SAFE_T, -x + 2.2f, IN_B, INK_R, INK_G, INK_B, al, -0.70f);
        }
        flush(imm);   // fin passe voiles

        // ═══ 6) TEXTE (layers du TextRenderer) — nom · rareté, sous la bande ═══
        if (revealed) {
            TextRenderer tr = mc.textRenderer;
            if (a.label == null) {
                a.label = Text.literal(a.winner().getName().getString())
                        .setStyle(HarborUi.FONT.withColor(TextColor.fromRgb(rc)))
                        .append(Text.literal(" · " + RARITY_NAME[a.rarity])
                                .setStyle(HarborUi.FONT.withColor(TextColor.fromRgb(0xF3E4C8))));
            }
            // alpha 0..255 gardé en int AVANT le <<24 : l'ancien test « ta > 0x08000000 »
            // débordait en négatif à pleine opacité (alpha 255 → 0xFF000000 < 0) et
            // faisait disparaître le texte de près.
            int a8 = (int) (Math.min(1f, (float) rt * 3f) * fade * 255);
            if (a8 > 8) {
                int w = tr.getWidth(a.label);
                // tient TOUJOURS dans la zone shadow : échelle plafonnée par la largeur
                float ts = Math.min(0.65f, (CLIP_X * 2f - 4f) / Math.max(1, w));
                ms.push();
                ms.translate(0, -14.3f, -0.8f);   // sous la bande, au-dessus du bord bas
                ms.scale(ts, ts, 1f);
                Matrix4f tm = ms.peek().getPositionMatrix();
                tr.draw(a.label, -w / 2f, 0, 0xFFFFFF | (a8 << 24), false, tm, consumers,
                        TextRenderer.TextLayerType.SEE_THROUGH, 0, 0xF000F0);
                ms.pop();
            }
        }
        flush(imm);   // fin passe texte

        // ═══ 7) GLOW / BURST (Lightning) ═══
        VertexConsumer glow = consumers.getBuffer(RenderLayer.getLightning());
        // halo du curseur
        float chalo = 0.30f + 0.35f * (float) roll;
        quad(glow, m, -2.6f, SAFE_T, 2.6f, IN_B,
                (revealed ? cr : 1f) * chalo, (revealed ? cg : 1f) * chalo,
                (revealed ? cb : 1f) * chalo, 0.5f * fade, -0.30f);
        if (revealed && rt < 0.9) {
            float p = (float) (rt / 0.9);
            float ring = 12f + p * 46f;
            ms.push();
            ms.translate(0, REEL_Y, 0);   // burst centré sur l'item gagnant
            ringQuads(glow, ms.peek().getPositionMatrix(), ring, 2.0f + p * 1.4f,
                    cr, cg, cb, (1 - p) * 0.85f * fade);
            ms.pop();
        }
        ms.pop();
        flush(imm);   // fin passe glow

        ticks(a, tRoll, mc);
    }

    /** Flush explicite du batch immédiat : clôt la passe courante avant d'en ouvrir une autre. */
    private static void flush(VertexConsumerProvider.Immediate imm) {
        if (imm != null) imm.draw();
    }

    /** ticks sonores de roulette (note block, pitch montant). */
    private static void ticks(Anim a, double tRoll, MinecraftClient mc) {
        if (tRoll <= 0) return;   // le défilement (et ses ticks) attend la fin du pop
        int slot = (int) Math.floor(reelCenter(a, tRoll) + 0.5);
        if (slot != a.lastTick && tRoll < ROLL_S + 0.05) {
            a.lastTick = slot;
            float pitch = 0.7f + 1.1f * (float) Math.min(1, tRoll / ROLL_S);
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
        if (!revealed && t > 0) {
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

    /** quad texturé (repère billboard local) ; {@code back} = uv miroir (dos). */
    private static void texQuad(VertexConsumer vc, Matrix4f m, float x0, float y0, float x1, float y1,
                                float u0, float v0, float u1, float v1, int a, boolean back) {
        if (a < 2) return;
        if (back) {
            vc.vertex(m, x1, y0, 0.01f).color(255, 255, 255, a).texture(u0, v0).light(0xF000F0);
            vc.vertex(m, x1, y1, 0.01f).color(255, 255, 255, a).texture(u0, v1).light(0xF000F0);
            vc.vertex(m, x0, y1, 0.01f).color(255, 255, 255, a).texture(u1, v1).light(0xF000F0);
            vc.vertex(m, x0, y0, 0.01f).color(255, 255, 255, a).texture(u1, v0).light(0xF000F0);
        } else {
            vc.vertex(m, x0, y0, 0f).color(255, 255, 255, a).texture(u0, v0).light(0xF000F0);
            vc.vertex(m, x0, y1, 0f).color(255, 255, 255, a).texture(u0, v1).light(0xF000F0);
            vc.vertex(m, x1, y1, 0f).color(255, 255, 255, a).texture(u1, v1).light(0xF000F0);
            vc.vertex(m, x1, y0, 0f).color(255, 255, 255, a).texture(u1, v0).light(0xF000F0);
        }
    }

    /** quad plan (repère billboard local), z négatif = plus proche de la caméra. */
    private static void quad(VertexConsumer vc, Matrix4f m, float x0, float y0, float x1, float y1,
                             float r, float g, float b, float a, float z) {
        if (a <= 0.004f) return;
        vc.vertex(m, x0, y0, z).color(r, g, b, a);
        vc.vertex(m, x0, y1, z).color(r, g, b, a);
        vc.vertex(m, x1, y1, z).color(r, g, b, a);
        vc.vertex(m, x1, y0, z).color(r, g, b, a);
    }

    /** anneau de burst : 20 segments autour de l'origine locale. */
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
