package gg.echelon.harbor.client.fx;

import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.block.enums.CameraSubmersionType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.color.world.BiomeColors;
import net.minecraft.client.gl.VertexBuffer;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.RenderPhase;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.BufferAllocator;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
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
    /** PERF : recalculé au scan (5/s) au lieu de chaque frame. */
    private static float hillsMul = 1f;
    /** anneaux LOD {rayon, pas} : le GPU déplace chaque sommet, la géométrie n'a
     *  besoin d'être fine que là où la SILHOUETTE compte (près du joueur).
     *  Rayons multiples des pas voisins (48=6·8, 120=12·10, 192=12·16) →
     *  raccords d'anneaux sans trou. ~4 300 cellules (avant : ~7 900). */
    private static final int[][] RINGS = {{48, 2}, {120, 6}, {192, 12}};
    private static int maxR = 160;

    // ── VBO PERSISTANT ──────────────────────────────────────────────────────
    // La géométrie CPU ne change qu'au scan : elle est uploadée UNE FOIS au GPU
    // à ce moment-là. Par frame : bind + draw + uniforms — plus aucun sommet
    // streamé (avant : ~30 000 sommets réécrits dans le Tessellator à CHAQUE
    // frame). Le fondu de distance, seule donnée per-frame qui était bakée
    // dans l'alpha, est déplacé dans le vertex shader (CamPos + FadeR).
    private static VertexBuffer vbo;
    private static int vboVerts = 0;
    /** position du joueur au dernier scan (cadence adaptative). */
    private static BlockPos lastScanPos;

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
        purgeExpired();   // AVANT les sorties anticipées (cf. purgeExpired)
        if (client.world == null || client.player == null || PROGRAM == null) return;
        // EARLY-EXIT : hors des mondes-mer Harbor (hautemer, ocean, raft/*),
        // pas même un scan — zéro coût dans le Nether, l'End, l'overworld…
        if (!isSeaWorld(client.world)) return;
        if (context.camera().getSubmersionType() == CameraSubmersionType.WATER) return;

        long tick = client.world.getTime();
        // CADENCE ADAPTATIVE : 4 ticks (200 ms) en mouvement ou pendant un
        // événement ; 20 ticks (1 s) quand la caméra n'a pas bougé de 4 blocs
        // et que la mer est calme — le scan est le seul coût CPU restant.
        boolean active = !EVENTS.isEmpty() || !KRAKENS.isEmpty();
        int interval = (!active && lastScanPos != null
                && client.player.getBlockPos().isWithinDistance(lastScanPos, 4.0)) ? 20 : 4;
        if (tick - lastScan >= interval) {
            lastScan = tick;
            lastScanPos = client.player.getBlockPos();
            scan(client);
            // PERF : le balayage d'entités dans une boîte de 80 blocs était fait
            // à CHAQUE FRAME (60/s) alors qu'un kraken ne se déplace que de
            // 0,055 b/tick. On l'aligne sur la cadence du scan (5/s).
            KRAKENS.clear();
            for (var k : client.world.getEntitiesByClass(gg.echelon.harbor.entity.KrakenEntity.class,
                    client.player.getBoundingBox().expand(80), en -> en.isAlive())) {
                KRAKENS.add(k.getPos());
            }
            // idem : l'identité de la dimension ne change pas d'une frame à l'autre
            hillsMul = Waves.hasHills(client.world) ? 1f : 0f;
            buildVbo();   // la géométrie ne repart au GPU QU'ICI (pas par frame)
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
        set1("HillsMul", hillsMul);
        set1("FadeR", maxR);   // fondu de distance calculé sur GPU (ex-fade CPU)

        // ── ZONE PLATE SOUS LE RAFT : plus nécessaire, mais pour une autre
        // raison que « le pont est à eau+2 » — la nappe monte jusqu'à
        // Waves.HILLS_MAX au-dessus de l'eau et recouvrirait donc le pont.
        // C'est le RELIEF qui est désactivé dans les mondes-radeau
        // (Waves.hasHills → HillsMul = 0) : la nappe y reste au niveau de
        // l'eau, sous le pont. L'uniform est déclaré par le shader, on le
        // garde à zéro = aucun aplatissement local.
        set4("RaftFlat", 0f, 0f, 0f, 0f);

        boolean hasEvents = !EVENTS.isEmpty() || !KRAKENS.isEmpty();
        if (!hasEvents) {
            // ── CHEMIN NOMINAL (VBO persistant) : zéro sommet CPU par frame.
            // Même état GL que l'ancien chemin (programme + translucide + no-cull)
            // via les phases du layer ; les uniforms posés ci-dessus sont uploadés
            // par vbo.draw (bind du programme).
            if (vboVerts > 0 && vbo != null) {
                OceanPhase.LAYER.startDrawing();
                vbo.bind();
                vbo.draw(RenderSystem.getModelViewMatrix(),
                        RenderSystem.getProjectionMatrix(), PROGRAM);
                VertexBuffer.unbind();
                OceanPhase.LAYER.endDrawing();
            }
        } else {
            // ── ÉVÉNEMENT ACTIF (vague scélérate, trombe, kraken) : la hauteur
            // CPU par sommet change à chaque frame → repli sur le streaming
            // immédiat, temporaire et rare. Coût identique à l'ancien chemin.
            VertexConsumer vc = context.consumers().getBuffer(OceanPhase.LAYER);
            double cutoff = maxR * 1.15;
            for (Cell c : CELLS) {
                int st = c.step;
                if (Math.hypot(c.x + st * 0.5 - cam.x, c.z + st * 0.5 - cam.z) > cutoff) continue;
                float base = (float) (c.y + 0.90);
                quad(vc, c, base, st, t);
            }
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

    /** un quad plat en coordonnées MONDE ; damp dans l'alpha (le fondu de
     *  distance est appliqué par le vertex shader). Chemin ÉVÉNEMENTS
     *  uniquement : la hauteur CPU (vague scélérate, trombe, kraken) est
     *  ajoutée à la base — le shader pose la houle Gerstner PAR-DESSUS. */
    private static void quad(VertexConsumer vc, Cell c, float base, int st, double t) {
        float y00 = base + extraHeight(c.x, c.z, t);
        float y01 = base + extraHeight(c.x, c.z + st, t);
        float y11 = base + extraHeight(c.x + st, c.z + st, t);
        float y10 = base + extraHeight(c.x + st, c.z, t);
        vtx(vc, c, c.x, y00, c.z, c.d00);
        vtx(vc, c, c.x, y01, c.z + st, c.d01);
        vtx(vc, c, c.x + st, y11, c.z + st, c.d11);
        vtx(vc, c, c.x + st, y10, c.z, c.d10);
    }

    /** vrai dans les mondes-mer Harbor (hub, gabarit, radeaux privés). */
    private static boolean isSeaWorld(net.minecraft.world.World world) {
        Identifier id = world.getRegistryKey().getValue();
        if (!id.getNamespace().equals("harbor")) return false;
        String path = id.getPath();
        return path.equals("hautemer") || path.equals("ocean") || path.startsWith("raft/");
    }

    /** (re)construit le VBO persistant depuis CELLS. Appelé au scan UNIQUEMENT
     *  (thread de rendu). Alpha = damp seul — le fade distance vit sur GPU. */
    private static void buildVbo() {
        vboVerts = 0;
        if (CELLS.isEmpty()) return;
        BufferAllocator alloc = new BufferAllocator(OceanPhase.LAYER.getExpectedBufferSize());
        try {
            BufferBuilder bb = new BufferBuilder(alloc,
                    VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
            for (Cell c : CELLS) {
                float base = (float) (c.y + 0.90);
                int st = c.step;
                bb.vertex(c.x, base, c.z).color(c.r, c.g, c.b, MathHelper.clamp(c.d00, 0f, 1f));
                bb.vertex(c.x, base, c.z + st).color(c.r, c.g, c.b, MathHelper.clamp(c.d01, 0f, 1f));
                bb.vertex(c.x + st, base, c.z + st).color(c.r, c.g, c.b, MathHelper.clamp(c.d11, 0f, 1f));
                bb.vertex(c.x + st, base, c.z).color(c.r, c.g, c.b, MathHelper.clamp(c.d10, 0f, 1f));
            }
            BuiltBuffer built = bb.endNullable();
            if (built == null) return;
            if (vbo == null) vbo = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
            vbo.bind();
            vbo.upload(built);          // prend possession du BuiltBuffer
            VertexBuffer.unbind();
            vboVerts = CELLS.size() * 4;
        } finally {
            alloc.close();
        }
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

    /**
     * FUITE (corrigée) : les événements périmés n'étaient retirés QUE depuis
     * {@link #eventHeight}, atteint uniquement si la boucle de cellules tourne.
     * Or {@code render()} sort tôt (caméra sous l'eau, pas de monde, CELLS vide) :
     * un joueur qui plonge ou reste à terre gardait ses événements à vie.
     */
    public static void purgeExpired() {
        if (EVENTS.isEmpty()) return;
        double nowSec = System.nanoTime() / 1e9;
        for (int i = EVENTS.size() - 1; i >= 0; i--) {
            SeaEvent e = EVENTS.get(i);
            if (nowSec - e.startNanos() / 1e9 > e.durationTicks() / 20.0) EVENTS.remove(i);
        }
    }

    /** changement de serveur/monde : rien ne doit survivre. */
    public static void reset() {
        EVENTS.clear();
        KRAKENS.clear();
        CELLS.clear();
        DAMP_CACHE.clear();
        lastScan = -100;
        lastScanPos = null;
        // le VBO GL n'est PAS fermé ici (reset peut venir d'un thread réseau) :
        // vboVerts=0 suffit, le prochain scan sur le thread de rendu le réécrit.
        vboVerts = 0;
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
        DAMP_CACHE.clear();   // le cache de coins ne vaut que pour CE scan
        var world = client.world;
        BlockPos pp = client.player.getBlockPos();
        maxR = Math.min(192, Math.max(48, (client.options.getViewDistance().getValue() - 1) * 16));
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
                    // LOD scan : anneau fin = sondes exactes ; anneaux larges =
                    // sondes une distance sur deux (résolution moindre, invisible
                    // à 50+ blocs) — moitié moins de lectures de blocs.
                    int stride = step == 2 ? 1 : 2;
                    float d00 = cornerDamp(world, wx, y0, wz, stride);
                    float d01 = cornerDamp(world, wx, y0, wz + step, stride);
                    float d11 = cornerDamp(world, wx + step, y0, wz + step, stride);
                    float d10 = cornerDamp(world, wx + step, y0, wz, stride);
                    // couleur biome MOYENNÉE sur 5 points espacés de 12 blocs →
                    // les frontières de biome deviennent un dégradé doux (fini
                    // la démarcation nette turquoise/bleu au milieu de l'eau).
                    // LOD : 1 seul échantillon au-delà du premier anneau.
                    int biome = avgWaterColor(world, p, step == 2 ? 5 : 1);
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

    /** échantillonnage de couleur de biome : centre + 4 points à 12 blocs. */
    private static final int[][] COLOR_OFFSETS = {{0, 0}, {12, 0}, {-12, 0}, {0, 12}, {0, -12}};

    /** PERF : sondes réutilisées — cornerDamp allouait jusqu'à 56 BlockPos par
     *  appel, ×4 coins ×~7 000 cellules par scan (5 scans/s). Rendu monothread. */
    private static final BlockPos.Mutable PROBE = new BlockPos.Mutable();
    private static final BlockPos.Mutable PROBE_UP = new BlockPos.Mutable();

    /** PERF : mémoïsation des coins — deux cellules voisines partagent 2 coins,
     *  ce cache divise à peu près par deux le travail. Vidé à chaque scan(). */
    private static final java.util.HashMap<Long, Float> DAMP_CACHE = new java.util.HashMap<>();

    private static float cornerDamp(net.minecraft.world.World world, int x, int y, int z, int stride) {
        long key = ((long) x << 32) ^ (z & 0xFFFFFFFFL);
        Float hit = DAMP_CACHE.get(key);
        if (hit != null) return hit;

        int open = OPEN_REACH;   // distance d'eau ouverte trouvée (par défaut : max)
        outer:
        for (int d = 1; d <= OPEN_REACH; d += stride) {
            for (int i = 0; i < 4; i++) {
                int ox = (i == 0 ? d : i == 1 ? -d : 0), oz = (i == 2 ? d : i == 3 ? -d : 0);
                PROBE.set(x + ox, y, z + oz);
                PROBE_UP.set(x + ox, y + 1, z + oz);
                if (!world.getFluidState(PROBE).isIn(FluidTags.WATER)
                        || !world.getBlockState(PROBE_UP).isAir()) {
                    open = d - 1;   // bord rencontré à d → eau ouverte sur d-1
                    break outer;
                }
            }
        }
        // 0 bloc ouvert = collé (~0.04), montée en douceur (smoothstep) vers 1.
        float f = MathHelper.clamp(open / (float) OPEN_REACH, 0f, 1f);
        float s = f * f * (3f - 2f * f);
        float res = 0.04f + 0.96f * s;
        DAMP_CACHE.put(key, res);
        return res;
    }

    /** moyenne de la couleur d'eau du biome sur {@code samples} échantillons
     *  (centre + jusqu'à 4 points à 12 blocs) : lisse les frontières de biome
     *  sur ~24 blocs. LOD : 1 seul échantillon dans les anneaux lointains. */
    private static int avgWaterColor(net.minecraft.client.world.ClientWorld world, BlockPos p, int samples) {
        int r = 0, g = 0, b = 0;
        // PERF : le tableau d'offsets était réalloué (5 tableaux + le conteneur)
        // à CHAQUE cellule d'eau, et p.add() allouait un BlockPos par échantillon.
        for (int i = 0; i < samples; i++) {
            int[] o = COLOR_OFFSETS[i];
            PROBE.set(p.getX() + o[0], p.getY(), p.getZ() + o[1]);
            int c = BiomeColors.getWaterColor(world, PROBE);
            r += (c >> 16) & 0xFF; g += (c >> 8) & 0xFF; b += c & 0xFF;
        }
        return ((r / samples) << 16) | ((g / samples) << 8) | (b / samples);
    }

    private static int blend(int c1, int c2, float f) {
        int r = (int) MathHelper.lerp(f, (c1 >> 16) & 0xFF, (c2 >> 16) & 0xFF);
        int g = (int) MathHelper.lerp(f, (c1 >> 8) & 0xFF, (c2 >> 8) & 0xFF);
        int b = (int) MathHelper.lerp(f, c1 & 0xFF, c2 & 0xFF);
        return (r << 16) | (g << 8) | b;
    }
}
