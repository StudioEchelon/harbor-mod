package gg.echelon.harbor.client.fx;

import gg.echelon.harbor.network.LightningPayload;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Heightmap;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * ÉCLAIRS CUSTOM 100 % dessinés (zéro particule, zéro texture) : polylignes
 * procédurales rendues en doubles rubans croisés additifs
 * (RenderLayer.getLightning()) — cœur blanc saturé + halo coloré plus large,
 * flash de ciel translucide + lueur sur l'eau à l'impact.
 * 10 styles (LightningPayload.style) :
 * 1 classique · 2 nappe · 3 bleu électrique · 4 violet abyssal (mer→ciel) ·
 * 5 double frappe · 6 rideau · 7 araignée horizontale · 8 doré lent ·
 * 9 sphère zigzag+explosion · 10 crimson (ouragan).
 */
public final class LightningFx {

    private static final float SKY_Y = 448f;     // plafond du monde
    private static final float NEAR_MAX = 300f;  // au-delà : on ne dessine pas

    /** un trait = liste de points ; un éclair = plusieurs traits + méta. */
    private static final class Stroke {
        final float[] pts;          // x,y,z triplets
        final float delaySec;       // départ décalé (double frappe)
        final float width;          // demi-largeur du cœur
        Stroke(float[] pts, float delaySec, float width) {
            this.pts = pts; this.delaySec = delaySec; this.width = width;
        }
    }

    private static final class Bolt {
        final int style;
        final double x, z;          // impact
        final double seaY;
        final long startNanos;
        final float life;           // secondes
        final long seed;
        final List<Stroke> strokes;
        Bolt(int style, double x, double z, double seaY, float life, long seed, List<Stroke> strokes) {
            this.style = style; this.x = x; this.z = z; this.seaY = seaY;
            this.life = life; this.seed = seed;
            this.startNanos = System.nanoTime();
            this.strokes = strokes;
        }
    }

    private static final List<Bolt> BOLTS = new ArrayList<>();

    private LightningFx() {}

    public static void reset() { BOLTS.clear(); }

