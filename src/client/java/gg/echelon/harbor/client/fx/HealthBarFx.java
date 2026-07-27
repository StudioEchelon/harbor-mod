package gg.echelon.harbor.client.fx;

import gg.echelon.harbor.client.HarborUi;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;
import org.joml.Matrix4f;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * HEALTHBARS MODERNES au-dessus des entités : grande capsule lisible à coins
 * doux, remplissage vert→ambre→rouge interpolé (lerp vers la vie réelle),
 * traînée des dégâts en deux temps (flash blanc bref puis ghost rouge qui
 * fond), nom + ❤ PV, fondu selon la distance. État mutable réutilisé — pas
 * d'allocation par frame.
 */
public final class HealthBarFx {

    /** état mutable par entité (réutilisé — pas de record recréé par frame). */
    private static final class State {
        float shown, ghost;       // barre lissée + traînée de dégâts
        long lastSeen, nameAt;
        Text label;               // "❤ 12  Nom" mis en cache (refresh 0.5 s)
    }

    private static final Map<UUID, State> SHOWN = new ConcurrentHashMap<>();

    private static final float RANGE = 26f;        // portée max (blocs)
    private static final float FADE_START = 18f;   // début du fondu distance

    private HealthBarFx() {}

    public static void render(WorldRenderContext context) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null || mc.player == null || mc.options.hudHidden) return;
        long now = net.minecraft.util.Util.getMeasuringTimeMs();
        float tickDelta = context.tickCounter().getTickDelta(false);
        var cam = context.camera();
        var cp = cam.getPos();
        MatrixStack ms = context.matrixStack();
        TextRenderer tr = mc.textRenderer;

        SHOWN.entrySet().removeIf(e -> now - e.getValue().lastSeen > 4000);

        for (Entity ent : mc.world.getEntities()) {
            if (!(ent instanceof LivingEntity le) || !le.isAlive()) continue;
            if (le == mc.player && mc.options.getPerspective().isFirstPerson()) continue;
            double distSq = le.squaredDistanceTo(cp.x, cp.y, cp.z);
            if (distSq > RANGE * RANGE) continue;
            if (le.isInvisible()) continue;
            // ── pas de doublon avec TargetHud ──
            // L'entité VISÉE a déjà sa barre, en panneau écran fixe. Ici on ne
            // s'occupe que des AUTRES : rôles disjoints, une entité = une barre.
            UUID shown = gg.echelon.harbor.client.TargetHud.shownTarget();
            if (shown != null && shown.equals(le.getUuid())) continue;

            float pct = MathHelper.clamp(le.getHealth() / le.getMaxHealth(), 0f, 1f);
            boolean hurt = pct < 0.999f || le.hurtTime > 0;
            State s = SHOWN.get(le.getUuid());
            if (!hurt && s == null) continue;      // jamais blessé : pas de barre
            if (s == null) {
                s = new State();
                s.shown = pct;
                s.ghost = pct;
                SHOWN.put(le.getUuid(), s);
            }

            // lissage : la barre court vers la vie réelle, le ghost fond lentement
            s.shown = MathHelper.lerp(0.28f, s.shown, pct);
            s.ghost = Math.max(pct, MathHelper.lerp(0.05f, s.ghost, pct));
            s.lastSeen = now;
            if (pct >= 0.999f && s.ghost - pct < 0.01f && le.hurtTime == 0) continue; // resoigné

            // fondu selon la distance (18 → 26 blocs)
            float dist = (float) Math.sqrt(distSq);
            float fade = MathHelper.clamp(1f - (dist - FADE_START) / (RANGE - FADE_START), 0f, 1f);
            if (fade <= 0.02f) continue;

            var p = le.getLerpedPos(tickDelta);
            double y = le.getHeight() + (le.hasCustomName() || le instanceof net.minecraft.entity.player.PlayerEntity ? 0.70 : 0.44);

            ms.push();
            ms.translate(p.x - cp.x, p.y + y - cp.y, p.z - cp.z);
            ms.multiply(cam.getRotation());
            float sc = 0.024f;                     // plus GRANDE qu'avant
            ms.scale(-sc, -sc, sc);
            Matrix4f m = ms.peek().getPositionMatrix();

            float hw = 20f, h = 4.2f, c = h * 0.5f;   // c = rayon des coins
            // ── UNE seule passe getDebugQuads, formes disjointes, aucun glow additif ──
            // (avant : track + fill + ghost + reflet lightning empilés au même z en
            //  translucide = brouillard. Ici : track opaque, fill/ghost DEVANT, tout net.)
            VertexConsumer solid = context.consumers().getBuffer(RenderLayer.getDebugQuads());
            // track = le BRUN DU LISERÉ de la texture officielle (74,27,27) : ce
            // billboard 3D et le TargetHud 2D texturé lisent comme un seul objet.
            BillboardText.rrect(solid, m, -hw - 0.7f, -h - 0.7f, hw + 0.7f, 0.7f, c,
                    0.290f, 0.106f, 0.106f, 0.92f * fade, BillboardText.Z_PANEL);
            // traînée des dégâts : flash blanc collé à la barre, rouge au-delà (devant le track)
            float shownW = -hw + 2 * hw * Math.max(0.02f, s.shown);
            if (s.ghost > s.shown + 0.005f) {
                float ghostW = -hw + 2 * hw * s.ghost;
                float mid = Math.min(ghostW, shownW + hw * 0.10f);
                BillboardText.rrect(solid, m, shownW, -h, mid, 0, c, 0.96f, 0.94f, 0.88f, 0.95f * fade, -0.15f);
                if (ghostW > mid + 0.1f) {
                    BillboardText.rrect(solid, m, mid, -h, ghostW, 0, c, 0.82f, 0.20f, 0.16f, 0.9f * fade, -0.15f);
                }
            }
            // remplissage : orange-rouge de la texture officielle (255,97,66) à
            // pleine vie, puis ambre, puis rouge sombre — la couleur reste une
            // INFO (niveau de vie) tout en restant dans la famille de hpfull.png.
            float r, g, b;
            if (s.shown > 0.55f) { r = 1.00f; g = 0.380f; b = 0.259f; }
            else if (s.shown > 0.28f) { r = 0.95f; g = 0.72f; b = 0.22f; }
            else { r = 0.72f; g = 0.20f; b = 0.16f; }
            BillboardText.rrect(solid, m, -hw, -h, shownW, 0, c, r, g, b, 0.98f * fade, -0.15f);

            // nom + ❤ PV (cache 0.5 s — pas de Text rebâti par frame)
            boolean named = le.hasCustomName() || le instanceof net.minecraft.entity.player.PlayerEntity;
            if (named) {
                if (s.label == null || now - s.nameAt > 500) {
                    s.nameAt = now;
                    s.label = Text.literal("❤ " + (int) Math.ceil(le.getHealth()) + "  ")
                            .setStyle(HarborUi.FONT.withColor(net.minecraft.text.TextColor.fromRgb(0xFF6E63)))
                            .append(Text.literal(le.getDisplayName().getString())
                                    .setStyle(HarborUi.FONT.withColor(net.minecraft.text.TextColor.fromRgb(0xF2E9DA))));
                }
                // flush des formes (capsule + glow) AVANT le texte : passes séparées,
                // jamais deux VertexConsumers entrelacés (cf. BillboardText).
                BillboardText.flush(context.consumers());
                BillboardText.draw(tr, s.label, -tr.getWidth(s.label) / 2f, -h - 12.5f,
                        BillboardText.whiteAlpha(fade), ms, context.consumers());
            }
            ms.pop();
        }
    }
}
