package gg.echelon.harbor.client.fx;

import gg.echelon.harbor.client.HudOptions;
import gg.echelon.harbor.entity.CoconutEntity;
import gg.echelon.harbor.entity.DriftEntity;
import gg.echelon.harbor.entity.MineEntity;
import gg.echelon.harbor.entity.RumBottleEntity;
import gg.echelon.harbor.item.HarpoonItem;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;

/**
 * SÉLECTEUR DE HARPON — flèche flottante au-dessus des objets flottants
 * récupérables, affichée UNIQUEMENT quand le joueur tient un harpon ET que
 * l'objet est à sa portée de récupération.
 *
 * <p>C'est un choix de direction : plus de plaque ni de nom en permanence
 * au-dessus de chaque baril (l'océan en devenait illisible). La flèche
 * répond à une seule question, au moment où elle se pose : « est-ce que je
 * peux l'attraper d'ici ? ». Harpon à main = 6 blocs, harpon-fusil = 24.</p>
 *
 * <p>Rendu : quad texturé caméra-facing sur {@code RenderLayer.getText()}
 * (face + dos en UV miroir), technique reprise de {@link CrateFx}. Zéro
 * allocation par frame — les entrées sont un POOL réutilisé.</p>
 */
public final class WaypointFx {

    private static final Identifier TEX =
            Identifier.of("harbor", "textures/gui/waypoint/select.png");

    // ── géométrie source (select.png 2264×617, flèche mesurée au pixel) ──
    private static final float TEX_W = 2264f, TEX_H = 617f;
    private static final float ARROW_L = 1028f, ARROW_R = 1236f;
    private static final float ARROW_T = 26f, ARROW_B = 216f;
    /** ancre = POINTE de la flèche (bas, centrée) : elle désigne l'objet dessous. */
    private static final float ANCH_X = (ARROW_L + ARROW_R) / 2f, ANCH_Y = ARROW_B;

    /** 1 px billboard ≈ 2,2 cm (même unité que CrateFx). */
    private static final float SCALE = 0.022f;
    /** largeur voulue de la flèche, en blocs. */
    private static final float ARROW_BLOCKS = 0.62f;
    /** px billboard par pixel source. */
    private static final float PX = (ARROW_BLOCKS / SCALE) / (ARROW_R - ARROW_L);

    // coins du quad en px LOCAUX (repère billboard : +y = vers le BAS à l'écran,
    // à cause du scale négatif — la flèche vit donc AU-DESSUS de son ancre).
    private static final float QX0 = (ARROW_L - ANCH_X) * PX;
    private static final float QX1 = (ARROW_R - ANCH_X) * PX;
    private static final float QY0 = (ARROW_T - ANCH_Y) * PX;
    private static final float QY1 = 0f;

    // UV de la flèche seule (le reste du canevas est transparent : inutile de
    // pousser un quad de 2264 px de large pour 208 px d'encre).
    private static final float U0 = ARROW_L / TEX_W, U1 = ARROW_R / TEX_W;
    private static final float V0 = ARROW_T / TEX_H, V1 = ARROW_B / TEX_H;

    private static final double HOVER = 0.45;        // au-dessus du sommet de l'entité
    private static final double STACK_STEP = 0.55;   // décalage anti-empilement
    /** part de la portée sur laquelle la flèche apparaît en fondu (pas de pop). */
    private static final float FADE_FRAC = 0.15f;
    private static final int MAX_SHOWN = 12;

    /** teinte des explosifs (multiplication sur le quad) — mine, tonneau de poudre. */
    private static final int WARN_R = 255, WARN_G = 92, WARN_B = 78;

    private WaypointFx() {}

    /** entrée de travail réutilisée (pool) — pas d'allocation par frame. */
    private static final class Entry {
        Entity entity;
        boolean danger;
        double distSq;
        double stackY;
    }

    private static final List<Entry> POOL = new ArrayList<>();
    private static final List<Entry> WORK = new ArrayList<>();

    /** portée de récupération du harpon tenu, ou -1 si le joueur n'en tient pas.
     *  ARMEMENT : valeur EFFECTIVE (améliorée au labo) via le cache client
     *  LabClientState — jamais la base de l'item, jamais d'appel serveur. */
    private static double heldGrabRange(MinecraftClient mc) {
        ItemStack main = mc.player.getMainHandStack();
        if (main.getItem() instanceof HarpoonItem h)
            return gg.echelon.harbor.client.LabClientState.effectiveGrab(h);
        ItemStack off = mc.player.getOffHandStack();
        if (off.getItem() instanceof HarpoonItem h)
            return gg.echelon.harbor.client.LabClientState.effectiveGrab(h);
        return -1;
    }