    // ── réception ─────────────────────────────────────────────────────
    public static void handle(LightningPayload payload) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.world == null) return;
        double x = payload.x(), z = payload.z();
        double seaY = client.world.getTopY(Heightmap.Type.MOTION_BLOCKING, (int) x, (int) z) - 0.1;
        long seed = Double.doubleToLongBits(x) * 31 + Double.doubleToLongBits(z);
        Random rnd = new Random(seed);
        int style = payload.style();
        float life = switch (style) {
            case 2  -> 0.7f;   // nappe : pulses lents
            case 8  -> 0.8f;   // doré paresseux
            case 9  -> 1.0f;   // descente + explosion
            default -> 0.4f;
        };
        List<Stroke> strokes = build(style, x, z, seaY, rnd);
        BOLTS.add(new Bolt(style, x, z, seaY, life, seed, strokes));
        if (BOLTS.size() > 24) BOLTS.remove(0);
    }

    // ── génération procédurale des traits ─────────────────────────────
    private static List<Stroke> build(int style, double x, double z, double seaY, Random rnd) {
        List<Stroke> out = new ArrayList<>();
        switch (style) {
            case 2 -> { /* NAPPE : pas de trait, que le flash de ciel */ }
            case 3 -> {  // BLEU ÉLECTRIQUE : fin, très ramifié
                float[] main = walkDown(rnd, x, z, SKY_Y, seaY, 3f, 2.6f);
                out.add(new Stroke(main, 0, 0.10f));
                for (int i = 0; i < 5; i++) out.add(branch(rnd, main, 0.28f, 0.07f));
            }
            case 4 -> {  // VIOLET ABYSSAL : de la mer vers le ciel
                float[] main = walkDown(rnd, x, z, SKY_Y, seaY, 4.5f, 2.2f);
                reverse(main);
                out.add(new Stroke(main, 0, 0.16f));
                for (int i = 0; i < 2; i++) out.add(branch(rnd, main, 0.30f, 0.10f));
            }
            case 5 -> {  // DOUBLE FRAPPE : 2 traits parallèles, 80 ms d'écart
                double a = rnd.nextDouble() * Math.PI * 2;
                double ox = Math.cos(a) * 6, oz = Math.sin(a) * 6;
                out.add(new Stroke(walkDown(rnd, x, z, SKY_Y, seaY, 4.5f, 2.0f), 0f, 0.15f));
                out.add(new Stroke(walkDown(rnd, x + ox, z + oz, SKY_Y, seaY, 4.5f, 2.0f), 0.08f, 0.15f));
            }
            case 6 -> {  // RIDEAU : 4-5 traits fins alignés sur 40 blocs
                double a = rnd.nextDouble() * Math.PI * 2;
                double dx = Math.cos(a), dz = Math.sin(a);
                int n = 4 + rnd.nextInt(2);
                for (int i = 0; i < n; i++) {
                    double f = i / (double) (n - 1) - 0.5;
                    out.add(new Stroke(walkDown(rnd, x + dx * f * 40, z + dz * f * 40,
                            SKY_Y, seaY, 4f, 1.6f), 0f, 0.09f));
                }
            }
            case 7 -> {  // ARAIGNÉE : horizontal sous les nuages, rampe sur 60 blocs
                double a = rnd.nextDouble() * Math.PI * 2;
                float[] main = walkFlat(rnd, x, z, (float) (seaY + 66), a, 60, 4.5f);
                out.add(new Stroke(main, 0, 0.13f));
                for (int i = 0; i < 4; i++) out.add(branch(rnd, main, 0.22f, 0.08f));
            }
            case 8 -> {  // DORÉ : épais, lent
                float[] main = walkDown(rnd, x, z, SKY_Y, seaY, 5f, 2.4f);
                out.add(new Stroke(main, 0, 0.30f));
                out.add(branch(rnd, main, 0.35f, 0.16f));
            }
            case 9 -> { /* SPHÈRE : géométrie dynamique, gérée au rendu */ }
            default -> { // 1 CLASSIQUE et 10 CRIMSON : ramifié standard
                float[] main = walkDown(rnd, x, z, SKY_Y, seaY, 4.5f, 2.4f);
                out.add(new Stroke(main, 0, style == 10 ? 0.22f : 0.15f));
                int nb = 1 + rnd.nextInt(3);
                for (int i = 0; i < nb; i++) out.add(branch(rnd, main, 0.32f, 0.10f));
            }
        }
        return out;
    }

    /** random walk vertical ciel → mer, segments 3-6 blocs, jitter latéral. */
    private static float[] walkDown(Random rnd, double x, double z,
                                    float yTop, double yBot, float jitter, float drift) {
        List<Float> pts = new ArrayList<>();
        double cx = x + (rnd.nextDouble() - 0.5) * 18;   // point de départ décalé au ciel
        double cz = z + (rnd.nextDouble() - 0.5) * 18;
        double y = yTop;
        while (y > yBot) {
            pts.add((float) cx); pts.add((float) y); pts.add((float) cz);
            double step = 3 + rnd.nextDouble() * 3;      // segments 3-6 blocs
            y -= step;
            double f = 1 - Math.max(0, (y - yBot) / (yTop - yBot));   // converge sur l'impact
            cx += (rnd.nextDouble() - 0.5) * jitter + (x - cx) * 0.10 * (0.4 + f);
            cz += (rnd.nextDouble() - 0.5) * jitter + (z - cz) * 0.10 * (0.4 + f);
            cx += (rnd.nextDouble() - 0.5) * drift * 0.3;
            cz += (rnd.nextDouble() - 0.5) * drift * 0.3;
        }
        pts.add((float) x); pts.add((float) yBot); pts.add((float) z);
        float[] arr = new float[pts.size()];
        for (int i = 0; i < arr.length; i++) arr[i] = pts.get(i);
        return arr;
    }

    /** random walk horizontal (araignée) : rampe sous les nuages. */
    private static float[] walkFlat(Random rnd, double x, double z, float y,
                                    double angle, double length, float jitter) {
        List<Float> pts = new ArrayList<>();
        double cx = x, cz = z, cy = y, done = 0;
        double dx = Math.cos(angle), dz = Math.sin(angle);
        while (done < length) {
            pts.add((float) cx); pts.add((float) cy); pts.add((float) cz);
            double step = 3 + rnd.nextDouble() * 3;
            done += step;
            cx += dx * step + (rnd.nextDouble() - 0.5) * jitter;
            cz += dz * step + (rnd.nextDouble() - 0.5) * jitter;
            cy += (rnd.nextDouble() - 0.5) * 2.2;
        }
        float[] arr = new float[pts.size()];
        for (int i = 0; i < arr.length; i++) arr[i] = pts.get(i);
        return arr;
    }

    /** branche : part d'un point du trait parent et diverge vers le bas. */
    private static Stroke branch(Random rnd, float[] parent, float lenFrac, float width) {
        int n = parent.length / 3;
        int at = 1 + rnd.nextInt(Math.max(1, n / 2));
        double bx = parent[at * 3], by = parent[at * 3 + 1], bz = parent[at * 3 + 2];
        int segs = Math.max(2, (int) (n * lenFrac));
        float[] pts = new float[(segs + 1) * 3];
        double a = rnd.nextDouble() * Math.PI * 2;
        double dx = Math.cos(a) * 2.2, dz = Math.sin(a) * 2.2;
        for (int i = 0; i <= segs; i++) {
            pts[i * 3] = (float) bx; pts[i * 3 + 1] = (float) by; pts[i * 3 + 2] = (float) bz;
            bx += dx + (rnd.nextDouble() - 0.5) * 2.4;
            bz += dz + (rnd.nextDouble() - 0.5) * 2.4;
            by -= 2.5 + rnd.nextDouble() * 3;
        }
        return new Stroke(pts, 0, width);
    }

    private static void reverse(float[] pts) {
        int n = pts.length / 3;
        for (int i = 0; i < n / 2; i++) {
            int a = i * 3, b = (n - 1 - i) * 3;
            for (int k = 0; k < 3; k++) { float t = pts[a + k]; pts[a + k] = pts[b + k]; pts[b + k] = t; }
        }
    }

    // ── rendu ─────────────────────────────────────────────────────────
    public static void render(WorldRenderContext context) {
        if (BOLTS.isEmpty()) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.world == null) return;

        MatrixStack matrices = context.matrixStack();
        Vec3d cam = context.camera().getPos();
        double now = System.nanoTime() / 1e9;

        matrices.push();
        matrices.translate(-cam.x, -cam.y, -cam.z);
        Matrix4f mat = matrices.peek().getPositionMatrix();

        // collecte des éclairs visibles (âge/flick calculés une fois)
        java.util.List<Object[]> visible = new java.util.ArrayList<>();
        for (int i = BOLTS.size() - 1; i >= 0; i--) {
            Bolt b = BOLTS.get(i);
            float age = (float) (now - b.startNanos / 1e9);
            if (age > b.life) { BOLTS.remove(i); continue; }
            if (Math.hypot(b.x - cam.x, b.z - cam.z) > NEAR_MAX) continue;
            float flick = flicker(b, age);
            if (flick <= 0.01f) continue;
            visible.add(new Object[]{b, age, flick, haloColor(b.style)});
        }
        if (visible.isEmpty()) { matrices.pop(); return; }

        // PASSE 1 — couche douce (DebugQuads) SEULE : jamais entrelacer deux
        // buffers ("Not building!" sinon)
        VertexConsumer soft = context.consumers().getBuffer(RenderLayer.getDebugQuads());
        for (Object[] v : visible) {
            skyFlash(soft, mat, (Bolt) v[0], (float) v[2], (float[]) v[3]);
        }

        // PASSE 2 — couche additive (Lightning), récupérée APRÈS la passe 1
        VertexConsumer vc = context.consumers().getBuffer(RenderLayer.getLightning());
        for (Object[] v : visible) {
            Bolt b = (Bolt) v[0];
            float age = (float) v[1], flick = (float) v[2];
            float[] halo = (float[]) v[3];

            if (b.style == 9) { renderSphere(vc, mat, b, age, flick, halo); }

            for (Stroke s : b.strokes) {
                float sAge = age - s.delaySec;
                if (sAge < 0) continue;
                float sf = b.style == 5 ? flicker01(sAge, b.life - s.delaySec, b.seed) : flick;
                if (sf <= 0.01f) continue;
                ribbon(vc, mat, s.pts, s.width * 4.5f, halo[0], halo[1], halo[2], 0.30f * sf);
                if (b.style == 10)   // crimson : double halo
                    ribbon(vc, mat, s.pts, s.width * 9f, halo[0] * 0.6f, halo[1] * 0.2f, halo[2] * 0.2f, 0.14f * sf);
                ribbon(vc, mat, s.pts, s.width, 1f, 1f, 1f, 0.95f * sf);
            }
            if (b.style != 2 && b.style != 7) waterGlow(vc, mat, b, flick, halo);
        }
        matrices.pop();
    }

    /** flicker : 2-3 ré-illuminations pendant la vie. */
    private static float flicker(Bolt b, float age) {
        return flicker01(age, b.life, b.seed);
    }

    private static float flicker01(float age, float life, long seed) {
        if (age < 0 || age > life) return 0f;
        float t = age / life;
        float env = t < 0.08f ? t / 0.08f : 1f - (t - 0.08f) / 0.92f;   // attaque vive, decay
        // 2-3 pulses : porteuse sinusoïdale redressée + plancher
        int pulses = 2 + (int) (Math.abs(seed) % 2);
        float carrier = Math.abs((float) Math.sin(t * Math.PI * pulses + (seed % 7) * 0.4f));
        return Math.max(0f, env * (0.35f + 0.65f * carrier));
    }

    // PERF : haloColor() allouait un float[3] à CHAQUE appel, donc par éclair et
    // par frame (jusqu'à 24 éclairs actifs). Les valeurs sont des constantes et
    // ne sont jamais mutées en aval : un tableau statique par style suffit.
    private static final float[] HALO_SHEET   = {0.75f, 0.80f, 1.00f};   // nappe froide
    private static final float[] HALO_BLUE    = {0.20f, 0.85f, 1.00f};   // cyan
    private static final float[] HALO_VIOLET  = {0.62f, 0.30f, 1.00f};   // violet
    private static final float[] HALO_CURTAIN = {0.55f, 0.70f, 1.00f};   // rideau bleuté
    private static final float[] HALO_SPIDER  = {0.70f, 0.75f, 1.00f};   // araignée pâle
    private static final float[] HALO_GOLD    = {1.00f, 0.68f, 0.25f};   // doré chaud
    private static final float[] HALO_SPHERE  = {0.85f, 0.90f, 1.00f};   // sphère blanche
    private static final float[] HALO_CRIMSON = {0.85f, 0.10f, 0.12f};   // crimson
    private static final float[] HALO_CLASSIC = {0.55f, 0.65f, 1.00f};   // blanc-bleu

    /** couleur du halo par style (tableau PARTAGÉ : ne jamais le muter). */
    private static float[] haloColor(int style) {
        return switch (style) {
            case 2  -> HALO_SHEET;
            case 3  -> HALO_BLUE;
            case 4  -> HALO_VIOLET;
            case 6  -> HALO_CURTAIN;
            case 7  -> HALO_SPIDER;
            case 8  -> HALO_GOLD;
            case 9  -> HALO_SPHERE;
            case 10 -> HALO_CRIMSON;
            default -> HALO_CLASSIC;
        };
    }

    /** ruban épais : chaque segment = 2 quads croisés (visibles sous tout angle). */
    private static void ribbon(VertexConsumer vc, Matrix4f mat, float[] pts,
                               float w, float r, float g, float bl, float a) {
        int n = pts.length / 3;
        for (int i = 0; i < n - 1; i++) {
            float x0 = pts[i * 3], y0 = pts[i * 3 + 1], z0 = pts[i * 3 + 2];
            float x1 = pts[i * 3 + 3], y1 = pts[i * 3 + 4], z1 = pts[i * 3 + 5];
            // plan XY et plan ZY
            quad(vc, mat, x0 - w, y0, z0, x0 + w, y0, z0, x1 + w, y1, z1, x1 - w, y1, z1, r, g, bl, a);
            quad(vc, mat, x0, y0, z0 - w, x0, y0, z0 + w, x1, y1, z1 + w, x1, y1, z1 - w, r, g, bl, a);
        }
    }

    private static void quad(VertexConsumer vc, Matrix4f mat,
                             float ax, float ay, float az, float bx, float by, float bz,
                             float cx, float cy, float cz, float dx, float dy, float dz,
                             float r, float g, float b, float a) {
        vc.vertex(mat, ax, ay, az).color(r, g, b, a);
        vc.vertex(mat, bx, by, bz).color(r, g, b, a);
        vc.vertex(mat, cx, cy, cz).color(r, g, b, a);
        vc.vertex(mat, dx, dy, dz).color(r, g, b, a);
    }

    /** flash d'illumination : grand quad horizontal très translucide au ciel. */
    private static void skyFlash(VertexConsumer soft, Matrix4f mat, Bolt b, float flick, float[] halo) {
        float y = (float) (b.seaY + 70);
        float rr = b.style == 2 ? 120f : 70f;
        float a = (b.style == 2 ? 0.16f : 0.08f) * flick;
        float x = (float) b.x, z = (float) b.z;
        soft.vertex(mat, x - rr, y, z - rr).color(halo[0], halo[1], halo[2], 0f);
        soft.vertex(mat, x + rr, y, z - rr).color(halo[0], halo[1], halo[2], 0f);
        soft.vertex(mat, x + rr, y, z + rr).color(halo[0], halo[1], halo[2], 0f);
        soft.vertex(mat, x - rr, y, z + rr).color(halo[0], halo[1], halo[2], 0f);
        // centre plus lumineux (deuxième quad plus petit, alpha au centre simulé)
        float r2 = rr * 0.45f;
        soft.vertex(mat, x - r2, y - 1, z - r2).color(halo[0], halo[1], halo[2], a);
        soft.vertex(mat, x + r2, y - 1, z - r2).color(halo[0], halo[1], halo[2], a);
        soft.vertex(mat, x + r2, y - 1, z + r2).color(halo[0], halo[1], halo[2], a * 0.4f);
        soft.vertex(mat, x - r2, y - 1, z + r2).color(halo[0], halo[1], halo[2], a * 0.4f);
    }

    /** lueur sur l'eau : disque additif au point d'impact. */
    private static void waterGlow(VertexConsumer vc, Matrix4f mat, Bolt b, float flick, float[] halo) {
        float y = (float) (b.seaY + 0.25);
        int n = 12;
        float rr = 5.5f;
        float x = (float) b.x, z = (float) b.z;
        for (int i = 0; i < n; i++) {
            double a0 = Math.PI * 2 * i / n, a1 = Math.PI * 2 * (i + 1) / n;
            vc.vertex(mat, x, y, z).color(1f, 1f, 1f, 0.5f * flick);
            vc.vertex(mat, (float) (x + Math.cos(a0) * rr), y, (float) (z + Math.sin(a0) * rr))
              .color(halo[0], halo[1], halo[2], 0f);
            vc.vertex(mat, (float) (x + Math.cos(a1) * rr), y, (float) (z + Math.sin(a1) * rr))
              .color(halo[0], halo[1], halo[2], 0f);
            vc.vertex(mat, x, y, z).color(1f, 1f, 1f, 0.5f * flick);
        }
    }

    /** SPHÈRE : boule qui descend en zigzag (60 % de la vie) puis explose. */
    private static void renderSphere(VertexConsumer vc, Matrix4f mat, Bolt b, float age, float flick, float[] halo) {
        float t = age / b.life;
        Random rnd = new Random(b.seed);
        double a0 = rnd.nextDouble() * Math.PI * 2;
        if (t < 0.6f) {
            float f = t / 0.6f;
            double y = SKY_Y - (SKY_Y - b.seaY) * f;
            double zig = Math.sin(f * 22 + a0) * 5 * (1 - f);
            double x = b.x + Math.cos(a0) * zig, z = b.z + Math.sin(a0) * zig;
            ball(vc, mat, (float) x, (float) y, (float) z, 1.4f, halo, flick);
        } else {
            float f = (t - 0.6f) / 0.4f;
            // explosion : 6 petits traits radiaux
            for (int i = 0; i < 6; i++) {
                double an = a0 + Math.PI * 2 * i / 6;
                double len = 3 + f * 9;
                float[] pts = new float[]{
                        (float) b.x, (float) (b.seaY + 1.2), (float) b.z,
                        (float) (b.x + Math.cos(an) * len),
                        (float) (b.seaY + 1.2 + Math.sin(an * 3) * 3 + f * 4),
                        (float) (b.z + Math.sin(an) * len)};
                ribbon(vc, mat, pts, 0.5f, halo[0], halo[1], halo[2], 0.30f * flick * (1 - f));
                ribbon(vc, mat, pts, 0.12f, 1f, 1f, 1f, 0.9f * flick * (1 - f));
            }
            ball(vc, mat, (float) b.x, (float) (b.seaY + 1.2), (float) b.z,
                    1.4f + f * 2.5f, halo, flick * (1 - f));
        }
    }

    /** boule lumineuse : 3 quads croisés + halo. */
    private static void ball(VertexConsumer vc, Matrix4f mat, float x, float y, float z,
                             float r, float[] halo, float a) {
        // halo
        quad(vc, mat, x - r * 2, y - r * 2, z, x + r * 2, y - r * 2, z, x + r * 2, y + r * 2, z, x - r * 2, y + r * 2, z,
                halo[0], halo[1], halo[2], 0.25f * a);
        quad(vc, mat, x, y - r * 2, z - r * 2, x, y - r * 2, z + r * 2, x, y + r * 2, z + r * 2, x, y + r * 2, z - r * 2,
                halo[0], halo[1], halo[2], 0.25f * a);
        // cœur
        quad(vc, mat, x - r, y - r, z, x + r, y - r, z, x + r, y + r, z, x - r, y + r, z, 1f, 1f, 1f, 0.9f * a);
        quad(vc, mat, x, y - r, z - r, x, y - r, z + r, x, y + r, z + r, x, y + r, z - r, 1f, 1f, 1f, 0.9f * a);
        quad(vc, mat, x - r, y, z - r, x + r, y, z - r, x + r, y, z + r, x - r, y, z + r, 1f, 1f, 1f, 0.9f * a);
    }
}
