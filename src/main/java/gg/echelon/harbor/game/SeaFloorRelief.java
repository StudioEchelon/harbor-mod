package gg.echelon.harbor.game;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.block.Blocks;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;

import java.util.ArrayDeque;

/**
 * RELIEF DU FOND MARIN, SANS COÛT DE GÉNÉRATION : l'océan génère PLAT
 * (instantané), puis ce sculpteur monte dunes et collines en tâche de fond
 * (64 colonnes par tick max — jamais bloquant). Déterministe par la seed :
 * re-sculpter un chunk déjà fait ne change rien.
 */
public final class SeaFloorRelief {

    /** 1er Y d'EAU du superflat (min_y 320 + 24 couches solides) — le fond plat est à 343. */
    private static final int FLAT_FLOOR_TOP = 344;
    /** 26 → 18 : avec 40 blocs d'eau utile (344..383), une dune de 18 laisse
     *  encore ≥ 22 blocs d'eau au-dessus — le relief ne frôle jamais la surface. */
    private static final int MAX_HEIGHT = 18;
    /** PERF : 12 → 6. Chaque colonne pose jusqu'à MAX_HEIGHT blocs (relight sous
     *  la colonne d'eau). 6 colonnes/tick suffisent : un chunk est sculpté en ~43
     *  ticks (2 s), invisible à l'œil — le sculpteur travaille en avant du joueur. */
    private static final int COLUMNS_PER_TICK = 6;

    /**
     * PERF — Y MAXIMAL où le fond marin peut se trouver dans {@code harbor:ocean}.
     *
     * <p>La dimension est un SUPERFLAT : bedrock/deepslate/stone/gravel/sable
     * jusqu'à {@link #FLAT_FLOOR_TOP} − 1 (343), puis <b>40 blocs d'eau</b> jusqu'à
     * la mer (surface = 384, inchangée). Tous les systèmes de fond partent de ce
     * plafond au lieu du sommet de la colonne : scans courts et jamais piégés par
     * une île ou une épave flottante à la place du vrai plancher.
     *
     * <p>Le relief ne dépasse jamais {@code FLAT_FLOOR_TOP + MAX_HEIGHT} (362) et
     * le décor rocheux ajoute ≤ 5 blocs : partir de 370 est donc exact, et reste
     * sous la surface (383 = dernier bloc d'eau).
     */
    public static final int SCAN_TOP = FLAT_FLOOR_TOP + MAX_HEIGHT + 8;   // = 370

    private record Job(ServerWorld world, ChunkPos pos, int nextColumn) {}

    private static final ArrayDeque<Job> QUEUE = new ArrayDeque<>();

    private SeaFloorRelief() {}

    public static void init() {
        ServerChunkEvents.CHUNK_LOAD.register((world, chunk) -> {
            if (!world.getRegistryKey().equals(Rafts.OCEAN)) return;
            if (QUEUE.size() < 256) QUEUE.add(new Job(world, chunk.getPos(), 0));
        });
        ServerTickEvents.END_SERVER_TICK.register(srv -> Perf.time("relief", () -> {
            int budget = COLUMNS_PER_TICK;
            while (budget > 0 && !QUEUE.isEmpty()) {
                Job j = QUEUE.poll();
                if (!j.world.isChunkLoaded(j.pos.x, j.pos.z)) continue;
                // PERF : ce système était le SEUL sans garde de proximité — il
                // sculptait n'importe quel chunk chargé de harbor:ocean, y compris
                // ceux laissés chargés loin de tout joueur (ticket portail, etc.).
                if (!NearPlayer.within(j.world, j.pos.getCenterX(), j.pos.getCenterZ(), 224)) continue;
                // idempotence : colonne 0 déjà sculptée (ou plate) → re-check pas cher
                int done = sculpt(j, budget);
                budget -= (done - j.nextColumn);
                if (done < 256) QUEUE.addFirst(new Job(j.world, j.pos, done));
            }
        }));
    }

    /** sculpte les colonnes [nextColumn, …) du chunk, retourne l'index atteint. */
    private static int sculpt(Job j, int budget) {
        ServerWorld world = j.world;
        ChunkPos cp = j.pos;
        int col = j.nextColumn;
        int end = Math.min(256, col + budget);
        BlockPos.Mutable m = new BlockPos.Mutable();
        for (; col < end; col++) {
            int lx = col & 15, lz = col >> 4;
            int x = cp.getStartX() + lx, z = cp.getStartZ() + lz;
            int h = height(world.getSeed(), x, z);
            if (h <= 0) continue;
            // déjà sculpté ? le bloc juste au-dessus du fond plat n'est plus de l'eau
            m.set(x, FLAT_FLOOR_TOP, z);
            if (!world.getBlockState(m).isOf(Blocks.WATER) && h > 1) {
                // colonne déjà pleine — on suppose le chunk fait (déterministe)
                if (col == j.nextColumn) return 256;
                continue;
            }
            for (int y = 0; y < h; y++) {
                m.set(x, FLAT_FLOOR_TOP + y, z);
                boolean top = y >= h - 2;
                world.setBlockState(m, top ? Blocks.SAND.getDefaultState()
                        : (y < h / 2 ? Blocks.STONE.getDefaultState() : Blocks.GRAVEL.getDefaultState()),
                        2 | 16);
            }
        }
        return col;
    }

    // ── value noise maison, 2 octaves, déterministe ────────────────────
    private static int height(long seed, int x, int z) {
        double n = octave(seed, x, z, 48) * 0.72 + octave(seed ^ 0x9E37L, x, z, 14) * 0.28;
        n = n * 1.55 - 0.62;                       // majorité de plaine, bosses franches
        return n <= 0 ? 0 : (int) (n * MAX_HEIGHT);
    }

    private static double octave(long seed, int x, int z, int cell) {
        int gx = Math.floorDiv(x, cell), gz = Math.floorDiv(z, cell);
        double fx = (x - gx * (double) cell) / cell, fz = (z - gz * (double) cell) / cell;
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
}
