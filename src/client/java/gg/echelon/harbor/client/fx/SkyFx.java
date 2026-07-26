package gg.echelon.harbor.client.fx;

import gg.echelon.harbor.client.WeatherFx;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Heightmap;
import org.joml.Matrix4f;

/**
 * CIEL DESSINÉ (les nuages vanilla à y=192 sont SOUS la mer, invisibles) :
 * — couche de nuages à mer+72 : value-noise 2D maison (pattern SeaFloorRelief)
 *   + drift lent, cellules de 16 blocs, empilement de 2-3 quads doux
 *   (getDebugQuads), bords estompés. Couleur/densité pilotées par la météo.
 * — AURORE : bandes ondulantes vert/cyan additives (getLightning), nuit calme.
 * Transitions lissées (blend continu entre profils météo).
 */
public final class SkyFx {

    private static final int CELL = 16;
    private static final int RADIUS = 160;
    private static final float CLOUD_ALT = 72f;   // au-dessus de la mer

    /** profil nuageux : seuil de couverture, gris, alpha, hauteur relative. */
    private record Profile(float threshold, float gray, float alpha, float lift,
                           float purple) {}

    private SkyFx() {}

    private static Profile profile(int type) {
        return switch (type) {
            case WeatherFx.SQUALL    -> new Profile(0.42f, 0.58f, 0.55f, 0f, 0f);
            case WeatherFx.STORM     -> new Profile(0.28f, 0.30f, 0.75f, -6f, 0.35f);
            case WeatherFx.MIST      -> new Profile(0.30f, 0.80f, 0.40f, -40f, 0f);
            case 5 /* LEAD_SKY  */   -> new Profile(0.12f, 0.24f, 0.85f, -18f, 0.10f);
            case 6 /* HURRICANE */   -> new Profile(0.08f, 0.16f, 0.90f, -10f, 0.45f);
            case 7 /* AURORA    */   -> new Profile(0.70f, 0.85f, 0.30f, 0f, 0f);
            default                  -> new Profile(0.62f, 0.94f, 0.45f, 0f, 0f);   // CALM épars
        };
    }

    // profil lissé (fondu ~3 s entre météos)
    private static float sThreshold = 0.62f, sGray = 0.94f, sAlpha = 0.45f, sLift = 0f, sPurple = 0f;
    private static long lastNanos = 0;

