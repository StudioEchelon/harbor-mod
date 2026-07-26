package gg.echelon.harbor.client.fx;

import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.block.enums.CameraSubmersionType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.color.world.BiomeColors;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.RenderPhase;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Heightmap;
import net.minecraft.world.LightType;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;

import gg.echelon.harbor.game.Waves;

/**
 * OCÉAN GPU — la nappe d'eau est envoyée PLATE au GPU ; un shader custom
 * (assets/harbor/shaders/core/harbor_ocean) la déforme en houle de Gerstner et
 * l'éclaire PAR PIXEL (normales analytiques exactes) : surface parfaitement
 * lisse, zéro facette, zéro triangle — quel que soit le maillage. Coût CPU
 * quasi nul (pas un seul sin() par sommet côté Java), coût GPU dérisoire.
 *
 * La MÊME math vit dans game/Waves.java : le raft, les débris et la caméra
 * lisent exactement la surface affichée.
 */
public final class OceanRenderer {

    /** programme chargé par CoreShaderRegistrationCallback (HarborShaders.init). */
    public static net.minecraft.client.gl.ShaderProgram PROGRAM;

    private record Cell(int x, int y, int z, int step, float r, float g, float b,
                        float d00, float d01, float d11, float d10) {}

    private static final List<Cell> CELLS = new ArrayList<>();
    private static long lastScan = -100;
    /** anneaux LOD {rayon, pas} : le GPU déplace chaque sommet, la géométrie n'a
     *  besoin d'être fine que là où la SILHOUETTE compte (près du joueur). */
    private static final int[][] RINGS = {{48, 2}, {128, 4}, {224, 8}};
    private static int maxR = 160;

    private OceanRenderer() {}

    // ── RenderLayer custom branché sur notre shader ─────────────────────────
    private static final class OceanPhase extends RenderPhase {
        private OceanPhase(String name, Runnable begin, Runnable end) { super(name, begin, end); }

        static final RenderLayer LAYER = RenderLayer.of("harbor_ocean",
                VertexFormats.POSITION_COLOR, VertexFormat.DrawMode.QUADS, 786432, false, true,
                RenderLayer.MultiPhaseParameters.builder()
                        .program(new RenderPhase.ShaderProgram(() -> PROGRAM))
                        .transparency(TRANSLUCENT_TRANSPARENCY)
                        .cull(DISABLE_CULLING)
                        .build(false));
    }

