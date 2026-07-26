package gg.echelon.harbor.client.render;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.ShaderProgram;
import net.minecraft.client.gl.VertexBuffer;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.model.BakedModel;
import net.minecraft.client.render.model.BakedQuad;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.random.Random;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * MAILLAGE BAKÉ D'UN RADEAU — la pièce qui rend 10 000 blocs jouables.
 *
 * <p>Principe, copié sur le renderer de chunks vanilla :</p>
 * <ol>
 *   <li>la structure est découpée en <b>sections de 16³</b> (repère local du
 *       radeau) ;</li>
 *   <li>chaque section est <b>bakée une fois</b> dans un {@link VertexBuffer}
 *       par {@link RenderLayer}, avec <b>culling des faces internes</b> : une
 *       face touchant un voisin opaque n'est jamais émise (sur une coque
 *       pleine ça retire 70-90 % des quads) ;</li>
 *   <li>le rendu par frame se réduit à : bind du shader + upload d'UNE matrice
 *       + un {@code draw()} par (section × layer). <b>Coût constant, totalement
 *       indépendant du nombre de blocs</b> — c'est ce qui permet au radeau de
 *       BOUGER sans coûter plus cher, puisque le mouvement n'est plus qu'une
 *       transformation de matrice ;</li>
 *   <li>quand un bloc change, seules la section concernée et ses voisines
 *       directes sont re-bakées (hash de contenu par section), jamais les
 *       10 000 blocs.</li>
 * </ol>
 *
 * <p>Restent en rendu immédiat (leur nombre est petit par nature) : les blocs
 * à {@link BlockRenderType#ENTITYBLOCK_ANIMATED} (coffres, panneaux, lits…) et
 * les gouvernails à maillage custom.</p>
 *
 * <p><b>Contrainte respectée</b> : jamais deux VertexConsumers entrelacés — on
 * flush le batch immédiat AVANT de dessiner les buffers, puis une passe
 * complète par RenderLayer ({@code startDrawing} → draws → {@code endDrawing}).</p>
 */
public final class RaftMesh implements AutoCloseable {

    /** côté d'une section, en blocs. */
    public static final int SEC = 16;

    /** scratch réutilisé : ZÉRO allocation par frame. */
    private static final Matrix4f SCRATCH_MV = new Matrix4f();

    private static final class Section {
        final Map<RenderLayer, VertexBuffer> bufs = new LinkedHashMap<>();
        long hash;
        int quads;

        void release() {
            for (VertexBuffer b : bufs.values()) b.close();
            bufs.clear();
            quads = 0;
        }
    }

    private final Map<Long, Section> sections = new HashMap<>();
    /** ordre de passage des layers (translucide en dernier). */
    private final List<RenderLayer> layerOrder = new ArrayList<>();

    private int bakedLight = Integer.MIN_VALUE;

    // ── blocs NON bakables, rendus en immédiat (coffres, panneaux, gouvernails)
    public int[] dynX = new int[0], dynY = new int[0], dynZ = new int[0];
    public BlockState[] dynState = new BlockState[0];

    // diagnostics (affichables en debug)
    public int bakedQuads, bakedBlocks, sectionsBaked, lastRebakedSections;

    // ── clé de section ────────────────────────────────────────────────
    private static long secKey(int sx, int sy, int sz) {
        return ((long) (sx & 0x1FFFFF) << 42) | ((long) (sy & 0x1FFFFF) << 21) | (sz & 0x1FFFFF);
    }

    private static int secCoord(int v) {
        return v >> 4;   // arithmétique : marche pour les négatifs
    }

    /** true si ce bloc peut partir dans un buffer statique. */
    private static boolean bakable(BlockState st) {
        return st != null && !st.isAir()
                && st.getRenderType() == BlockRenderType.MODEL
                && !(st.getBlock() instanceof gg.echelon.harbor.block.HelmBlock);
    }

    /** un voisin opaque plein cache totalement la face qu'il touche. */
    private static boolean occludes(BlockState st) {
        return st != null && !st.isAir() && st.isOpaque() && bakable(st);
    }

    /**
     * (re)construit le maillage à partir de la structure complète du radeau.
     * Ne re-bake QUE les sections dont le contenu (ou celui d'une section
     * voisine, à cause des faces de bordure) a changé.
     *
     * @param cells structure : position locale → état
     * @param light lightmap packé à baker dans les vertices
     */
    public void update(Map<BlockPos, BlockState> cells, int light) {
        boolean lightChanged = light != bakedLight;
        bakedLight = light;

        // 1) répartition en sections + hash de contenu
        Map<Long, List<BlockPos>> bySection = new HashMap<>();
        Map<Long, Long> hashes = new HashMap<>();
        List<BlockPos> dyn = new ArrayList<>();
        for (Map.Entry<BlockPos, BlockState> e : cells.entrySet()) {
            BlockPos p = e.getKey();
            BlockState st = e.getValue();
            if (st == null || st.isAir()) continue;
            if (!bakable(st)) { dyn.add(p); continue; }
            long k = secKey(secCoord(p.getX()), secCoord(p.getY()), secCoord(p.getZ()));
            bySection.computeIfAbsent(k, x -> new ArrayList<>()).add(p);
            // hash indépendant de l'ordre d'itération (XOR de termes mixés)
            long term = (p.asLong() * 0x9E3779B97F4A7C15L)
                    ^ ((long) net.minecraft.block.Block.getRawIdFromState(st) * 0xC2B2AE3D27D4EB4FL);
            hashes.merge(k, term, (a, b) -> a ^ b);
        }

        // 2) blocs dynamiques (rendu immédiat)
        dynX = new int[dyn.size()]; dynY = new int[dyn.size()]; dynZ = new int[dyn.size()];
        dynState = new BlockState[dyn.size()];
        for (int i = 0; i < dyn.size(); i++) {
            BlockPos p = dyn.get(i);
            dynX[i] = p.getX(); dynY[i] = p.getY(); dynZ[i] = p.getZ();
            dynState[i] = cells.get(p);
        }

        // 3) sections disparues → on libère le GPU
        sections.keySet().removeIf(k -> {
            if (bySection.containsKey(k)) return false;
            sections.get(k).release();
            return true;
        });

        // 4) quelles sections re-baker ? contenu changé, OU contenu d'une
        //    section VOISINE changé (les faces de bordure en dépendent).
        Set<Long> dirty = new HashSet<>();
        for (Map.Entry<Long, Long> e : hashes.entrySet()) {
            Section s = sections.get(e.getKey());
            if (lightChanged || s == null || s.hash != e.getValue()) dirty.add(e.getKey());
        }
        if (!dirty.isEmpty() && !lightChanged) {
            Set<Long> withNeighbours = new HashSet<>(dirty);
            for (long k : dirty) {
                // décodage AVEC extension de signe : les coordonnées de section
                // sont négatives dès qu'un bloc est à l'ouest/au nord de l'ancre.
                int sz = (int) (k << 43 >> 43);
                int sy = (int) (k << 22 >> 43);
                int sx = (int) (k << 1 >> 43);
                for (Direction d : Direction.values()) {
                    long nk = secKey(sx + d.getOffsetX(), sy + d.getOffsetY(), sz + d.getOffsetZ());
                    if (hashes.containsKey(nk)) withNeighbours.add(nk);
                }
            }
            dirty = withNeighbours;
        }
        lastRebakedSections = dirty.size();

        // 5) bake
        for (long k : dirty) {
            Section s = sections.computeIfAbsent(k, x -> new Section());
            s.release();
            bakeSection(s, bySection.get(k), cells, light);
            s.hash = hashes.get(k);
        }

        // 6) ordre des layers : opaques puis cutout puis translucide en dernier
        LinkedHashSet<RenderLayer> order = new LinkedHashSet<>();
        for (Section s : sections.values()) order.addAll(s.bufs.keySet());
        List<RenderLayer> sorted = new ArrayList<>(order);
        sorted.sort((a, b) -> Integer.compare(layerRank(a), layerRank(b)));
        layerOrder.clear();
        layerOrder.addAll(sorted);

        bakedQuads = 0; bakedBlocks = 0;
        for (Section s : sections.values()) bakedQuads += s.quads;
        for (List<BlockPos> l : bySection.values()) bakedBlocks += l.size();
        sectionsBaked = sections.size();
    }

    private static int layerRank(RenderLayer l) {
        String n = l.toString();
        if (n.contains("translucent")) return 2;
        if (n.contains("cutout")) return 1;
        return 0;
    }

    // ── BAKE D'UNE SECTION ────────────────────────────────────────────

    private void bakeSection(Section out, List<BlockPos> blocks, Map<BlockPos, BlockState> cells, int light) {
        if (blocks == null || blocks.isEmpty()) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        var brm = mc.getBlockRenderManager();
        var colors = mc.getBlockColors();

        // regroupement par RenderLayer : un buffer par layer, jamais deux
        // consumers ouverts en même temps.
        Map<RenderLayer, List<BlockPos>> byLayer = new LinkedHashMap<>();
        for (BlockPos p : blocks) {
            RenderLayer rl = RenderLayers.getEntityBlockLayer(cells.get(p), false);
            byLayer.computeIfAbsent(rl, x -> new ArrayList<>()).add(p);
        }

        MatrixStack m = new MatrixStack();
        Random random = Random.create();
        BlockPos.Mutable probe = new BlockPos.Mutable();

        for (Map.Entry<RenderLayer, List<BlockPos>> e : byLayer.entrySet()) {
            RenderLayer layer = e.getKey();
            var alloc = new net.minecraft.client.util.BufferAllocator(layer.getExpectedBufferSize());
            BufferBuilder bb = new BufferBuilder(alloc, layer.getDrawMode(), layer.getVertexFormat());
            int quads = 0;

            for (BlockPos p : e.getValue()) {
                BlockState st = cells.get(p);
                BakedModel model = brm.getModel(st);
                int c = colors.getColor(st, null, null, 0);
                float r = (c >> 16 & 0xFF) / 255f, g = (c >> 8 & 0xFF) / 255f, b = (c & 0xFF) / 255f;

                m.push();
                // -0.5 sur X/Z : même repère que l'ancien renderBlockAsEntity
                m.translate(p.getX() - 0.5, p.getY(), p.getZ() - 0.5);
                MatrixStack.Entry entry = m.peek();

                for (Direction d : Direction.values()) {
                    probe.set(p.getX() + d.getOffsetX(), p.getY() + d.getOffsetY(), p.getZ() + d.getOffsetZ());
                    // CULLING DE FACE : voisin opaque → la face n'existe pas
                    if (occludes(cells.get(probe))) continue;
                    random.setSeed(42L);
                    quads += emit(entry, bb, r, g, b, model.getQuads(st, d, random), light);
                }
                random.setSeed(42L);
                quads += emit(entry, bb, r, g, b, model.getQuads(st, null, random), light);
                m.pop();
            }

            BuiltBuffer built = bb.endNullable();
            if (built != null) {
                VertexBuffer vb = new VertexBuffer(VertexBuffer.Usage.STATIC);
                vb.bind();
                vb.upload(built);           // prend possession du BuiltBuffer
                VertexBuffer.unbind();
                out.bufs.put(layer, vb);
            }
            alloc.close();
            out.quads += quads;
        }
    }

    private static int emit(MatrixStack.Entry entry, VertexConsumer vc,
                            float r, float g, float b, List<BakedQuad> quads, int light) {
        for (BakedQuad q : quads) {
            if (q.hasColor()) vc.quad(entry, q, r, g, b, 1f, light, OverlayTexture.DEFAULT_UV);
            else vc.quad(entry, q, 1f, 1f, 1f, 1f, light, OverlayTexture.DEFAULT_UV);
        }
        return quads.size();
    }

    // ── RENDU ─────────────────────────────────────────────────────────

    /** rien à dessiner (bake pas encore fait) → l'appelant retombe sur l'immédiat. */
    public boolean isEmpty() { return sections.isEmpty(); }

    /**
     * dessine tous les buffers. L'appelant DOIT avoir flushé le batch immédiat
     * avant (aucun VertexConsumer ouvert).
     *
     * @param model matrice modèle (position/rotation de l'entité ou du cadre GUI)
     */
    public void draw(Matrix4f model) {
        if (sections.isEmpty()) return;
        Matrix4f mv = SCRATCH_MV.set(RenderSystem.getModelViewMatrix()).mul(model);
        Matrix4f proj = RenderSystem.getProjectionMatrix();

        for (RenderLayer layer : layerOrder) {
            boolean any = false;
            for (Section s : sections.values()) {
                if (s.bufs.containsKey(layer)) { any = true; break; }
            }
            if (!any) continue;

            // UNE passe complète par layer : start → tous les draws → end.
            layer.startDrawing();
            ShaderProgram prog = RenderSystem.getShader();
            if (prog != null) {
                for (Section s : sections.values()) {
                    VertexBuffer vb = s.bufs.get(layer);
                    if (vb == null) continue;
                    vb.bind();
                    vb.draw(mv, proj, prog);
                }
            }
            VertexBuffer.unbind();
            layer.endDrawing();
        }
    }

    /** libère la mémoire GPU. OBLIGATOIRE — sinon fuite VRAM. */
    @Override
    public void close() {
        for (Section s : sections.values()) s.release();
        sections.clear();
        layerOrder.clear();
        bakedQuads = 0;
        sectionsBaked = 0;
    }
}
