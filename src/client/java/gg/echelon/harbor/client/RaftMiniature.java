package gg.echelon.harbor.client;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.block.BarrelBlock;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.ShulkerBoxBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.DiffuseLighting;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.BlockPos;

import net.minecraft.util.math.RotationAxis;
import org.joml.Matrix4f;

import java.util.List;

/**
 * MINIATURE 3D DU RADEAU — les VRAIS blocs du joueur, rendus dans l'écran /raft.
 *
 * <p>Technique : une seule passe {@code immediate} (celle du DrawContext), un
 * {@link net.minecraft.client.render.block.BlockRenderManager#renderBlockAsEntity}
 * par bloc, puis un flush unique. JAMAIS deux VertexConsumers entrelacés.
 * Aucune allocation par frame : les blocs sont stockés en {@code int[]} /
 * {@code BlockState[]} au moment de la sync, et le parcours se fait en
 * translations relatives (pas de push/pop par bloc).</p>
 */
public final class RaftMiniature {

    /** matrice de flip Y réutilisée (le GUI a déjà un flip → winding correct). */
    private static final Matrix4f FLIP = new Matrix4f();

    private RaftMiniature() {}

    /** structure prête à rendre, construite UNE fois par sync réseau. */
    public static final class View {
        public final byte status;
        /** blocs réellement DESSINÉS (après culling des blocs enfouis). */
        public final int count;
        /** taille réelle du radeau — c'est CE chiffre qu'on affiche au joueur. */
        public int total;
        final int[] bx, by, bz;
        final BlockState[] states;
        /** centre géométrique (repère bloc). */
        final float cx, cy, cz;
        public final int dimX, dimY, dimZ, chests;
        /** rayon englobant → sert au cadrage automatique. */
        final float radius;
        /** maillage baké (peut être null : on retombe alors sur l'immédiat). */
        public gg.echelon.harbor.client.render.RaftMesh mesh;

        /** libère la VRAM. À appeler quand l'écran se ferme. */
        public void close() {
            if (mesh != null) { mesh.close(); mesh = null; }
        }

        View(byte status, int[] bx, int[] by, int[] bz, BlockState[] states,
             int minX, int minY, int minZ, int maxX, int maxY, int maxZ, int chests, int total) {
            this.status = status;
            this.count = states.length;
            this.total = total;
            this.bx = bx; this.by = by; this.bz = bz;
            this.states = states;
            this.chests = chests;
            this.dimX = total == 0 ? 0 : maxX - minX + 1;
            this.dimY = total == 0 ? 0 : maxY - minY + 1;
            this.dimZ = total == 0 ? 0 : maxZ - minZ + 1;
            this.cx = (minX + maxX + 1) / 2f;
            this.cy = (minY + maxY + 1) / 2f;
            this.cz = (minZ + maxZ + 1) / 2f;
            // diagonale horizontale + hauteur : cadrage flatteur en iso
            float diag = (float) Math.sqrt((double) dimX * dimX + (double) dimZ * dimZ);
            this.radius = Math.max(1.5f, diag * 0.62f + dimY * 0.42f);
        }

        public boolean isEmpty() { return count == 0; }
    }

    /** un voisin opaque plein cache la face qu'il touche. */
    private static boolean occludes(BlockState s) {
        return s != null && !s.isAir() && s.isOpaque();
    }

    /**
     * décode un payload réseau en structure de rendu (une seule fois).
     *
     * <p>PERF : les blocs entièrement entourés de cubes opaques sont RETIRÉS —
     * ils ne sont jamais visibles depuis l'extérieur de la miniature. Sur une
     * structure massive ça fait tomber le compte de 60 à 80 %, ce qui rend un
     * radeau de plusieurs milliers de blocs tenable dans l'écran /raft.</p>
     */
    public static View build(byte status, int total, List<BlockPos> rel, List<Integer> stateIds, View previous) {
        View v = build(status, rel, stateIds);
        v.total = Math.max(total, v.total);   // taille réelle annoncée par le serveur
        // BAKE : la miniature d'un radeau de 10 000 blocs ne peut pas se
        // redessiner bloc par bloc à chaque frame pendant que le joueur la
        // fait tourner. On réutilise le maillage de la vue précédente pour
        // ne re-baker que les sections modifiées.
        var mesh = previous != null && previous.mesh != null
                ? previous.mesh : new gg.echelon.harbor.client.render.RaftMesh();
        var cells = new java.util.HashMap<BlockPos, BlockState>();
        for (int i = 0; i < Math.min(rel.size(), stateIds.size()); i++) {
            BlockState s = Block.getStateFromRawId(stateIds.get(i));
            if (s != null && !s.isAir()) cells.put(rel.get(i), s);
        }
        try {
            mesh.update(cells, 0xF000F0);
            v.mesh = mesh;
        } catch (Throwable t) {
            gg.echelon.harbor.Harbor.LOGGER.error("raft: bake miniature échoué, repli sur l'immédiat", t);
            try { mesh.close(); } catch (Throwable ignored) {}
        }
        if (previous != null && previous.mesh != null && previous.mesh != v.mesh) previous.mesh.close();
        return v;
    }

