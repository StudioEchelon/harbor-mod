package gg.echelon.harbor.game;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.state.property.Properties;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.random.Random;

import java.util.ArrayDeque;
import java.util.Queue;

/**
 * CAILLOUX À MINERAIS — de petits rochers émergés (1 à 3 blocs hors de l'eau)
 * semés partout sur l'océan des mondes-radeau. Fréquents mais POOR : on n'y
 * ramasse qu'une poignée de pierre et, de temps en temps, un bloc de minerai.
 * C'est la source de pierre du début de partie en mer — celle qui évite d'avoir
 * à plonger 40 blocs avant d'avoir un four.
 *
 * <p><b>Variantes visuelles</b> : le socle change selon ce que le caillou
 * contient (tuf pour le cuivre, blackstone pour le charbon et l'échelonium,
 * granite pour l'or, calcite pour les gemmes…), ce qui permet de repérer les
 * cailloux intéressants à la barre.</p>
 *
 * <h2>Coupe (superflat radeau : eau 344..383, premier Y d'air = 384)</h2>
 * <pre>
 *   386   sommet occasionnel (30 %)          ← émergé
 *   385   corps du caillou, TOUJOURS au sec  ← émergé (règle y≥385)
 *   384   ligne de flottaison (la houle GPU lèche ce niveau)
 *   383   base immergée : le rocher plonge dans l'eau
 * </pre>
 *
 * <h2>Perf</h2>
 * Génération À LA DÉCOUVERTE DE CHUNK, jamais par balayage : un tirage
 * déterministe par chunk (seed du monde ⊕ position), au plus
 * {@value #PER_TICK} chunks traités par tick, et rien sans joueur à portée.
 * Un caillou coûte moins de 10 {@code setBlockState} : pas besoin de chantier
 * budgété comme pour les îles.
 *
 * <h2>Idempotence</h2>
 * Un caillou n'est semé que si la colonne est VIERGE : y=383 encore de l'eau ET
 * y=384/385 encore de l'air. Comme le rocher occupe justement y=383, il ne
 * repousse pas tant que sa base immergée n'a pas été minée elle aussi.
 */
public final class OrePebbles {

    private static final int PER_TICK = 2;
    private static final int QUEUE_CAP = 192;
    /** on laisse le radeau de départ tranquille (il occupe le centre du monde). */
    private static final int MIN_DIST = 14;
    /** proportion de chunks portant au moins un caillou.
     *  0,55 → 0,28 : à 0,55 × 1-2 cailloux on tombait sur un rocher tous les
     *  ~18 blocs, ce qui en faisait du BRUIT VISUEL plutôt qu'une trouvaille.
     *  Fréquence divisée par deux (~1 caillou tous les ~26 blocs) ; la table de
     *  rareté du CONTENU ({@link #place}) est inchangée — un caillou reste
     *  exactement aussi intéressant, il est juste moins omniprésent. */
    private static final float CHUNK_CHANCE = 0.28f;

    private static final int SURFACE_Y = Rafts.OCEAN_SURFACE_Y;       // 384 = premier Y d'air
    private static final int WATERLINE_Y = SURFACE_Y - 1;             // 383 = dernier bloc d'eau

    private record Pending(ServerWorld world, ChunkPos pos) {}

    private static final Queue<Pending> QUEUE = new ArrayDeque<>();

    private OrePebbles() {}

    public static void init() {
        ServerChunkEvents.CHUNK_LOAD.register((world, chunk) -> {
            if (!isRaftWorld(world)) return;
            if (QUEUE.size() < QUEUE_CAP) QUEUE.add(new Pending(world, chunk.getPos()));
        });
        Perf.tick("cailloux-minerais", srv -> {
            for (int n = 0; n < PER_TICK && !QUEUE.isEmpty(); n++) {
                Pending p = QUEUE.poll();
                if (srv.getWorld(p.world.getRegistryKey()) != p.world) continue;      // monde déchargé
                if (!p.world.isChunkLoaded(p.pos.x, p.pos.z)) continue;
                if (!NearPlayer.within(p.world, p.pos.getCenterX(), p.pos.getCenterZ(), 160)) continue;
                Perf.time("cailloux-minerais-pose", () -> seed(p.world, p.pos));
            }
        });
    }

    private static boolean isRaftWorld(ServerWorld w) {
        Identifier id = w.getRegistryKey().getValue();
        return id.getNamespace().equals("harbor") && id.getPath().startsWith("raft/");
    }

    private static void seed(ServerWorld world, ChunkPos cp) {
        // déterministe par chunk : re-semer un chunk déjà traité ne change rien
        Random rnd = Random.create(world.getSeed() ^ cp.toLong() ^ 0xCA110B15L);
        if (rnd.nextFloat() > CHUNK_CHANCE) return;
        int n = 1 + rnd.nextInt(2);                    // 1-2 cailloux par chunk retenu
        for (int i = 0; i < n; i++) {
            int x = cp.getStartX() + 2 + rnd.nextInt(12);   // marge : le caillou reste DANS le chunk
            int z = cp.getStartZ() + 2 + rnd.nextInt(12);
            if (Math.hypot(x, z) < MIN_DIST) continue;
            if (!pristine(world, x, z)) continue;
            place(world, x, z, rnd);
        }
    }