    public static void render(WorldRenderContext context) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.world == null || client.player == null || PROGRAM == null) return;
        if (context.camera().getSubmersionType() == CameraSubmersionType.WATER) return;

        long tick = client.world.getTime();
        if (tick - lastScan >= 4) {
            lastScan = tick;
            scan(client);
        }
        // krakens proches → ondes concentriques (ajoutées CPU sous la houle GPU)
        KRAKENS.clear();
        for (var k : client.world.getEntitiesByClass(gg.echelon.harbor.entity.KrakenEntity.class,
                client.player.getBoundingBox().expand(80), en -> en.isAlive())) {
            KRAKENS.add(k.getPos());
        }
        if (CELLS.isEmpty()) return;

        MatrixStack matrices = context.matrixStack();
        Vec3d cam = context.camera().getPos();
        matrices.push();
        matrices.translate(-cam.x, -cam.y, -cam.z);
        Matrix4f mat = matrices.peek().getPositionMatrix();

        double t = (client.world.getTime()
                + client.getRenderTickCounter().getTickDelta(true)) * 0.05;
        float energy = Waves.energy(client.world);
        float aScale = Waves.ampScale(energy);
        float night = 1f - client.world.getAmbientDarkness() / 14f;

        // ── uniforms de la frame (phases en DOUBLE → zéro jitter même monde âgé)
        setF(mat);
        set3("CamPos", (float) cam.x, (float) cam.y, (float) cam.z);
        set4("WavePhases",
                phase(0, t), phase(1, t), phase(2, t), phase(3, t));
        set4("SeaAmps",
                (float) Waves.ampRel(0) * aScale, (float) Waves.ampRel(1) * aScale,
                (float) Waves.ampRel(2) * aScale, (float) Waves.ampRel(3) * aScale);
        set1("SeaLift", Waves.lift(energy));
        set1("SeaEnergy", energy);
        set1("SkyLight", MathHelper.clamp(night, 0.12f, 1f));
        set1("HillsMul", client.world.getRegistryKey().getValue().getPath().equals("hautemer") ? 0f : 1f);

        // ── ZONE PLATE SOUS LE RAFT le plus proche : la nappe s'y cale sur SA
        // hauteur → aucune vague ne transperce le pont, aucun trou d'eau.
        float rfx = 0, rfz = 0, rfr = 0, rfh = 0;
        var rafts = client.world.getEntitiesByClass(gg.echelon.harbor.entity.RaftEntity.class,
                client.player.getBoundingBox().expand(96), en -> en.isAlive());
        double bestD = Double.MAX_VALUE;
        for (var rf : rafts) {
            double d = rf.squaredDistanceTo(client.player);
            if (d < bestD) {
                bestD = d;
                rfx = (float) rf.getX();
                rfz = (float) rf.getZ();
                rfr = (float) Math.max(8.0, rf.radius() + 3.0);
                // la nappe se cale sur la POSITION RÉELLE du raft (pas la
                // hauteur théorique) : même s'il est en retard sur une montée,
                // l'eau reste sous son pont — jamais par-dessus.
                int surfY = client.world.getTopY(Heightmap.Type.MOTION_BLOCKING,
                        (int) Math.floor(rf.getX()), (int) Math.floor(rf.getZ()));
                rfh = (float) Math.max(0.05, rf.getY() - (surfY - 0.05));
            }
        }
        set4("RaftFlat", rfx, rfz, rfr, rfh);

        VertexConsumer vc = context.consumers().getBuffer(OceanPhase.LAYER);

        boolean hasEvents = !EVENTS.isEmpty() || !KRAKENS.isEmpty();
        for (Cell c : CELLS) {
            int st = c.step;
            double dist = Math.hypot(c.x + st * 0.5 - cam.x, c.z + st * 0.5 - cam.z);
            float fade = (float) MathHelper.clamp(1.15 - dist / maxR, 0, 1);
            if (fade < 0.03f) continue;
            float base = (float) (c.y + 0.90);

            quad(vc, c, base, st, fade, t, hasEvents);
        }

        // ── MAELSTRÖM : spirale d'écume qui tourne + disque sombre au cœur
        // (décor plat, dessiné sur la couche debug classique — pas déformé)
        VertexConsumer dbg = context.consumers().getBuffer(RenderLayer.getDebugQuads());
        for (SeaEvent e : EVENTS) {
            if (e.type() != 1) continue;
            int seaY = client.world.getTopY(Heightmap.Type.MOTION_BLOCKING, (int) e.x(), (int) e.z()) - 1;
            double age = t - e.startNanos() / 1e9;
            double life = e.durationTicks() / 20.0;
            float env = (float) Math.min(1, Math.min(age / 1.2, (life - age) / 1.2));
            if (env <= 0) continue;
            double cy = seaY + 0.85;
            int n = 18;
            for (int i2 = 0; i2 < n; i2++) {
                double a0 = Math.PI * 2 * i2 / n, a1 = Math.PI * 2 * (i2 + 1) / n;
                double rr = 2.6;
                dbg.vertex(mat, (float) e.x(), (float) (cy - 0.9), (float) e.z()).color(0f, 0.03f, 0.05f, 0.85f * env);
                dbg.vertex(mat, (float) (e.x() + Math.cos(a0) * rr), (float) cy, (float) (e.z() + Math.sin(a0) * rr)).color(0.02f, 0.10f, 0.12f, 0.7f * env);
                dbg.vertex(mat, (float) (e.x() + Math.cos(a1) * rr), (float) cy, (float) (e.z() + Math.sin(a1) * rr)).color(0.02f, 0.10f, 0.12f, 0.7f * env);
                dbg.vertex(mat, (float) e.x(), (float) (cy - 0.9), (float) e.z()).color(0f, 0.03f, 0.05f, 0.85f * env);
            }
            for (int arm = 0; arm < 3; arm++) {
                double a0 = arm * (Math.PI * 2 / 3) + t * 2.6;
                int segs = 20;
                for (int s2 = 0; s2 < segs; s2++) {
                    double f0 = s2 / (double) segs, f1 = (s2 + 1) / (double) segs;
                    double r0 = 2.6 + f0 * 11, r1 = 2.6 + f1 * 11;
                    double an0 = a0 + f0 * 3.6, an1 = a0 + f1 * 3.6;
                    float aA = (float) ((1 - f0) * 0.55) * env;
                    double w0 = 0.34 * (0.4 + f0);
                    double px1 = e.x() + Math.cos(an0) * r0, pz1 = e.z() + Math.sin(an0) * r0;
                    double px2 = e.x() + Math.cos(an1) * r1, pz2 = e.z() + Math.sin(an1) * r1;
                    double ox = Math.cos(an0 + Math.PI / 2) * w0, oz = Math.sin(an0 + Math.PI / 2) * w0;
                    dbg.vertex(mat, (float) (px1 - ox), (float) (cy + 0.10), (float) (pz1 - oz)).color(0.92f, 0.97f, 1f, aA);
                    dbg.vertex(mat, (float) (px1 + ox), (float) (cy + 0.10), (float) (pz1 + oz)).color(0.92f, 0.97f, 1f, aA);
                    dbg.vertex(mat, (float) (px2 + ox), (float) (cy + 0.10), (float) (pz2 + oz)).color(0.85f, 0.95f, 1f, aA * 0.4f);
                    dbg.vertex(mat, (float) (px2 - ox), (float) (cy + 0.10), (float) (pz2 - oz)).color(0.85f, 0.95f, 1f, aA * 0.4f);
                }
            }
        }
        matrices.pop();
    }

    /** un quad plat en coordonnées MONDE ; damp/fade dans l'alpha. Les
     *  événements (vague scélérate, trombe, kraken) sont ajoutés à la base CPU
     *  — le shader pose la houle Gerstner PAR-DESSUS. */
    private static void quad(VertexConsumer vc, Cell c, float base, int st, float fade,
                             double t, boolean hasEvents) {
        float y00 = base, y01 = base, y11 = base, y10 = base;
        if (hasEvents) {
            y00 += extraHeight(c.x, c.z, t);
            y01 += extraHeight(c.x, c.z + st, t);
            y11 += extraHeight(c.x + st, c.z + st, t);
            y10 += extraHeight(c.x + st, c.z, t);
        }
        vtx(vc, c, c.x, y00, c.z, c.d00 * fade);
        vtx(vc, c, c.x, y01, c.z + st, c.d01 * fade);
        vtx(vc, c, c.x + st, y11, c.z + st, c.d11 * fade);
        vtx(vc, c, c.x + st, y10, c.z, c.d10 * fade);
    }

    private static void vtx(VertexConsumer vc, Cell c, float x, float y, float z, float damp) {
        vc.vertex(x, y, z).color(c.r, c.g, c.b, MathHelper.clamp(damp, 0f, 1f));
    }

    /** ω·t mod 2π calculé en DOUBLE (le float du GPU ne dérive jamais). */
    private static float phase(int i, double t) {
        return (float) ((Waves.waveOmega(i) * t) % (Math.PI * 2.0));
    }

    // ── setters d'uniforms (no-op silencieux si le programme n'a pas l'uniform)
    private static void setF(Matrix4f m) {
        var u = PROGRAM.getUniform("HarborMat");
        if (u != null) u.set(m);
    }
    private static void set1(String n, float a) {
        var u = PROGRAM.getUniform(n);
        if (u != null) u.set(a);
    }
    private static void set3(String n, float a, float b, float c) {
        var u = PROGRAM.getUniform(n);
        if (u != null) u.set(a, b, c);
    }
    private static void set4(String n, float a, float b, float c, float d) {
        var u = PROGRAM.getUniform(n);
        if (u != null) u.set(a, b, c, d);
    }

    // ── événements marins synchronisés (vague scélérate / maelström) ──
    public record SeaEvent(int type, double x, double z, double dirX, double dirZ,
                           long startNanos, int durationTicks) {}

    public static final List<SeaEvent> EVENTS = new ArrayList<>();
    private static final double ROGUE_SPEED = 8.4;   // blocs/s (= 0.42/tick serveur)

    public static void addEvent(int type, double x, double z, double dx, double dz, int duration) {
        EVENTS.add(new SeaEvent(type, x, z, dx, dz, System.nanoTime(), duration));
    }

    /** hauteur CPU additionnelle : événements + kraken (le shader ajoute la houle). */
    private static float extraHeight(double x, double z, double t) {
        float h = eventHeight(x, z, t);
        if (!KRAKENS.isEmpty()) h += krakenHeight(x, z, t);
        return h;
    }

    /** contribution des événements à la hauteur d'eau (mur de la vague scélérate). */
    private static float eventHeight(double x, double z, double unusedT) {
        float h = 0f;
        double nowSec = System.nanoTime() / 1e9;
        for (int i = EVENTS.size() - 1; i >= 0; i--) {
            SeaEvent e = EVENTS.get(i);
            double age = nowSec - e.startNanos() / 1e9;
            double life = e.durationTicks() / 20.0;
            if (age > life) { EVENTS.remove(i); continue; }
            if (e.type() == 2) {
                // trombe : bosse d'eau aspirée à la base + creux annulaire
                double sx = e.x() + e.dirX() * age * 2.0;
                double sz = e.z() + e.dirZ() * age * 2.0;
                double d2 = Math.hypot(x - sx, z - sz);
                double env2 = Math.min(1, Math.min(age / 4.0, (life - age) / 4.0));
                if (d2 < 16) {
                    h += (float) (env2 * (1.7 * Math.exp(-d2 * d2 / 9.0)
                            - 0.35 * Math.exp(-(d2 - 5.5) * (d2 - 5.5) / 6.0)));
                }
                continue;
            }
            if (e.type() == 0) {
                // crête mobile : bosse gaussienne le long du front
                double fx = e.x() + e.dirX() * age * ROGUE_SPEED;
                double fz = e.z() + e.dirZ() * age * ROGUE_SPEED;
                double d = (x - fx) * e.dirX() + (z - fz) * e.dirZ();
                double env = Math.min(1, Math.min(age / 1.5, (life - age) / 1.5));
                h += (float) (5.2 * env * Math.exp(-d * d / (2 * 2.9 * 2.9)));
            }
        }
        return h;
    }

    /** krakens visibles (maj à chaque frame) : ondes concentriques autour d'eux. */
    static final List<Vec3d> KRAKENS = new ArrayList<>();

    private static float krakenHeight(double x, double z, double t) {
        float h = 0f;
        for (int i = 0; i < KRAKENS.size(); i++) {
            var k = KRAKENS.get(i);
            double d = Math.hypot(x - k.x, z - k.z);
            if (d > 30 || d < 4) continue;
            h += (float) (0.9 * Math.exp(-(d - 4) / 13.0)
                    * Math.sin(d * 0.85 - t * 2.6));
            h += (float) (0.8 * Math.exp(-((d - 6) * (d - 6)) / 14.0));
        }
        return h;
    }

    /** décalage caméra lissé : on "prend la vague" quand on est dans l'eau/en bateau. */
    private static float ride = 0f;

    public static float cameraWaveOffset(net.minecraft.entity.Entity e) {
        float target = 0f;
        if (e != null && !e.isSubmergedInWater()) {
            boolean onWater = e.isTouchingWater()
                    || (e.hasVehicle() && e.getVehicle().isTouchingWater());
            if (onWater) {
                // clamp : le relief marin (±25 blocs) ne doit pas éjecter la
                // caméra d'un nageur — on ne garde que la houle locale.
                target = MathHelper.clamp(
                        Waves.height(e.getWorld(), e.getX(), e.getZ()) * 0.55f, 0f, 2.2f);
            }
        }
        ride += (target - ride) * 0.06f;
        return Math.abs(ride) < 0.001f ? 0f : ride;
    }

    private static void scan(MinecraftClient client) {
        CELLS.clear();
        var world = client.world;
        BlockPos pp = client.player.getBlockPos();
        maxR = Math.min(224, Math.max(48, (client.options.getViewDistance().getValue() - 1) * 16));
        float night = 1f - world.getAmbientDarkness() / 14f;
        int prevR = 0;
        for (int[] ring : RINGS) {
            int r = Math.min(ring[0], maxR), step = ring[1];
            if (prevR >= r) break;
            int gx0 = Math.floorDiv(pp.getX() - r, step) * step;
            int gz0 = Math.floorDiv(pp.getZ() - r, step) * step;
            for (int wx = gx0; wx <= gx0 + 2 * r; wx += step) {
                for (int wz = gz0; wz <= gz0 + 2 * r; wz += step) {
                    // saute la zone déjà couverte par l'anneau intérieur
                    if (Math.abs(wx + step / 2 - pp.getX()) < prevR
                            && Math.abs(wz + step / 2 - pp.getZ()) < prevR) continue;
                    int cx2 = wx + step / 2, cz2 = wz + step / 2;
                    int ty = world.getTopY(Heightmap.Type.MOTION_BLOCKING, cx2, cz2);
                    BlockPos p = new BlockPos(cx2, ty - 1, cz2);
                    if (!world.getFluidState(p).isIn(FluidTags.WATER)) continue;
                    if (!world.getBlockState(p.up()).isAir()) continue;
                    // amortissement PAR COIN : le sommet collé à un bloc reste au
                    // ras de l'eau (la vague s'écrase contre, ne se soulève pas)
                    int y0 = p.getY();
                    float d00 = cornerDamp(world, wx, y0, wz);
                    float d01 = cornerDamp(world, wx, y0, wz + step);
                    float d11 = cornerDamp(world, wx + step, y0, wz + step);
                    float d10 = cornerDamp(world, wx + step, y0, wz);
                    // couleur biome MOYENNÉE sur 5 points espacés de 12 blocs →
                    // les frontières de biome deviennent un dégradé doux (fini
                    // la démarcation nette turquoise/bleu au milieu de l'eau)
                    int biome = avgWaterColor(world, p);
                    int region = gg.echelon.harbor.game.SeaRegions.waterColor(wx, wz);
                    int color = blend(biome, region, 0.55f);
                    float sky = world.getLightLevel(LightType.SKY, p.up()) / 15f * night;
                    float block = world.getLightLevel(LightType.BLOCK, p.up()) / 15f;
                    float bright = MathHelper.clamp(Math.max(sky, block) + 0.08f, 0.12f, 1f);
                    CELLS.add(new Cell(wx, p.getY(), wz, step,
                            ((color >> 16) & 0xFF) / 255f * bright,
                            ((color >> 8) & 0xFF) / 255f * bright,
                            (color & 0xFF) / 255f * bright,
                            d00, d01, d11, d10));
                }
            }
            prevR = r;
        }
    }

    /** 0 = collé à un bloc (vague morte) → 1 = pleine mer ouverte. Mesure la
     *  distance d'eau ouverte (eau + air au-dessus) autour du coin, jusqu'à
     *  OPEN_REACH. Une petite zone (mare, bassin) reste donc calme même en son
     *  centre, pas seulement au bord ; la houle pleine n'apparaît qu'en mer
     *  vraiment ouverte. Montée douce (pas de saut d'amplitude). */
    private static final int OPEN_REACH = 7;

    private static float cornerDamp(net.minecraft.world.World world, int x, int y, int z) {
        int open = OPEN_REACH;   // distance d'eau ouverte trouvée (par défaut : max)
        outer:
        for (int d = 1; d <= OPEN_REACH; d++) {
            for (int i = 0; i < 4; i++) {
                int ox = (i == 0 ? d : i == 1 ? -d : 0), oz = (i == 2 ? d : i == 3 ? -d : 0);
                BlockPos q = new BlockPos(x + ox, y, z + oz);
                if (!world.getFluidState(q).isIn(FluidTags.WATER)
                        || !world.getBlockState(q.up()).isAir()) {
                    open = d - 1;   // bord rencontré à d → eau ouverte sur d-1
                    break outer;
                }
            }
        }
        // 0 bloc ouvert = collé (~0.04), montée en douceur (smoothstep) vers 1.
        float f = MathHelper.clamp(open / (float) OPEN_REACH, 0f, 1f);
        float s = f * f * (3f - 2f * f);
        return 0.04f + 0.96f * s;
    }

    /** moyenne de la couleur d'eau du biome sur 5 échantillons (centre + 4 à
     *  12 blocs) : lisse les frontières de biome sur ~24 blocs. */
    private static int avgWaterColor(net.minecraft.client.world.ClientWorld world, BlockPos p) {
        int r = 0, g = 0, b = 0;
        final int D = 12;
        int[][] off = {{0, 0}, {D, 0}, {-D, 0}, {0, D}, {0, -D}};
        for (int[] o : off) {
            int c = BiomeColors.getWaterColor(world, p.add(o[0], 0, o[1]));
            r += (c >> 16) & 0xFF; g += (c >> 8) & 0xFF; b += c & 0xFF;
        }
        return ((r / 5) << 16) | ((g / 5) << 8) | (b / 5);
    }

    private static int blend(int c1, int c2, float f) {
        int r = (int) MathHelper.lerp(f, (c1 >> 16) & 0xFF, (c2 >> 16) & 0xFF);
        int g = (int) MathHelper.lerp(f, (c1 >> 8) & 0xFF, (c2 >> 8) & 0xFF);
        int b = (int) MathHelper.lerp(f, c1 & 0xFF, c2 & 0xFF);
        return (r << 16) | (g << 8) | b;
    }
}
