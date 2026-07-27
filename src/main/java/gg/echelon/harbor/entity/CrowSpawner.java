package gg.echelon.harbor.entity;

import gg.echelon.harbor.HarborAgriculture;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.block.CropBlock;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;

/**
 * SPAWNER DES CORBEAUX — un corbeau n'apparaît QUE là où il y a quelque chose
 * à manger, et jamais en nuée :
 * <ul>
 *   <li>tentative toutes les {@value #PERIOD} ticks ({@value #PERIOD_SECONDS} s)
 *       et par joueur, {@value #CHANCE_PCT} % de chance ;</li>
 *   <li>il faut au moins {@value #MIN_CROPS} blocs de culture repérés par un
 *       échantillonnage de {@value #PROBES} sondes autour du joueur ;</li>
 *   <li>cap dur : jamais plus de {@value #CAP} corbeaux dans un rayon de
 *       {@value #CAP_RADIUS} blocs ;</li>
 *   <li>arrivée en altitude ({@code +10..+16} au-dessus du joueur) et à
 *       {@code 18..34} blocs : on le voit venir.</li>
 * </ul>
 *
 * <p>Monde raft : la terre émergée est à y≥385, donc la recherche de cultures
 * se fait dans une colonne {@code -6..+8} autour du joueur, jamais sur toute
 * la hauteur du monde.</p>
 */
public final class CrowSpawner {

    private CrowSpawner() {}

    /** période d'essai (ticks) — 15 s. */
    public static final int PERIOD = 300;
    public static final int PERIOD_SECONDS = PERIOD / 20;
    public static final int CHANCE_PCT = 22;
    /** cultures minimum repérées pour qu'un corbeau daigne venir. */
    public static final int MIN_CROPS = 3;
    /** sondes tirées au sort par tentative (budget de perf). */
    public static final int PROBES = 40;
    /** cap local de corbeaux. */
    public static final int CAP = 3;
    /** rayon du cap (blocs). */
    public static final int CAP_RADIUS = 48;

    public static void init() {
        ServerTickEvents.END_SERVER_TICK.register(CrowSpawner::tick);
    }

    private static void tick(MinecraftServer server) {
        for (ServerPlayerEntity pl : server.getPlayerManager().getPlayerList()) {
            ServerWorld world = pl.getServerWorld();
            if ((world.getTime() + pl.getId()) % PERIOD != 0) continue;
            if (world.random.nextInt(100) >= CHANCE_PCT) continue;

            int crows = world.getEntitiesByClass(CrowEntity.class,
                    pl.getBoundingBox().expand(CAP_RADIUS), e -> true).size();
            if (crows >= CAP) continue;

            if (countCropsAround(world, pl.getBlockPos()) < MIN_CROPS) continue;

            double a = world.random.nextDouble() * Math.PI * 2;
            double d = 18 + world.random.nextDouble() * 16;
            double x = pl.getX() + Math.cos(a) * d;
            double z = pl.getZ() + Math.sin(a) * d;
            double y = pl.getY() + 10 + world.random.nextInt(7);
            if (!world.isChunkLoaded(((int) x) >> 4, ((int) z) >> 4)) continue;

            CrowEntity crow = HarborAgriculture.CROW.create(world);
            if (crow == null) continue;
            crow.refreshPositionAndAngles(x, y, z, world.random.nextFloat() * 360f, 0);
            world.spawnEntity(crow);
        }
    }

    /** échantillonnage aléatoire : {@value #PROBES} lectures, pas un balayage. */
    private static int countCropsAround(ServerWorld world, BlockPos center) {
        int found = 0;
        for (int i = 0; i < PROBES && found < MIN_CROPS; i++) {
            BlockPos p = center.add(world.random.nextInt(25) - 12,
                    world.random.nextInt(15) - 6,
                    world.random.nextInt(25) - 12);
            if (!world.isChunkLoaded(p.getX() >> 4, p.getZ() >> 4)) continue;
            if (world.getBlockState(p).getBlock() instanceof CropBlock) found++;
        }
        return found;
    }
}