    /** colonne d'océan VIERGE : eau à 383, air à 384/385, et rien de solide juste
     *  à côté (on ne veut pas coller un caillou au bord d'une île ou d'un radeau). */
    private static boolean pristine(ServerWorld w, int x, int z) {
        if (!w.getFluidState(new BlockPos(x, WATERLINE_Y, z)).isIn(FluidTags.WATER)) return false;
        if (!w.getBlockState(new BlockPos(x, SURFACE_Y, z)).isAir()) return false;
        if (!w.getBlockState(new BlockPos(x, SURFACE_Y + 1, z)).isAir()) return false;
        for (Direction d : Direction.Type.HORIZONTAL) {
            if (!w.getBlockState(new BlockPos(x + d.getOffsetX(), SURFACE_Y, z + d.getOffsetZ())).isAir()) return false;
        }
        return true;
    }

    /** le caillou : socle immergé, corps à la ligne de flottaison, sommet au sec. */
    private static void place(ServerWorld w, int x, int z, Random rnd) {
        Variant v = roll(rnd);
        BlockPos base = new BlockPos(x, WATERLINE_Y, z);
        set(w, base, v.rock);
        set(w, base.up(), v.rock);                                   // 384 : ligne de flottaison
        // 1-2 éclats à la flottaison, pour casser la silhouette en colonne
        for (Direction d : Direction.Type.HORIZONTAL) {
            if (rnd.nextFloat() < 0.30f) {
                BlockPos p = base.up().offset(d);
                if (w.getBlockState(p).isAir()) set(w, p, rnd.nextFloat() < 0.5f ? v.rock : v.rubble);
            }
        }
        // ── partie ÉMERGÉE (y ≥ 385) : c'est elle qu'on voit de loin ──
        BlockPos top = base.up(2);                                   // 385
        set(w, top, v.ore != null && rnd.nextFloat() < 0.75f ? v.ore : v.rock);
        boolean tall = rnd.nextFloat() < 0.30f;
        if (tall) {
            set(w, top.up(), v.ore != null && rnd.nextFloat() < 0.45f ? v.ore : v.rubble);
        }
        // améthyste : une grappe qui pointe au sommet (repérable de très loin)
        if (v.cluster && w.getBlockState(top.up(tall ? 2 : 1)).isAir()) {
            w.setBlockState(top.up(tall ? 2 : 1), Blocks.AMETHYST_CLUSTER.getDefaultState()
                    .with(Properties.FACING, Direction.UP)
                    .with(Properties.WATERLOGGED, false), 2 | 16);
        }
    }

    private static void set(ServerWorld w, BlockPos p, Block b) {
        w.setBlockState(p, b.getDefaultState(), 2 | 16);
    }

    /** {@code rock}/{@code rubble} = habillage (varie selon le minerai contenu),
     *  {@code ore} = le bloc payant (null pour un caillou stérile). */
    private record Variant(Block rock, Block rubble, Block ore, boolean cluster) {}

    /**
     * Table de rareté. ~55 % de cailloux STÉRILES (juste de la pierre), le reste
     * dominé par charbon/cuivre/fer. Les gemmes Harbor, l'échelonium et le
     * diamant existent mais restent anecdotiques : un caillou n'en porte qu'UN
     * bloc, et il faut en casser des centaines pour en vivre.
     */
    private static Variant roll(Random rnd) {
        float r = rnd.nextFloat();
        if (r < 0.20f) return new Variant(Blocks.STONE, Blocks.COBBLESTONE, null, false);
        if (r < 0.35f) return new Variant(Blocks.COBBLESTONE, Blocks.MOSSY_COBBLESTONE, null, false);
        if (r < 0.45f) return new Variant(Blocks.ANDESITE, Blocks.COBBLESTONE, null, false);
        if (r < 0.51f) return new Variant(Blocks.DIORITE, Blocks.COBBLESTONE, null, false);
        if (r < 0.56f) return new Variant(Blocks.GRANITE, Blocks.COBBLESTONE, null, false);
        if (r < 0.68f) return new Variant(Blocks.BLACKSTONE, Blocks.BASALT, Blocks.COAL_ORE, false);
        if (r < 0.78f) return new Variant(Blocks.TUFF, Blocks.COBBLESTONE, Blocks.COPPER_ORE, false);
        if (r < 0.87f) return new Variant(Blocks.STONE, Blocks.COBBLESTONE, Blocks.IRON_ORE, false);
        if (r < 0.91f) return new Variant(Blocks.TUFF, Blocks.ANDESITE, Blocks.REDSTONE_ORE, false);
        if (r < 0.94f) return new Variant(Blocks.GRANITE, Blocks.COBBLESTONE, Blocks.GOLD_ORE, false);
        if (r < 0.962f) return new Variant(Blocks.DIORITE, Blocks.COBBLESTONE, Blocks.LAPIS_ORE, false);
        if (r < 0.982f) return new Variant(Blocks.CALCITE, Blocks.SMOOTH_BASALT, Blocks.AMETHYST_BLOCK, true);
        if (r < 0.988f) return new Variant(Blocks.DEEPSLATE, Blocks.COBBLED_DEEPSLATE,
                Blocks.DEEPSLATE_DIAMOND_ORE, false);
        if (r < 0.994f) return new Variant(Blocks.BLACKSTONE, Blocks.BASALT,
                gg.echelon.harbor.HarborBlocks.ECHELONIUM_ORE, false);
        // ── les 5 gemmes Harbor : le socle prend une teinte « géode » ──
        var sets = gg.echelon.harbor.HarborOres.SETS;
        if (sets.isEmpty()) return new Variant(Blocks.STONE, Blocks.COBBLESTONE, Blocks.IRON_ORE, false);
        return new Variant(Blocks.CALCITE, Blocks.TUFF, sets.get(rnd.nextInt(sets.size())).ore(), false);
    }
}
