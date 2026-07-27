package gg.echelon.harbor.game;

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
 * de {@link BlockSail} (celui qui définit l'étendue d'un radeau) et la
 * position du pont enregistrée par {@link Rafts}.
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

    /** dernier scan par joueur (tick serveur) — anti-spam du paquet de requête. */
    private static final java.util.Map<java.util.UUID, Integer> LAST_SCAN = new java.util.HashMap<>();
    /** le client rafraîchit toutes les ~2 s : on n'accepte pas plus vite que ça. */
    private static final int MIN_SCAN_INTERVAL = 30;   // 1,5 s

    public static void init() {
        ServerPlayNetworking.registerGlobalReceiver(
                gg.echelon.harbor.network.RaftPreviewRequestPayload.ID,
                (payload, context) -> context.server().execute(() -> {
                    ServerPlayerEntity pl = context.player();
                    if (pl == null) return;
                    // PERF : chaque scan est un flood-fill jusqu'à 10 000 blocs. Sans
                    // garde, un client qui spamme la requête bloque le thread serveur.
                    int now = context.server().getTicks();
                    Integer last = LAST_SCAN.get(pl.getUuid());
                    if (last != null && now - last < MIN_SCAN_INTERVAL) return;
                    LAST_SCAN.put(pl.getUuid(), now);
                    send(pl);
                }));

        // pas de fuite : l'entrée disparaît avec le joueur
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT.register(
                (handler, srv) -> LAST_SCAN.remove(handler.player.getUuid()));
    }

    /** scanne le radeau du joueur et lui envoie l'aperçu. */
    public static void send(ServerPlayerEntity pl) {
        // le radeau est TOUJOURS à quai : structure statique en blocs réels,
        // dans le monde privé du joueur. Plus de raft-entité en mer.
        byte status = RaftPreviewPayload.DOCKED;
        BlockPos anchor = Rafts.home(pl.getUuid());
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

        // la position enregistrée peut être le pont+1 : on redescend jusqu'au bois
        BlockPos base = anchor;
        for (int i = 0; i < 4 && world.getBlockState(base).isAir(); i++) base = base.down();
        if (world.getBlockState(base).isAir()) {
            ServerPlayNetworking.send(pl,
                    new RaftPreviewPayload(RaftPreviewPayload.NONE, 0, List.of(), List.of()));
            return;
        }

        final ServerWorld w = world;
        Set<BlockPos> found = BlockSail.floodFill(w, base, MAX_BLOCKS);

        // PERF : UN SEUL getBlockState par position. Avant, le comparateur du tri
        // appelait getBlockState → O(n log n) lectures de chunk/palette (≈ 140 000
        // pour un raft au plafond de 10 000 blocs), plus une 3e passe de lecture.
        java.util.Map<BlockPos, BlockState> states = new java.util.HashMap<>(found.size() * 2);
        for (BlockPos p : found) {
            BlockState st = w.getBlockState(p);
            if (!st.isAir()) states.put(p, st);
        }

        // ordre stable (porteurs d'abord) : la miniature ne « scintille » pas
        // d'une sync à l'autre quand le joueur construit. Partition + tri :
        // même ordre qu'avant, sans relire le monde dans le comparateur.
        List<BlockPos> solid = new ArrayList<>();
        List<BlockPos> loose = new ArrayList<>();
        for (var e : states.entrySet()) (e.getValue().isSolid() ? solid : loose).add(e.getKey());
        Comparator<BlockPos> byPos = Comparator.comparingInt(BlockPos::getY)
                .thenComparingInt(BlockPos::getX)
                .thenComparingInt(BlockPos::getZ);
        solid.sort(byPos);
        loose.sort(byPos);
        List<BlockPos> abs = new ArrayList<>(solid.size() + loose.size());
        abs.addAll(solid);
        abs.addAll(loose);

        // table locale des états RELATIFS : sert au culling avant envoi
        java.util.Map<BlockPos, BlockState> cells = new java.util.HashMap<>(states.size() * 2);
        for (var e : states.entrySet()) cells.put(e.getKey().subtract(base), e.getValue());

        List<BlockPos> rel = new ArrayList<>(Math.min(abs.size(), MAX_BLOCKS));
        List<Integer> ids = new ArrayList<>(Math.min(abs.size(), MAX_BLOCKS));
        for (BlockPos p : abs) {
            if (rel.size() >= MAX_BLOCKS) break;
            BlockPos r = p.subtract(base);
            if (Math.abs(r.getX()) > MAX_REL || Math.abs(r.getY()) > MAX_REL
                    || Math.abs(r.getZ()) > MAX_REL) continue;
            BlockState st = states.get(p);
            if (buried(cells, r)) continue;   // enfoui : jamais visible dans l'aperçu
            rel.add(r);
            ids.add(Block.getRawIdFromState(st));
        }
        ServerPlayNetworking.send(pl, new RaftPreviewPayload(status, cells.size(), rel, ids));
    }
}