    public static View build(byte status, List<BlockPos> rel, List<Integer> stateIds) {
        int n = Math.min(rel.size(), stateIds.size());
        int[] bx = new int[n], by = new int[n], bz = new int[n];
        BlockState[] st = new BlockState[n];
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        int chests = 0, k = 0;

        // table d'occupation pour le culling (construite une fois par sync)
        java.util.HashMap<BlockPos, BlockState> occ = new java.util.HashMap<>(n * 2);
        for (int i = 0; i < n; i++) {
            BlockState s = Block.getStateFromRawId(stateIds.get(i));
            if (s != null && !s.isAir()) occ.put(rel.get(i), s);
        }
        BlockPos.Mutable probe = new BlockPos.Mutable();

        for (int i = 0; i < n; i++) {
            BlockState s = Block.getStateFromRawId(stateIds.get(i));
            if (s == null || s.isAir()) continue;
            BlockPos p = rel.get(i);
            Block b0 = s.getBlock();
            if (b0 instanceof ChestBlock || b0 instanceof BarrelBlock || b0 instanceof ShulkerBoxBlock) chests++;
            // la boîte englobante tient compte de TOUS les blocs (le cadrage ne
            // doit pas changer selon ce qui est cullé)
            minX = Math.min(minX, p.getX()); maxX = Math.max(maxX, p.getX());
            minY = Math.min(minY, p.getY()); maxY = Math.max(maxY, p.getY());
            minZ = Math.min(minZ, p.getZ()); maxZ = Math.max(maxZ, p.getZ());
            boolean hidden = true;
            for (net.minecraft.util.math.Direction d : net.minecraft.util.math.Direction.values()) {
                probe.set(p.getX() + d.getOffsetX(), p.getY() + d.getOffsetY(), p.getZ() + d.getOffsetZ());
                if (!occludes(occ.get(probe))) { hidden = false; break; }
            }
            if (hidden) continue;
            bx[k] = p.getX(); by[k] = p.getY(); bz[k] = p.getZ();
            st[k] = s;
            k++;
        }
        if (k == 0) {
            return new View(status, new int[0], new int[0], new int[0], new BlockState[0],
                    0, 0, 0, 0, 0, 0, 0, occ.size());
        }
        if (k < n) {   // compactage (blocs cullés / invalides retirés)
            bx = java.util.Arrays.copyOf(bx, k);
            by = java.util.Arrays.copyOf(by, k);
            bz = java.util.Arrays.copyOf(bz, k);
            st = java.util.Arrays.copyOf(st, k);
        }
        return new View(status, bx, by, bz, st, minX, minY, minZ, maxX, maxY, maxZ, chests, occ.size());
    }

    /**
     * Rend la miniature dans le cadre (x, y, w, h).
     *
     * @param yaw   rotation horizontale (degrés), pitch inclinaison, zoom facteur
     */
    public static void render(DrawContext ctx, int x, int y, int w, int h,
                              View v, float yaw, float pitch, float zoom) {
        if (v == null || v.isEmpty()) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        var brm = mc.getBlockRenderManager();
        MatrixStack m = ctx.getMatrices();

        ctx.draw();                                   // flush de l'UI AVANT la passe 3D
        ctx.enableScissor(x, y, x + w, y + h);
        RenderSystem.enableDepthTest();
        DiffuseLighting.enableGuiDepthLighting();

        float scale = Math.min(w, h) * 0.42f / v.radius * zoom;

        m.push();
        // z élevé : la miniature reste DEVANT le panneau déjà peint, et rien
        // n'est dessiné par-dessus dans ce cadre (l'UI se peint autour).
        m.translate(x + w / 2.0, y + h * 0.56, 260.0);
        FLIP.identity().scale(scale, -scale, scale);
        m.multiplyPositionMatrix(FLIP);               // flip Y (comme drawItem)
        m.multiply(RotationAxis.POSITIVE_X.rotationDegrees(pitch));
        m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(yaw));
        m.translate(-v.cx, -v.cy, -v.cz);

        if (v.mesh != null && !v.mesh.isEmpty()) {
            // MAILLAGE BAKÉ : quelques draw calls, coût indépendant de la
            // taille du radeau — la rotation/zoom ne coûte qu'une matrice.
            // le maillage est baké AVEC l'offset -0.5 sur X/Z (même repère que
            // renderBlockAsEntity), donc rien à ajouter ici.
            v.mesh.draw(m.peek().getPositionMatrix());

            // blocs non bakables (coffres animés) : rendu immédiat, ils sont rares
            var imm2 = ctx.getVertexConsumers();
            m.translate(-0.5, 0, -0.5);
            int qx = 0, qy = 0, qz = 0;
            for (int i = 0; i < v.mesh.dynState.length; i++) {
                m.translate(v.mesh.dynX[i] - qx, v.mesh.dynY[i] - qy, v.mesh.dynZ[i] - qz);
                qx = v.mesh.dynX[i]; qy = v.mesh.dynY[i]; qz = v.mesh.dynZ[i];
                brm.renderBlockAsEntity(v.mesh.dynState[i], m, imm2, 0xF000F0, OverlayTexture.DEFAULT_UV);
            }
        } else {
            var imm = ctx.getVertexConsumers();
            int px = 0, py = 0, pz = 0;               // parcours en delta : zéro alloc
            for (int i = 0; i < v.count; i++) {
                m.translate(v.bx[i] - px, v.by[i] - py, v.bz[i] - pz);
                px = v.bx[i]; py = v.by[i]; pz = v.bz[i];
                brm.renderBlockAsEntity(v.states[i], m, imm, 0xF000F0, OverlayTexture.DEFAULT_UV);
            }
        }
        m.pop();

        ctx.draw();                                   // flush de la passe immédiate
        ctx.disableScissor();
        DiffuseLighting.enableGuiDepthLighting();
    }

    /** cadrage : angle isométrique flatteur au démarrage. */
    public static final float START_YAW = 215f, START_PITCH = 28f;
}
