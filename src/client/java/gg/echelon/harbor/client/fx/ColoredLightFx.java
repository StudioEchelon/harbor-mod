package gg.echelon.harbor.client.fx;

import gg.echelon.harbor.client.ClientPerf;
import gg.echelon.harbor.HarborLights;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.block.Block;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * LUMIÈRE COLORÉE HARBOR — pilotage de la teinte de lightmap + bloom du bulbe.
 *
 * <p>Le vrai « ça éclaire en couleur » est fait par
 * {@code client.mixin.LightmapColorMixin} : il teinte l'axe lumière-bloc de la
 * lightmap vanilla vers la couleur des sources colorées proches. Résultat : une
 * lampe rouge baigne réellement de rouge les surfaces qu'elle éclaire, sans
 * halo additif « sale », de jour comme de nuit.</p>
 *
 * <p>Cette classe :</p>
 * <ol>
 *   <li>enregistre le rendu des blocs (couche + teinte du bloc lui-même via
 *       ColorProviderRegistry) — inchangé ;</li>
 *   <li>scanne les sources colorées proches (rayon 32, toutes les 10 ticks) ;</li>
 *   <li>en dérive une <b>teinte globale</b> (couleur + force) lissée, lue par le
 *       mixin de lightmap ;</li>
 *   <li>dessine un <b>bloom discret du bulbe</b> (2 coques billboard additives)
 *       pour que la source se lise comme émissive, sur UNE seule passe
 *       {@link RenderLayer#getLightning()} — jamais deux VertexConsumers
 *       entrelacés. Plus de « surface bleed » en quads (c'était le rendu sale).</li>
 * </ol>
 */
public final class ColoredLightFx {

    // ── scan des sources ────────────────────────────────────────────────────
    private static final int SCAN_RADIUS = 32;
    private static final int SCAN_RADIUS_Y = 16;
    private static final int MAX_RENDERED = 40;

    // ── teinte globale de lightmap ──────────────────────────────────────────
    /** rayon d'influence d'une source sur la teinte (blocs). */
    private static final double TINT_RANGE = 16.0;
    /** gain force→teinte (une lampe proche sature vite). */
    private static final float TINT_GAIN = 0.85f;   // teinte plus forte (était 0.55)
    /** force maxi de teinte (jamais 100 %, garde la lisibilité). */
    private static final float TINT_MAX = 1.0f;    // (était 0.92)
    /** lissage par tick (anti-pop en marchant). */
    private static final float TINT_SMOOTH = 0.18f;

    /** une source de lumière colorée détectée près du joueur. */
    private record Source(BlockPos pos, int color, boolean torch, boolean invisible, Block block) {}

    private static volatile List<Source> SOURCES = List.of();

    // état de teinte lu par LightmapColorMixin (main thread : tick + render).
    private static volatile float tintStrength = 0f;
    private static volatile float tintR = 1f, tintG = 1f, tintB = 1f;

    public static float tintStrength() { return tintStrength; }
    public static float tintR() { return tintR; }
    public static float tintG() { return tintG; }
    public static float tintB() { return tintB; }

    private ColoredLightFx() {}

    public static void init() {
        // torches : modèle vanilla torch → couche cutout
        for (Block b : HarborLights.TORCHES) {
            net.fabricmc.fabric.api.blockrenderlayer.v1.BlockRenderLayerMap.INSTANCE
                    .putBlock(b, RenderLayer.getCutout());
        }

        // TEINTE DU BLOC LUI-MÊME : les modèles lamp_tinted / torch_tinted portent
        // tintindex 0, on y injecte la couleur → plus de cube blanc générique.
        for (int i = 0; i < HarborLights.NAMES.length; i++) {
            int rgb = HarborLights.RGB[i];
            final int lampTint = saturate(rgb, 0.22f);   // plus saturé (était 0.12)
            final int torchTint = mixWhite(rgb, 0.22f);  // moins délavé, plus coloré (était 0.4)
            Block lamp = HarborLights.LAMP[i], torch = HarborLights.TORCH[i];
            net.fabricmc.fabric.api.client.rendering.v1.ColorProviderRegistry.BLOCK
                    .register((st, view, pos, idx) -> lampTint, lamp);
            net.fabricmc.fabric.api.client.rendering.v1.ColorProviderRegistry.ITEM
                    .register((stack, idx) -> lampTint, lamp.asItem());
            net.fabricmc.fabric.api.client.rendering.v1.ColorProviderRegistry.BLOCK
                    .register((st, view, pos, idx) -> torchTint, torch);
            net.fabricmc.fabric.api.client.rendering.v1.ColorProviderRegistry.ITEM
                    .register((stack, idx) -> torchTint, torch.asItem());
        }

        ClientPerf.tick("light-tick", client -> {
            if (client.world == null || client.player == null) {
                SOURCES = List.of();
                // laisse la teinte redescendre en douceur plutôt que couper net
                tintStrength += (0f - tintStrength) * TINT_SMOOTH;
                if (tintStrength < 0.002f) tintStrength = 0f;
                return;
            }
            long time = client.world.getTime();
            if (time % 10 == 0) scan(client);
            updateTint(client.player.getEyePos());
        });
    }

    // ────────────────────────────────────────────────────────────── scan ────

    private static void scan(MinecraftClient client) {
        BlockPos c = client.player.getBlockPos();
        List<Source> found = new ArrayList<>();
        BlockPos.Mutable m = new BlockPos.Mutable();
        int cx0 = (c.getX() - SCAN_RADIUS) >> 4, cx1 = (c.getX() + SCAN_RADIUS) >> 4;
        int cz0 = (c.getZ() - SCAN_RADIUS) >> 4, cz1 = (c.getZ() + SCAN_RADIUS) >> 4;
        int y0 = Math.max(client.world.getBottomY(), c.getY() - SCAN_RADIUS_Y);
        int y1 = Math.min(client.world.getTopY() - 1, c.getY() + SCAN_RADIUS_Y);
        for (int cx = cx0; cx <= cx1; cx++) {
            for (int cz = cz0; cz <= cz1; cz++) {
                var chunk = client.world.getChunkManager().getWorldChunk(cx, cz, false);
                if (chunk == null) continue;   // chunk pas chargé
                for (int x = cx << 4; x < (cx << 4) + 16; x++) {
                    for (int z = cz << 4; z < (cz << 4) + 16; z++) {
                        if (Math.abs(x - c.getX()) > SCAN_RADIUS
                                || Math.abs(z - c.getZ()) > SCAN_RADIUS) continue;
                        for (int y = y0; y <= y1; y++) {
                            Block b = chunk.getBlockState(m.set(x, y, z)).getBlock();
                            Integer col = HarborLights.COLORS.get(b);
                            if (col != null) {
                                found.add(new Source(new BlockPos(x, y, z), col,
                                        HarborLights.TORCHES.contains(b),
                                        HarborLights.INVISIBLE.contains(b), b));
                            }
                        }
                    }
                }
            }
        }
        found.sort(Comparator.comparingDouble(s -> s.pos.getSquaredDistance(c)));
        if (found.size() > MAX_RENDERED) found = found.subList(0, MAX_RENDERED);
        SOURCES = found;
    }

    // ─────────────────────────────────────────────── teinte globale ─────────

    /**
     * Agrège les sources proches en une teinte globale (couleur + force),
     * lissée dans le temps. Zéro allocation. Lue par LightmapColorMixin.
     */
    private static void updateTint(Vec3d eye) {
        List<Source> sources = SOURCES;
        float accR = 0f, accG = 0f, accB = 0f, infl = 0f;
        for (Source s : sources) {
            double d = Math.sqrt(s.pos.getSquaredDistance(eye.x, eye.y, eye.z));
            if (d >= TINT_RANGE) continue;
            // falloff doux + les torches pèsent un peu moins que les lampes
            float w = (float) (1.0 - d / TINT_RANGE);
            w *= w;
            if (s.torch) w *= 0.7f;
            float r = ((s.color >> 16) & 0xFF) / 255f;
            float g = ((s.color >> 8) & 0xFF) / 255f;
            float b = (s.color & 0xFF) / 255f;
            accR += r * w; accG += g * w; accB += b * w;
            infl += w;
        }

        float targetStrength = 0f, tr = tintR, tg = tintG, tb = tintB;
        if (infl > 0.0001f) {
            // couleur moyenne pondérée, normalisée (canal dominant = 1)
            float max = Math.max(accR, Math.max(accG, accB));
            if (max > 0.0001f) { tr = accR / max; tg = accG / max; tb = accB / max; }
            targetStrength = Math.min(TINT_MAX, infl * TINT_GAIN);
        }

        // lissage temporel : pas de saut de teinte quand on se déplace
        tintStrength += (targetStrength - tintStrength) * TINT_SMOOTH;
        if (tintStrength < 0.002f) tintStrength = 0f;
        tintR += (tr - tintR) * TINT_SMOOTH;
        tintG += (tg - tintG) * TINT_SMOOTH;
        tintB += (tb - tintB) * TINT_SMOOTH;
    }

    // ──────────────────────────────────────────────────────────── render ────

    public static void render(WorldRenderContext context) {
        List<Source> sources = SOURCES;
        if (sources.isEmpty()) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.world == null || client.player == null) return;

        MatrixStack matrices = context.matrixStack();
        Vec3d cam = context.camera().getPos();
        Quaternionf camRot = context.camera().getRotation();
        Vector3f right = new Vector3f(1, 0, 0).rotate(camRot);
        Vector3f up = new Vector3f(0, 1, 0).rotate(camRot);
        double now = System.nanoTime() / 1e9;
        boolean creative = client.player.getAbilities().creativeMode;

        matrices.push();
        matrices.translate(-cam.x, -cam.y, -cam.z);
        // UNE seule couche, une seule passe : jamais deux VertexConsumers ouverts.
        VertexConsumer vc = context.consumers().getBuffer(RenderLayer.getLightning());
        Matrix4f mat = matrices.peek().getPositionMatrix();

        for (Source s : sources) {
            double dist = Math.sqrt(s.pos.getSquaredDistance(cam.x, cam.y, cam.z));
            if (dist > 48) continue;
            float r = ((s.color >> 16) & 0xFF) / 255f;
            float g = ((s.color >> 8) & 0xFF) / 255f;
            float b = (s.color & 0xFF) / 255f;

            float cyOff = s.torch ? 0.72f : 0.5f;
            float px = s.pos.getX() + 0.5f, py = s.pos.getY() + cyOff, pz = s.pos.getZ() + 0.5f;

            // scintillement type flamme (déphasé par hash de position)
            float flick = 1f;
            if (s.torch) {
                double ph = (s.pos.getX() * 341873128712L + s.pos.getZ() * 132897987541L + s.pos.getY() * 31) % 6.283;
                flick = 0.86f + 0.14f * (float) (Math.sin(now * 9.0 + ph) * 0.6 + Math.sin(now * 23.0 + ph * 2) * 0.4);
            }
            float fade = (float) Math.min(1, Math.max(0, (48 - dist) / 10.0));
            float base = (s.torch ? 0.85f : 1f) * flick * fade;

            // ── BLOOM DU BULBE : 2 coques + cœur, discret, additif ───────────
            // (la couleur des SURFACES vient du mixin de lightmap, pas d'ici)
            float maxR = s.torch ? 1.1f : 1.5f;
            for (int l = 0; l < HALO_R.length; l++) {
                float rad = maxR * HALO_R[l] * (s.torch ? (0.94f + 0.06f * flick) : 1f);
                billboard(vc, mat, right, up, px, py, pz, rad, r, g, b, HALO_A[l] * base);
            }
            // cœur légèrement surexposé (lerp 25 % vers le blanc), garde la teinte
            billboard(vc, mat, right, up, px, py, pz, maxR * 0.12f,
                    r + (1f - r) * 0.25f, g + (1f - g) * 0.25f, b + (1f - b) * 0.25f, 0.36f * base);

            // ── LUMIÈRE INVISIBLE : marqueur créatif (item en main) ──────────
            if (s.invisible && creative && (client.player.getMainHandStack().getItem() == s.block.asItem()
                    || client.player.getOffHandStack().getItem() == s.block.asItem())) {
                billboard(vc, mat, right, up, px, py, pz, 0.30f, r, g, b, 0.95f);
                billboard(vc, mat, right, up, px, py, pz, 0.18f, 1f, 1f, 1f, 0.95f);
            }
        }
        matrices.pop();
    }

    /** coques du bloom : rayon relatif / alpha (falloff doux, saturé). */
    private static final float[] HALO_R = {0.30f, 0.62f, 1.0f};
    private static final float[] HALO_A = {0.30f, 0.15f, 0.06f};

    /** quad carré face caméra, dégradé additif du centre (alpha a) vers les bords (0). */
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

    /** éclaircit sans désaturer (on pousse la composante dominante). */
    private static int saturate(int rgb, float k) {
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        int max = Math.max(r, Math.max(g, b));
        if (max <= 0) return rgb;
        float boost = 1f + k;
        r = Math.min(255, (int) (r * boost));
        g = Math.min(255, (int) (g * boost));
        b = Math.min(255, (int) (b * boost));
        return (r << 16) | (g << 8) | b;
    }

    /** interpolation vers le blanc (k = 0 → couleur pure, 1 → blanc). */
    private static int mixWhite(int rgb, float k) {
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        r = (int) (r + (255 - r) * k);
        g = (int) (g + (255 - g) * k);
        b = (int) (b + (255 - b) * k);
        return (r << 16) | (g << 8) | b;
    }
}
