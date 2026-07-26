package gg.echelon.harbor.game;

import gg.echelon.harbor.entity.RaftEntity;
import gg.echelon.harbor.network.RaftPreviewPayload;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * APERÇU 3D DU RADEAU (écran /raft) : capture l'état RÉEL des blocs du joueur
 * et l'envoie au client. Aucune logique dupliquée — on réutilise le flood-fill
 * de {@link BlockSail} (le même qui définit ce qui « part en mer ») et la
 * position de parcelle de {@link Rafts}.
 *
 * <p>Sync vivante : le client redemande un scan toutes les ~2 s TANT QUE
 * l'écran est ouvert. Rien n'est envoyé quand il est fermé.</p>
 */
public final class RaftPreview {

    /** même plafond que la voile — source unique : {@link Rafts#MAX_RAFT_BLOCKS}. */
    public static final int MAX_BLOCKS = Rafts.MAX_RAFT_BLOCKS;
    /** coordonnées relatives encodées en short dans le payload (garde-fou large). */
    private static final int MAX_REL = 4096;

    private RaftPreview() {}

    /** un voisin opaque plein cache la face qu'il touche. */
    private static boolean occludes(BlockState st) {
        return st != null && !st.isAir() && st.isOpaque();
    }

    /**
     * CULLING AVANT ENVOI : un bloc entièrement entouré de cubes opaques n'est
     * jamais visible dans l'aperçu 3D. On ne l'envoie donc pas. Sur une coque
     * pleine ça divise le paquet par 3 à 5 (et autant de travail en moins au
     * bake côté client).
     */
    private static boolean buried(java.util.Map<BlockPos, BlockState> cells, BlockPos p) {
        BlockPos.Mutable probe = new BlockPos.Mutable();
        for (net.minecraft.util.math.Direction d : net.minecraft.util.math.Direction.values()) {
            probe.set(p.getX() + d.getOffsetX(), p.getY() + d.getOffsetY(), p.getZ() + d.getOffsetZ());
            if (!occludes(cells.get(probe))) return false;
        }
        return true;
    }

    public static void init() {
        ServerPlayNetworking.registerGlobalReceiver(
                gg.echelon.harbor.network.RaftPreviewRequestPayload.ID,
                (payload, context) -> context.server().execute(() -> send(context.player())));
    }

    /** scanne le radeau du joueur et lui envoie l'aperçu. */
    public static void send(ServerPlayerEntity pl) {
        // 1) raft-entité en mer (ancienne voile) : la structure est déjà en RAM
        for (RaftEntity r : pl.getServerWorld().getEntitiesByClass(RaftEntity.class,
                pl.getBoundingBox().expand(96), e -> pl.getUuid().equals(e.owner))) {
            java.util.Map<BlockPos, BlockState> cells = new java.util.HashMap<>();
            for (int i = 0; i < r.rel.size() && i < r.states.size(); i++) {
                cells.put(r.rel.get(i), r.states.get(i));
            }
            List<BlockPos> rel = new ArrayList<>(r.rel.size());
            List<Integer> ids = new ArrayList<>(r.rel.size());
            for (int i = 0; i < r.rel.size() && i < r.states.size() && rel.size() < MAX_BLOCKS; i++) {
                BlockPos p = r.rel.get(i);
                if (Math.abs(p.getX()) > MAX_REL || Math.abs(p.getY()) > MAX_REL
                        || Math.abs(p.getZ()) > MAX_REL) continue;   // garde-fou d'encodage
                if (buried(cells, p)) continue;                      // invisible : pas envoyé
                rel.add(p);
                ids.add(Block.getRawIdFromState(r.states.get(i)));
            }
            ServerPlayNetworking.send(pl,
                    new RaftPreviewPayload(RaftPreviewPayload.SAILING, cells.size(), rel, ids));
            return;
        }

        // 2) voyage à blocs en cours → les blocs sont réels, à la position virtuelle
        byte status = RaftPreviewPayload.SAILING;
        BlockPos anchor = BlockSail.position(pl.getUuid());
        if (anchor == null) {
            anchor = Rafts.home(pl.getUuid());
            status = RaftPreviewPayload.DOCKED;
        }
        if (anchor == null) {
            ServerPlayNetworking.send(pl,
                    new RaftPreviewPayload(RaftPreviewPayload.NONE, 0, List.of(), List.of()));
            return;
        }

        ServerWorld world = Rafts.raftWorldOf(pl.getUuid());
        if (world == null) world = pl.getServerWorld();

        // parcelle hors de portée du serveur ? on pose un ticket et on répond
        // « chargement » — le refresh de l'écran (2 s) affichera le raft ensuite.
        if (!world.isChunkLoaded(anchor.getX() >> 4, anchor.getZ() >> 4)) {
            world.getChunkManager().addTicket(net.minecraft.server.world.ChunkTicketType.PORTAL,
                    new ChunkPos(anchor), 2, anchor);
            ServerPlayNetworking.send(pl,
                    new RaftPreviewPayload(RaftPreviewPayload.LOADING, 0, List.of(), List.of()));
            return;
        }

        // setHome() enregistre parfois le pont+1 : on redescend jusqu'au bois
        BlockPos base = anchor;
        for (int i = 0; i < 4 && world.getBlockState(base).isAir(); i++) base = base.down();
        if (world.getBlockState(base).isAir()) {
            ServerPlayNetworking.send(pl,
                    new RaftPreviewPayload(RaftPreviewPayload.NONE, 0, List.of(), List.of()));
            return;
        }

        final ServerWorld w = world;
        Set<BlockPos> found = BlockSail.floodFill(w, base, MAX_BLOCKS);
        List<BlockPos> abs = new ArrayList<>(found);
        // ordre stable (porteurs d'abord) : la miniature ne « scintille » pas
        // d'une sync à l'autre quand le joueur construit.
        abs.sort(Comparator.comparingInt((BlockPos p) -> w.getBlockState(p).isSolid() ? 0 : 1)
                .thenComparingInt(BlockPos::getY)
                .thenComparingInt(BlockPos::getX)
                .thenComparingInt(BlockPos::getZ));

        // table locale des états : sert au culling avant envoi
        java.util.Map<BlockPos, BlockState> cells = new java.util.HashMap<>(abs.size() * 2);
        for (BlockPos p : abs) {
            BlockState st = w.getBlockState(p);
            if (!st.isAir()) cells.put(p.subtract(base), st);
        }

        List<BlockPos> rel = new ArrayList<>(Math.min(abs.size(), MAX_BLOCKS));
        List<Integer> ids = new ArrayList<>(rel.size());
        for (BlockPos p : abs) {
            if (rel.size() >= MAX_BLOCKS) break;
            BlockPos r = p.subtract(base);
            if (Math.abs(r.getX()) > MAX_REL || Math.abs(r.getY()) > MAX_REL
                    || Math.abs(r.getZ()) > MAX_REL) continue;
            BlockState st = w.getBlockState(p);
            if (st.isAir()) continue;
            if (buried(cells, r)) continue;   // enfoui : jamais visible dans l'aperçu
            rel.add(r);
            ids.add(Block.getRawIdFromState(st));
        }
        ServerPlayNetworking.send(pl, new RaftPreviewPayload(status, cells.size(), rel, ids));
    }
}
