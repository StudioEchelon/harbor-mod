package gg.echelon.harbor.client.fx;

import gg.echelon.harbor.client.HarborUi;
import gg.echelon.harbor.client.HudOptions;
import gg.echelon.harbor.entity.CoconutEntity;
import gg.echelon.harbor.entity.DriftEntity;
import gg.echelon.harbor.entity.MineEntity;
import gg.echelon.harbor.entity.RumBottleEntity;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * WAYPOINTS DE RÉCUPÉRATION — un billboard monde (caméra-facing) au-dessus de
 * chaque objet flottant ramassable, avec son NOM écrit dans la plaque sombre de
 * {@code barrilwaypoint.png}. Les explosifs (mine dérivante, tonneau de poudre)
 * portent la plaque TEINTÉE EN ROUGE et un libellé sans ambiguïté : c'est une
 * information de survie, pas de la décoration.
 *
 * <p>Technique reprise telle quelle de {@link CrateFx} (non modifié) : quad
 * texturé sur {@code RenderLayer.getText(texture)}, face avant + dos en UV
 * miroir, {@link BillboardText#flush} entre chaque passe — jamais deux
 * {@link VertexConsumer} entrelacés.
 *
 * <h2>Mesures source (barrilwaypoint.png, 2264×617) — ne pas recalculer</h2>
 * <ul>
 *   <li>flèche : X 1028..1236, Y 26..216 (centre x ≈ 1132)</li>
 *   <li>plaque : X 306..1958, Y 270..514 (corps 270..488, bande d'ombre 488..515)</li>
 *   <li>corps déjà translucide (alpha 143 dans le PNG) → on ne réapplique
 *       AUCUN alpha par-dessus, sinon la plaque devient un fantôme</li>
 * </ul>
 * Ancrage : le bas du canevas (x = 1132, y = 617), posé {@link #HOVER} bloc
 * au-dessus du sommet de l'entité — tout le marqueur flotte donc au-dessus de
 * l'objet, rien ne rentre dedans.
 *
 * <h2>Coût</h2>
 * Zéro allocation par frame : les {@link Text} de libellé sont construits UNE
 * fois par entité et gardés en cache par UUID ; la liste de travail et ses
 * entrées sont un POOL réutilisé d'une frame à l'autre.
 */
public final class WaypointFx {

    private static final Identifier TEX =
            Identifier.of("harbor", "textures/gui/waypoint/barrilwaypoint.png");

    // ── géométrie source ──
    private static final float TEX_W = 2264f, TEX_H = 617f;
    private static final float ANCH_X = 1132f, ANCH_Y = 617f;   // bas du canevas, centré
    private static final float PLATE_L = 306f, PLATE_R = 1958f;
    private static final float BODY_T = 270f, BODY_B = 488f;    // corps, hors bande d'ombre
    private static final float TEXT_MARGIN = 40f;               // marge intérieure, en px source

    /** 1 px billboard ≈ 2,2 cm (même unité que CrateFx). */
    private static final float SCALE = 0.022f;
    /** px billboard par pixel source — la plaque fait 2,0 blocs de large. */
    private static final float PX = (2.0f / SCALE) / (PLATE_R - PLATE_L);

    // ── corps de la plaque, en px LOCAUX (repère billboard, +y = vers le BAS
    //    à l'écran à cause du scale négatif). Calculé une fois, jamais par frame.
    //    BODY_TOP ≈ -19,10 · BODY_BOT ≈ -7,10 · BODY_CY ≈ -13,10 · BODY_H ≈ 12,00
    private static final float BODY_TOP = (BODY_T - ANCH_Y) * PX;
    private static final float BODY_BOT = (BODY_B - ANCH_Y) * PX;
    private static final float BODY_CY = (BODY_TOP + BODY_BOT) / 2f;
    private static final float BODY_H = BODY_BOT - BODY_TOP;
    /** largeur utile intérieure de la plaque ≈ 86,5 px locaux. */
    private static final float INNER_W = (PLATE_R - PLATE_L - 2 * TEXT_MARGIN) * PX;
    /** hauteur d'une ligne du TextRenderer (constante MC). */
    private static final float LINE_H = 9f;
    /** marge intérieure verticale gardée libre dans le corps (px locaux). */
    private static final float PAD_Y = 2f;

    // Profondeurs du libellé, en px LOCAUX (négatif = vers la caméra). La plaque
    // vit à z = 0 / +0,01 sur RenderLayer.getText(), la SEULE couche de texte qui
    // ÉCRIT la profondeur (pas de writeMaskState → ALL_MASK + LEQUAL) : on décolle
    // franchement le libellé au lieu de compter sur un epsilon.
    private static final float Z_LABEL = -2.6f;
    private static final float Z_LABEL_SHADOW = -2.0f;

    private static final double HOVER = 0.55;        // au-dessus du sommet de l'entité
    private static final double STACK_STEP = 0.62;   // décalage anti-empilement

    private static final float RANGE = 32f, FADE_START = 24f;
    private static final int MAX_SHOWN = 12;

    private static final int CREAM = 0xF2E9DA;
    /** encre de l'ombre portée du libellé (brun très sombre, pas du noir pur). */
    private static final int INK = 0x140A04;
    /** teinte de la plaque pour les explosifs (multiplication sur le quad). */
    private static final int WARN_R = 255, WARN_G = 92, WARN_B = 78;

    private WaypointFx() {}

    // ── cache de libellés : un Text par entité, jamais par frame ──
    private static final Map<UUID, Text> LABELS = new HashMap<>();
    private static long lastSweep;

    /** entrée de travail réutilisée (pool) — pas d'allocation par frame. */
    private static final class Entry {
        Entity entity;
        Text label;
        boolean danger;
        double distSq;
        double stackY;
    }

    private static final List<Entry> POOL = new ArrayList<>();
    private static final List<Entry> WORK = new ArrayList<>();

    public static void render(WorldRenderContext context) {
        if (!HudOptions.waypoint.visible) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        VertexConsumerProvider consumers = context.consumers();
        if (mc.world == null || mc.player == null || consumers == null) return;
        if (mc.options.hudHidden) return;

        Vec3d cam = context.camera().getPos();
        long now = System.currentTimeMillis();

        // ── collecte : les MAX_SHOWN plus proches, dans le rayon ──
        WORK.clear();
        int n = 0;
        for (Entity e : mc.world.getEntities()) {
            if (!isSalvage(e)) continue;
            double d2 = e.squaredDistanceTo(cam.x, cam.y, cam.z);
            if (d2 > RANGE * RANGE) continue;
            while (POOL.size() <= n) POOL.add(new Entry());
            Entry en = POOL.get(n);
            en.entity = e;
            en.distSq = d2;
            en.danger = isDanger(e);
            en.label = label(e);
            en.stackY = 0;
            WORK.add(en);
            n++;
        }
        if (WORK.isEmpty()) { sweep(mc, now); return; }

        WORK.sort((a, b) -> Double.compare(a.distSq, b.distSq));
        while (WORK.size() > MAX_SHOWN) WORK.remove(WORK.size() - 1);

        // ── anti-empilement : deux marqueurs proches se décalent verticalement
        //    (même logique que CrateFx sur les caisses voisines) ──
        for (int i = 0; i < WORK.size(); i++) {
            Entry a = WORK.get(i);
            boolean moved = true;
            while (moved) {
                moved = false;
                for (int j = 0; j < i; j++) {
                    Entry b = WORK.get(j);
                    double dx = a.entity.getX() - b.entity.getX();
                    double dz = a.entity.getZ() - b.entity.getZ();
                    double dy = (a.entity.getY() + a.stackY) - (b.entity.getY() + b.stackY);
                    if (dx * dx + dz * dz < 2.5 * 2.5 && Math.abs(dy) < STACK_STEP * 0.9) {
                        a.stackY += STACK_STEP;
                        moved = true;
                    }
                }
            }
        }

        MatrixStack ms = context.matrixStack();
        TextRenderer tr = mc.textRenderer;
        var imm = consumers instanceof VertexConsumerProvider.Immediate i ? i : null;
        float tickDelta = context.tickCounter().getTickDelta(false);
        float userScale = HudOptions.waypoint.scale;

        for (Entry en : WORK) {
            float dist = (float) Math.sqrt(en.distSq);
            float fade = MathHelper.clamp(1f - (dist - FADE_START) / (RANGE - FADE_START), 0f, 1f);
            if (fade <= 0.02f) continue;

            // taille apparente : légère compensation de distance, PLAFONNÉE — de
            // loin le marqueur reste lisible, de près il n'écrase pas l'écran.
            float ds = MathHelper.clamp(dist / 12f, 1f, 1.7f) * userScale;

            Vec3d p = en.entity.getLerpedPos(tickDelta);
            ms.push();
            ms.translate(p.x - cam.x,
                         p.y + en.entity.getHeight() + HOVER + en.stackY - cam.y,
                         p.z - cam.z);
            ms.multiply(context.camera().getRotation());
            ms.scale(-SCALE * ds, -SCALE * ds, SCALE * ds);
            Matrix4f m = ms.peek().getPositionMatrix();

            // ═══ 1) plaque texturée (getText — translucide, respecte l'alpha du PNG) ═══
            int a = (int) (255 * fade);
            int cr = en.danger ? WARN_R : 255, cg = en.danger ? WARN_G : 255,
                cb = en.danger ? WARN_B : 255;
            VertexConsumer tex = consumers.getBuffer(RenderLayer.getText(TEX));
            float qx0 = (0 - ANCH_X) * PX, qx1 = (TEX_W - ANCH_X) * PX;
            float qy0 = (0 - ANCH_Y) * PX, qy1 = (TEX_H - ANCH_Y) * PX;
            texQuad(tex, m, qx0, qy0, qx1, qy1, a, cr, cg, cb, false);
            texQuad(tex, m, qx0, qy0, qx1, qy1, a, cr, cg, cb, true);
            BillboardText.flush(imm != null ? imm : consumers);

            // ═══ 2) libellé, centré dans le corps de la plaque ═══
            drawLabel(tr, en.label, ms, consumers, fade);
            BillboardText.flush(imm != null ? imm : consumers);

            ms.pop();
        }

        sweep(mc, now);
    }

    /** UUID vus à la dernière collecte — évite un balayage O(labels × entités). */
    private static final java.util.Set<UUID> SEEN = new java.util.HashSet<>();

    /** purge du cache de libellés (une fois toutes les 5 s, pas par frame). */
    private static void sweep(MinecraftClient mc, long now) {
        if (now - lastSweep < 5000) return;
        lastSweep = now;
        if (mc.world == null) { LABELS.clear(); SEEN.clear(); return; }
        SEEN.clear();
        for (Entry en : WORK) SEEN.add(en.entity.getUuid());
        // on ne garde que ce qui était visible au dernier passage : une entité
        // repassée à portée reconstruira son libellé une fois, c'est tout.
        LABELS.keySet().retainAll(SEEN);
    }

    private static boolean isSalvage(Entity e) {
        return e instanceof DriftEntity || e instanceof CoconutEntity
                || e instanceof RumBottleEntity || e instanceof MineEntity;
    }

    /** explosif : mine dérivante, ou débris variante 6 (tonneau de poudre). */
    private static boolean isDanger(Entity e) {
        return e instanceof MineEntity
                || (e instanceof DriftEntity d && d.variant() == 6);
    }

    /** libellé traduit, construit UNE fois par entité puis mis en cache. */
    private static Text label(Entity e) {
        return LABELS.computeIfAbsent(e.getUuid(), id -> {
            String key;
            if (e instanceof MineEntity) key = "harbor.waypoint.mine";
            else if (e instanceof CoconutEntity) key = "harbor.waypoint.coconut";
            else if (e instanceof RumBottleEntity) key = "harbor.waypoint.rum";
            else if (e instanceof DriftEntity d) {
                int v = MathHelper.clamp(d.variant(), 0, 9);
                key = "harbor.waypoint.drift." + v;
            } else key = "harbor.waypoint.drift.0";
            return Text.translatable(key).setStyle(HarborUi.BOLD);
        });
    }

    /**
     * LIBELLÉ dans le corps de la plaque — appelé avec {@code ms} déjà dans le
     * repère billboard (origine = bas du canevas, +y vers le BAS à l'écran).
     *
     * <p>Trois garanties, dans cet ordre :</p>
     * <ol>
     *   <li><b>Centrage réel.</b> On translate d'abord AU CENTRE du corps
     *       ({@link #BODY_CY}), puis on applique l'échelle. L'ancienne version
     *       divisait la position par l'échelle ({@code cy / fit}) : position et
     *       taille étaient mélangées dans la même matrice, et le moindre
     *       changement de l'une décalait l'autre.</li>
     *   <li><b>Jamais hors cadre.</b> L'échelle est plafonnée par la largeur utile
     *       ET par la hauteur du corps — le libellé rétrécit tout seul, il ne
     *       déborde ni à droite ni au-dessus du liseré.</li>
     *   <li><b>Toujours devant.</b> {@link net.minecraft.client.font.TextRenderer.TextLayerType#SEE_THROUGH}
     *       (test de profondeur ALWAYS, masque COLOR uniquement) + un décollement
     *       franc vers la caméra, et un flush entre l'ombre et le texte : aucune
     *       passe ne peut repeindre par-dessus.</li>
     * </ol>
     */
    private static void drawLabel(TextRenderer tr, Text label, MatrixStack ms,
                                  VertexConsumerProvider consumers, float fade) {
        if (label == null) return;
        int tw = tr.getWidth(label);
        if (tw <= 0) return;

        // échelle : plafonnée par la largeur utile ET par la hauteur du corps
        float fit = Math.min(1f, Math.min(INNER_W / tw, (BODY_H - PAD_Y) / LINE_H));
        if (fit <= 0.01f) return;

        int a = (int) (MathHelper.clamp(fade, 0f, 1f) * 255f);
        if (a < 8) return;
        int main = (a << 24) | CREAM;
        int shadow = ((int) (a * 0.70f) << 24) | INK;

        ms.push();
        ms.translate(0, BODY_CY, 0);      // centre exact du corps de la plaque
        ms.scale(fit, fit, 1f);           // z inchangé : les Z_LABEL restent en px locaux
        float tx = -tw / 2f;
        float ty = -LINE_H / 2f + 0.25f;  // centre optique d'un glyphe 9 px

        // ombre portée : décalée d'un demi-pixel, légèrement en arrière du texte
        ms.push();
        ms.translate(0, 0, Z_LABEL_SHADOW);
        tr.draw(label, tx + 0.7f, ty + 0.7f, shadow, false, ms.peek().getPositionMatrix(),
                consumers, TextRenderer.TextLayerType.SEE_THROUGH, 0, 0xF000F0);
        ms.pop();
        BillboardText.flush(consumers);

        ms.push();
        ms.translate(0, 0, Z_LABEL);
        tr.draw(label, tx, ty, main, false, ms.peek().getPositionMatrix(),
                consumers, TextRenderer.TextLayerType.SEE_THROUGH, 0, 0xF000F0);
        ms.pop();
        ms.pop();
    }

    /** quad texturé (repère billboard local) ; {@code back} = UV miroir (dos). */
    private static void texQuad(VertexConsumer vc, Matrix4f m, float x0, float y0, float x1, float y1,
                                int a, int r, int g, int b, boolean back) {
        if (a < 2) return;
        if (back) {
            vc.vertex(m, x1, y0, 0.01f).color(r, g, b, a).texture(0f, 0f).light(0xF000F0);
            vc.vertex(m, x1, y1, 0.01f).color(r, g, b, a).texture(0f, 1f).light(0xF000F0);
            vc.vertex(m, x0, y1, 0.01f).color(r, g, b, a).texture(1f, 1f).light(0xF000F0);
            vc.vertex(m, x0, y0, 0.01f).color(r, g, b, a).texture(1f, 0f).light(0xF000F0);
        } else {
            vc.vertex(m, x0, y0, 0f).color(r, g, b, a).texture(0f, 0f).light(0xF000F0);
            vc.vertex(m, x0, y1, 0f).color(r, g, b, a).texture(0f, 1f).light(0xF000F0);
            vc.vertex(m, x1, y1, 0f).color(r, g, b, a).texture(1f, 1f).light(0xF000F0);
            vc.vertex(m, x1, y0, 0f).color(r, g, b, a).texture(1f, 0f).light(0xF000F0);
        }
    }

    /** aperçu 2D pour l'éditeur de HUD (le billboard n'a pas de position écran). */
    public static float[] renderPreview(net.minecraft.client.gui.DrawContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        HudOptions.Hud o = HudOptions.waypoint;
        TextRenderer tr = mc.textRenderer;
        Text label = Text.translatable("harbor.waypoint.drift.1").setStyle(HarborUi.BOLD);
        float s = o.scale;
        float w = 96 * s, h = 26 * s;
        // chip fixe, calée en bas-gauche : l'élément n'est pas déplaçable.
        float x = 8, y = ctx.getScaledWindowHeight() - 118;
        gg.echelon.harbor.client.HarborShaders.rrect(ctx, x, y, w, h, 6f, 0xC8905A2B);
        gg.echelon.harbor.client.HarborShaders.outline(ctx, x, y, w, h, 6f, 1.1f, 0x807E4A2D);
        ctx.drawText(tr, label, (int) (x + (w - tr.getWidth(label)) / 2), (int) (y + h / 2 - 4),
                0xFFF2E9DA, false);
        return new float[]{x, y, w, h};
    }
}