    public static void render(WorldRenderContext context) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.world == null || client.player == null) return;

        // lissage temporel du profil
        Profile target = profile(WeatherFx.type());
        long nowN = System.nanoTime();
        float dt = lastNanos == 0 ? 0.016f : Math.min(0.1f, (nowN - lastNanos) / 1e9f);
        lastNanos = nowN;
        float k = Math.min(1f, dt * 0.35f);
        sThreshold += (target.threshold - sThreshold) * k;
        sGray += (target.gray - sGray) * k;
        sAlpha += (target.alpha - sAlpha) * k;
        sLift += (target.lift - sLift) * k;
        sPurple += (target.purple - sPurple) * k;

        MatrixStack matrices = context.matrixStack();
        Vec3d cam = context.camera().getPos();
        double t = (client.world.getTime()
                + client.getRenderTickCounter().getTickDelta(true)) * 0.05;

        int px = (int) cam.x, pz = (int) cam.z;
        float seaY = client.world.getTopY(Heightmap.Type.MOTION_BLOCKING, px, pz) - 1;
        float baseY = seaY + CLOUD_ALT + sLift;
        float night = 1f - client.world.getAmbientDarkness() / 14f;
        // nuages plus sombres la nuit, modulés par le grade de nuit courant
        // (pleine lune = nuages argentés lisibles / nuit d'encre = ciel avalé)
        float lum = (0.35f + 0.65f * night) * gg.echelon.harbor.client.NightFx.skyDim();

        matrices.push();
        matrices.translate(-cam.x, -cam.y, -cam.z);
        VertexConsumer vc = context.consumers().getBuffer(RenderLayer.getDebugQuads());
        Matrix4f mat = matrices.peek().getPositionMatrix();

        // ── NUAGES : grille de cellules, densité par value-noise driftant ──
        double drift = t * 0.55;                 // dérive lente vers +X
        int gx0 = Math.floorDiv(px - RADIUS, CELL) * CELL;
        int gz0 = Math.floorDiv(pz - RADIUS, CELL) * CELL;
        for (int wx = gx0; wx <= gx0 + 2 * RADIUS; wx += CELL) {
            for (int wz = gz0; wz <= gz0 + 2 * RADIUS; wz += CELL) {
                double d = noise(wx - drift * 14, wz + drift * 5);
                float cover = (float) MathHelper.clamp((d - sThreshold) / 0.22, 0, 1);
                if (cover <= 0.02f) continue;
                double dist = Math.hypot(wx + CELL * 0.5 - cam.x, wz + CELL * 0.5 - cam.z);
                float fade = (float) MathHelper.clamp(1.15 - dist / RADIUS, 0, 1);
                if (fade < 0.03f) continue;
                float a = sAlpha * cover * fade;
                // empilement 2-3 quads décalés = faux volume (doux, comme avant)
                int layers = cover > 0.6f ? 3 : 2;
                double jit = hash01(wx, wz);
                for (int l = 0; l < layers; l++) {
                    float g = (sGray + l * 0.07f) * lum;
                    float rr = g + (l == 0 ? sPurple * 0.10f : 0f);
                    float bb = g + (l == 0 ? sPurple * 0.22f : 0f);
                    float grow = CELL * (0.55f + 0.25f * cover) * (1f - l * 0.16f);
                    float ox = (float) ((jit - 0.5) * 6 + l * 2.4);
                    float oz = (float) ((hash01(wz, wx) - 0.5) * 6 - l * 1.8);
                    float y = baseY + l * 2.6f
                            + (float) Math.sin(t * 0.4 + jit * 9) * 1.2f;
                    float cx2 = wx + CELL * 0.5f + ox, cz2 = wz + CELL * 0.5f + oz;
                    float aa = a * (1f - l * 0.22f);
                    vc.vertex(mat, cx2 - grow, y, cz2 - grow).color(rr, g, bb, aa * edge(wx - CELL, wz, drift));
                    vc.vertex(mat, cx2 + grow, y, cz2 - grow).color(rr, g, bb, aa * edge(wx + CELL, wz, drift));
                    vc.vertex(mat, cx2 + grow, y, cz2 + grow).color(rr, g, bb, aa * edge(wx + CELL, wz + CELL, drift));
                    vc.vertex(mat, cx2 - grow, y, cz2 + grow).color(rr, g, bb, aa * edge(wx - CELL, wz + CELL, drift));
                }
            }
        }

        // ── AURORE : bandes ondulantes additives, nuit uniquement ─────────
        if (WeatherFx.type() == 7 && night < 0.45f) {
            VertexConsumer add = context.consumers().getBuffer(RenderLayer.getLightning());
            for (int band = 0; band < 3; band++) {
                double ba = band * 1.1 + 0.4;
                double bx = Math.cos(ba), bz = Math.sin(ba);   // direction de la bande
                float y0 = seaY + 46 + band * 9;
                float h = 16f + band * 4;
                int segs = 26;
                float[] col = band == 1 ? new float[]{0.15f, 0.9f, 0.85f}    // cyan
                                        : new float[]{0.20f, 1.0f, 0.45f};   // vert
                for (int s = 0; s < segs; s++) {
                    double f0 = (s - segs / 2.0) * 11, f1 = f0 + 11;
                    double w0 = Math.sin(t * 0.7 + f0 * 0.04 + band * 2) * 14;
                    double w1 = Math.sin(t * 0.7 + f1 * 0.04 + band * 2) * 14;
                    float x0 = (float) (cam.x + bx * f0 - bz * (30 + band * 24 + w0));
                    float z0 = (float) (cam.z + bz * f0 + bx * (30 + band * 24 + w0));
                    float x1 = (float) (cam.x + bx * f1 - bz * (30 + band * 24 + w1));
                    float z1 = (float) (cam.z + bz * f1 + bx * (30 + band * 24 + w1));
                    float sway0 = (float) Math.sin(t * 1.1 + f0 * 0.09 + band) * 4;
                    float sway1 = (float) Math.sin(t * 1.1 + f1 * 0.09 + band) * 4;
                    float aa = 0.16f * (0.6f + 0.4f * (float) Math.sin(t * 0.9 + s * 0.5 + band * 3));
                    // rideau vertical : lumineux en bas, fondu vers le haut
                    add.vertex(mat, x0, y0 + sway0, z0).color(col[0], col[1], col[2], aa);
                    add.vertex(mat, x1, y0 + sway1, z1).color(col[0], col[1], col[2], aa);
                    add.vertex(mat, x1, y0 + h + sway1, z1).color(col[0], col[1], col[2], 0f);
                    add.vertex(mat, x0, y0 + h + sway0, z0).color(col[0], col[1], col[2], 0f);
                }
            }
        }
        matrices.pop();
    }

    /** estompe du bord : alpha selon la densité du voisin (bords qui fondent). */
    private static float edge(int x, int z, double drift) {
        double d = noise(x - drift * 14, z + drift * 5);
        return (float) MathHelper.clamp((d - sThreshold + 0.10) / 0.20, 0.15, 1.0);
    }

    // ── value-noise 2D maison, 2 octaves (pattern de SeaFloorRelief) ──────
    private static double noise(double x, double z) {
        return octave(0x5EAF00DL, x, z, 96) * 0.70 + octave(0x5EAF00DL ^ 0x9E37L, x, z, 34) * 0.30;
    }

    private static double octave(long seed, double x, double z, int cell) {
        int gx = (int) Math.floor(x / cell), gz = (int) Math.floor(z / cell);
        double fx = x / cell - gx, fz = z / cell - gz;
        double a = rand(seed, gx, gz), b = rand(seed, gx + 1, gz);
        double c = rand(seed, gx, gz + 1), d = rand(seed, gx + 1, gz + 1);
        double ux = fx * fx * (3 - 2 * fx), uz = fz * fz * (3 - 2 * fz);
        return a + (b - a) * ux + (c - a) * uz + (a - b - c + d) * ux * uz;
    }

    private static double rand(long seed, int gx, int gz) {
        long h = seed ^ (gx * 341873128712L) ^ (gz * 132897987541L);
        h = (h ^ (h >>> 33)) * 0xFF51AFD7ED558CCDL;
        h = (h ^ (h >>> 33)) * 0xC4CEB9FE1A85EC53L;
        return ((h >>> 11) & 0xFFFFFF) / (double) 0xFFFFFF;
    }


    /** lobe de nuage : sphère UV low-poly (5×8), ombrage plat par face —
     *  lumineux dessus, gris-violet dessous. Le look "3D obj". */
    private static void blob(VertexConsumer vc, Matrix4f mat,
                             float cx, float cy, float cz,
                             float rx, float ry, float rz,
                             float base, float purple, float alpha) {
        final int RINGS = 4, SEGS = 8;
        for (int i = 0; i < RINGS; i++) {
            double t0 = Math.PI * i / RINGS, t1 = Math.PI * (i + 1) / RINGS;
            for (int j = 0; j < SEGS; j++) {
                double p0 = Math.PI * 2 * j / SEGS, p1 = Math.PI * 2 * (j + 1) / SEGS;
                float[] a2 = spt(cx, cy, cz, rx, ry, rz, t0, p0);
                float[] b2 = spt(cx, cy, cz, rx, ry, rz, t0, p1);
                float[] c2 = spt(cx, cy, cz, rx, ry, rz, t1, p1);
                float[] d2 = spt(cx, cy, cz, rx, ry, rz, t1, p0);
                // normale ~ direction du centre de face (sphère)
                double mt = (t0 + t1) / 2, mp = (p0 + p1) / 2;
                float ny = (float) Math.cos(mt);
                float nx = (float) (Math.sin(mt) * Math.cos(mp));
                float lum2 = 0.60f + 0.40f * Math.max(0f, ny) + 0.08f * Math.max(0f, nx);
                float g = base * lum2;
                float bb = g + (ny < -0.2f ? purple * 0.20f : 0f);   // dessous violacé
                vc.vertex(mat, a2[0], a2[1], a2[2]).color(g, g, bb, alpha);
                vc.vertex(mat, b2[0], b2[1], b2[2]).color(g, g, bb, alpha);
                vc.vertex(mat, c2[0], c2[1], c2[2]).color(g, g, bb, alpha);
                vc.vertex(mat, d2[0], d2[1], d2[2]).color(g, g, bb, alpha);
            }
        }
    }

    private static float[] spt(float cx, float cy, float cz,
                               float rx, float ry, float rz, double theta, double phi) {
        return new float[]{
                cx + (float) (Math.sin(theta) * Math.cos(phi)) * rx,
                cy + (float) Math.cos(theta) * ry,
                cz + (float) (Math.sin(theta) * Math.sin(phi)) * rz};
    }

    private static double hash01(int a, int b) {
        long h = a * 341873128712L ^ b * 132897987541L;
        h = (h ^ (h >>> 33)) * 0xFF51AFD7ED558CCDL;
        return ((h >>> 20) & 0xFFFFF) / (double) 0xFFFFF;
    }
}
