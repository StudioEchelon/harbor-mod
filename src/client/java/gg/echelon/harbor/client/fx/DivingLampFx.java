package gg.echelon.harbor.client.fx;

import gg.echelon.harbor.client.ClientPerf;
import gg.echelon.harbor.HarborRaftItems;
import gg.echelon.harbor.entity.SubmarineEntity;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.block.enums.CameraSubmersionType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * LAMPE DE PLONGÉE — « je vois autour de moi dans le noir » SANS lag.
 *
 * <p>La vraie lumière dynamique par-bloc est ruineuse en Fabric sans lib. On
 * fait donc du 100 % CLIENT, zéro coût serveur, sur trois leviers cohérents
 * avec l'existant :</p>
 * <ol>
 *   <li>{@code DivingLampFogMixin} : sous l'eau, on repousse fortement la
 *       distance de fog et on éclaircit sa couleur (la pénombre se dissipe) ;</li>
 *   <li>{@code LightmapDiveMixin} : on relève la luminosité des texels sombres
 *       de la lightmap (même point d'injection que {@link ColoredLightFx}) —
 *       les surfaces proches redeviennent visibles ;</li>
 *   <li>ici : un HALO/CÔNE de lumière additif rendu devant le point de vue
 *       (billboards face-caméra, une seule passe {@link RenderLayer#getLightning()},
 *       exactement comme le bloom des lampes) → le ressenti d'un faisceau.</li>
 * </ol>
 *
 * <p>Actif quand le joueur TIENT la lampe (main ou seconde main) ET qu'il est
 * immergé, OU quand il PILOTE le sous-marin immergé (phares intégrés). Aucun
 * bloc de lumière posé, aucune entité spawnée, aucun paquet réseau.</p>
 */
public final class DivingLampFx {

    /** intensité lissée 0..1 (anti-clignotement à l'entrée/sortie de l'eau). */
    private static volatile float glow = 0f;
    /** vrai quand la source est le sous-marin (faisceau un peu plus large). */
    private static volatile boolean fromSub = false;

    private static final float SMOOTH = 0.14f;

    private DivingLampFx() {}

    public static float glow() { return glow; }
    public static boolean active() { return glow > 0.02f; }

    public static void init() {
        ClientPerf.tick("lamp-tick", client -> {
            float target = wants(client) ? 1f : 0f;
            glow += (target - glow) * SMOOTH;
            if (glow < 0.003f) glow = 0f;
        });
    }

    /** conditions d'allumage (tenu+immergé, ou sous-marin piloté immergé). */
    private static boolean wants(MinecraftClient client) {
        PlayerEntity p = client.player;
        if (p == null || client.world == null) return false;
        boolean sub = p.getVehicle() instanceof SubmarineEntity;
        boolean submerged = p.isSubmergedInWater()
                || (sub && p.getVehicle().isSubmergedInWater());
        if (!submerged) return false;
        boolean holding = p.getMainHandStack().isOf(HarborRaftItems.DIVING_LAMP)
                || p.getOffHandStack().isOf(HarborRaftItems.DIVING_LAMP);
        fromSub = sub && !holding;
        return holding || sub;
    }

    // ── FAISCEAU : cône additif de billboards devant la caméra ──────────
    /** distances des disques successifs (blocs). */
    private static final float[] STEP = {1.2f, 2.6f, 4.4f, 6.4f};
    /** rayon de chaque disque. */
    private static final float[] RAD = {0.7f, 1.4f, 2.3f, 3.2f};
    /** alpha de chaque disque (falloff). */
    private static final float[] ALPHA = {0.16f, 0.11f, 0.07f, 0.035f};

    public static void render(WorldRenderContext context) {
        float g = glow;
        if (g < 0.02f) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null) return;
        // uniquement sous l'eau : hors de l'eau le faisceau n'a pas de sens
        if (context.camera().getSubmersionType() != CameraSubmersionType.WATER) return;

        Vec3d cam = context.camera().getPos();
        Quaternionf rot = context.camera().getRotation();
        Vector3f fwd = new Vector3f(0, 0, -1).rotate(rot);
        Vector3f right = new Vector3f(1, 0, 0).rotate(rot);
        Vector3f up = new Vector3f(0, 1, 0).rotate(rot);

        float widen = fromSub ? 1.35f : 1f;   // phares du sous-marin : cône plus large
        // couleur douce cyan-blanc d'un phare de plongée
        float r = 0.62f, gc = 0.86f, b = 1.0f;

        MatrixStack matrices = context.matrixStack();
        matrices.push();
        matrices.translate(-cam.x, -cam.y, -cam.z);
        VertexConsumer vc = context.consumers().getBuffer(RenderLayer.getLightning());
        Matrix4f mat = matrices.peek().getPositionMatrix();

        // léger décalage vers l'avant/bas depuis l'œil (comme une lampe tenue)
        float ox = (float) cam.x + fwd.x * 0.4f - up.x * 0.15f;
        float oy = (float) cam.y + fwd.y * 0.4f - up.y * 0.15f;
        float oz = (float) cam.z + fwd.z * 0.4f - up.z * 0.15f;

        for (int i = 0; i < STEP.length; i++) {
            float px = ox + fwd.x * STEP[i];
            float py = oy + fwd.y * STEP[i];
            float pz = oz + fwd.z * STEP[i];
            billboard(vc, mat, right, up, px, py, pz, RAD[i] * widen, r, gc, b, ALPHA[i] * g);
        }
        // cœur lumineux juste devant l'œil
        billboard(vc, mat, right, up, ox + fwd.x * 0.6f, oy + fwd.y * 0.6f, oz + fwd.z * 0.6f,
                0.35f * widen, r + (1f - r) * 0.4f, gc + (1f - gc) * 0.4f, b, 0.22f * g);

        matrices.pop();
    }

    /** quad face-caméra, dégradé additif du centre (alpha a) vers les bords (0). */
    private static void billboard(VertexConsumer vc, Matrix4f mat, Vector3f right, Vector3f up,
                                  float x, float y, float z, float rad,
                                  float r, float g, float b, float a) {
        float[][] corners = CORNERS;
        for (int i = 0; i < 4; i++) {
            float[] c0 = corners[i], c1 = corners[(i + 1) % 4];
            vc.vertex(mat, x, y, z).color(r, g, b, a);
            vc.vertex(mat, x, y, z).color(r, g, b, a);
            vc.vertex(mat,
                    x + (right.x * c1[0] + up.x * c1[1]) * rad,
                    y + (right.y * c1[0] + up.y * c1[1]) * rad,
                    z + (right.z * c1[0] + up.z * c1[1]) * rad).color(r, g, b, 0f);
            vc.vertex(mat,
                    x + (right.x * c0[0] + up.x * c0[1]) * rad,
                    y + (right.y * c0[0] + up.y * c0[1]) * rad,
                    z + (right.z * c0[0] + up.z * c0[1]) * rad).color(r, g, b, 0f);
        }
    }

    private static final float[][] CORNERS = {{-1, -1}, {1, -1}, {1, 1}, {-1, 1}};
}