    public static void render(WorldRenderContext context) {
        if (!HudOptions.waypoint.visible) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        VertexConsumerProvider consumers = context.consumers();
        if (mc.world == null || mc.player == null || consumers == null) return;
        if (mc.options.hudHidden) return;

        // PORTE D'ENTRÉE : pas de harpon en main → aucun marqueur, on sort avant
        // même de balayer les entités (le cas de loin le plus fréquent).
        double grab = heldGrabRange(mc);
        if (grab <= 0) return;

        Vec3d cam = context.camera().getPos();
        // la portée se mesure depuis le JOUEUR (c'est lui qui harponne), pas
        // depuis la caméra — sinon la 3e personne fausse le verdict.
        Vec3d origin = mc.player.getEyePos();
        double grabSq = grab * grab;

        WORK.clear();
        int n = 0;
        for (Entity e : mc.world.getEntities()) {
            if (!isSalvage(e)) continue;
            double d2 = e.squaredDistanceTo(origin.x, origin.y, origin.z);
            if (d2 > grabSq) continue;
            while (POOL.size() <= n) POOL.add(new Entry());
            Entry en = POOL.get(n);
            en.entity = e;
            en.distSq = d2;
            en.danger = isDanger(e);
            en.stackY = 0;
            WORK.add(en);
            n++;
        }
        if (WORK.isEmpty()) return;

        WORK.sort((a, b) -> Double.compare(a.distSq, b.distSq));
        while (WORK.size() > MAX_SHOWN) WORK.remove(WORK.size() - 1);

        // ── anti-empilement : deux flèches proches se décalent verticalement ──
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
                    if (dx * dx + dz * dz < 2.0 * 2.0 && Math.abs(dy) < STACK_STEP * 0.9) {
                        a.stackY += STACK_STEP;
                        moved = true;
                    }
                }
            }
        }

        MatrixStack ms = context.matrixStack();
        var imm = consumers instanceof VertexConsumerProvider.Immediate i ? i : null;
        float tickDelta = context.tickCounter().getTickDelta(false);
        float userScale = HudOptions.waypoint.scale;
        float fadeSpan = Math.max(1f, (float) grab * FADE_FRAC);
        // respiration lente : la flèche « appelle » sans clignoter
        double bob = Math.sin(System.currentTimeMillis() / 320.0) * 0.055;

        VertexConsumer tex = consumers.getBuffer(RenderLayer.getText(TEX));
        for (Entry en : WORK) {
            float dist = (float) Math.sqrt(en.distSq);
            // fondu sur la dernière tranche de portée : au bord, la flèche
            // s'estompe au lieu de disparaître d'un coup.
            float fade = MathHelper.clamp((float) (grab - dist) / fadeSpan, 0f, 1f);
            int a = (int) (fade * 255f);
            if (a < 3) continue;

            Vec3d p = en.entity.getLerpedPos(tickDelta);
            ms.push();
            ms.translate(p.x - cam.x,
                         p.y + en.entity.getHeight() + HOVER + en.stackY + bob - cam.y,
                         p.z - cam.z);
            ms.multiply(context.camera().getRotation());
            ms.scale(-SCALE * userScale, -SCALE * userScale, SCALE * userScale);
            Matrix4f m = ms.peek().getPositionMatrix();

            int cr = en.danger ? WARN_R : 255;
            int cg = en.danger ? WARN_G : 255;
            int cb = en.danger ? WARN_B : 255;
            arrowQuad(tex, m, a, cr, cg, cb, false);
            arrowQuad(tex, m, a, cr, cg, cb, true);

            ms.pop();
        }
        BillboardText.flush(imm != null ? imm : consumers);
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

    /** quad de la flèche (repère billboard local) ; {@code back} = UV miroir (dos). */
    private static void arrowQuad(VertexConsumer vc, Matrix4f m,
                                  int a, int r, int g, int b, boolean back) {
        if (a < 2) return;
        float z = back ? 0.01f : 0f;
        float uL = back ? U1 : U0, uR = back ? U0 : U1;
        if (back) {
            vc.vertex(m, QX1, QY0, z).color(r, g, b, a).texture(uL, V0).light(0xF000F0);
            vc.vertex(m, QX1, QY1, z).color(r, g, b, a).texture(uL, V1).light(0xF000F0);
            vc.vertex(m, QX0, QY1, z).color(r, g, b, a).texture(uR, V1).light(0xF000F0);
            vc.vertex(m, QX0, QY0, z).color(r, g, b, a).texture(uR, V0).light(0xF000F0);
        } else {
            vc.vertex(m, QX0, QY0, z).color(r, g, b, a).texture(uL, V0).light(0xF000F0);
            vc.vertex(m, QX0, QY1, z).color(r, g, b, a).texture(uL, V1).light(0xF000F0);
            vc.vertex(m, QX1, QY1, z).color(r, g, b, a).texture(uR, V1).light(0xF000F0);
            vc.vertex(m, QX1, QY0, z).color(r, g, b, a).texture(uR, V0).light(0xF000F0);
        }
    }

    /** aperçu 2D pour l'éditeur de HUD (le billboard n'a pas de position écran). */
    public static float[] renderPreview(net.minecraft.client.gui.DrawContext ctx) {
        HudOptions.Hud o = HudOptions.waypoint;
        var tr = MinecraftClient.getInstance().textRenderer;
        Text label = Text.translatable("harbor.waypoint.preview")
                .setStyle(gg.echelon.harbor.client.HarborUi.BOLD);
        float s = o.scale;
        float w = 104 * s, h = 26 * s;
        // chip fixe, calée en bas-gauche : l'élément n'est pas déplaçable.
        float x = 8, y = ctx.getScaledWindowHeight() - 118;
        gg.echelon.harbor.client.HarborShaders.rrect(ctx, x, y, w, h, 6f, 0xC8905A2B);
        gg.echelon.harbor.client.HarborShaders.outline(ctx, x, y, w, h, 6f, 1.1f, 0x807E4A2D);
        ctx.drawText(tr, label, (int) (x + (w - tr.getWidth(label)) / 2), (int) (y + h / 2 - 4),
                0xFFF2E9DA, false);
        return new float[]{x, y, w, h};
    }
}
