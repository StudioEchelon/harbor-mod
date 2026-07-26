package gg.echelon.harbor.game;

import gg.echelon.harbor.HarborRaiders;
import gg.echelon.harbor.entity.MuncherFishEntity;
import gg.echelon.harbor.entity.SeagullEntity;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.block.CropBlock;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.random.Random;

/**
 * PILLEURS DE CULTURES — boucle de spawn rare, par joueur, style SeaEvents :
 * — MOUETTE : ~1/4 toutes les 2 min s'il y a des cultures autour, max 2 par zone.
 * — POISSON-GLOUTON : ~1/6 toutes les 2 min, max 1 par zone.
 * Toutes les vérifications passent par isChunkLoaded (aucun sync-load).
 */
public final class Raiders {

    private static final int PERIOD = 2400;          // 2 min
    private static final int SCAN_RADIUS = 24;
    private static int clock = 0;

    private Raiders() {}

    public static void init() {
        ServerTickEvents.END_SERVER_TICK.register(srv -> {
            if (++clock % PERIOD != 0) return;
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                tryRaid(pl);
            }
        });
    }

    private static void tryRaid(ServerPlayerEntity pl) {
        ServerWorld world = pl.getServerWorld();
        Random rand = world.random;

        // il faut des cultures dans les chunks CHARGÉS autour du joueur
        BlockPos crop = findCropNear(world, pl.getBlockPos(), rand);
        if (crop == null) return;

        // MOUETTE : 1 chance sur 4, max 2 dans la zone
        if (rand.nextInt(4) == 0) {
            Box zone = pl.getBoundingBox().expand(64);
            if (world.getEntitiesByType(HarborRaiders.SEAGULL, zone, e -> true).size() < 2) {
                spawnSeagull(world, pl, crop, rand);
            }
        }

        // POISSON-GLOUTON : 1 chance sur 6, max 1 dans la zone
        if (rand.nextInt(6) == 0) {
            Box zone = pl.getBoundingBox().expand(48);
            if (world.getEntitiesByType(HarborRaiders.MUNCHER, zone, e -> true).isEmpty()) {
                spawnMuncher(world, pl, crop, rand);
            }
        }
    }

    /** scan léger : 8 positions aléatoires ±24 blocs, colonne courte, chunks chargés only.
     *  Raid uniquement sur une VRAIE ferme (≥ 5 cultures) — les petites
     *  plantations de départ sont épargnées. */
    private static BlockPos findCropNear(ServerWorld world, BlockPos base, Random rand) {
        BlockPos first = null;
        int count = 0;
        for (int tries = 0; tries < 16; tries++) {
            int dx = rand.nextInt(SCAN_RADIUS * 2 + 1) - SCAN_RADIUS;
            int dz = rand.nextInt(SCAN_RADIUS * 2 + 1) - SCAN_RADIUS;
            if (!world.isChunkLoaded((base.getX() + dx) >> 4, (base.getZ() + dz) >> 4)) continue;
            for (int dy = -4; dy <= 4; dy++) {
                BlockPos p = base.add(dx, dy, dz);
                if (world.getBlockState(p).getBlock() instanceof CropBlock) {
                    if (first == null) first = p;
                    count++;
                    break;
                }
            }
        }
        return count >= 5 ? first : null;
    }

    private static void spawnSeagull(ServerWorld world, ServerPlayerEntity pl, BlockPos crop, Random rand) {
        double ang = rand.nextDouble() * Math.PI * 2;
        double x = crop.getX() + Math.cos(ang) * 20, z = crop.getZ() + Math.sin(ang) * 20;
        if (!world.isChunkLoaded(((int) x) >> 4, ((int) z) >> 4)) return;
        SeagullEntity gull = HarborRaiders.SEAGULL.create(world);
        if (gull == null) return;
        gull.refreshPositionAndAngles(x, crop.getY() + 40, z, rand.nextFloat() * 360f, 0);
        world.spawnEntity(gull);
        world.playSound(null, pl.getBlockPos(),
                net.minecraft.sound.SoundEvents.ENTITY_PARROT_AMBIENT,
                net.minecraft.sound.SoundCategory.NEUTRAL, 1.2f, 0.6f);
    }

    private static void spawnMuncher(ServerWorld world, ServerPlayerEntity pl, BlockPos crop, Random rand) {
        // point d'eau proche de la culture (bord de raft) — chunks chargés only
        for (int tries = 0; tries < 12; tries++) {
            int dx = rand.nextInt(17) - 8, dz = rand.nextInt(17) - 8;
            BlockPos p = crop.add(dx, 0, dz);
            if (!world.isChunkLoaded(p.getX() >> 4, p.getZ() >> 4)) continue;
            for (int dy = -3; dy <= 1; dy++) {
                BlockPos w = p.add(0, dy, 0);
                if (world.getFluidState(w).isIn(FluidTags.WATER)
                        && world.getFluidState(w.up()).isIn(FluidTags.WATER)) {
                    MuncherFishEntity fish = HarborRaiders.MUNCHER.create(world);
                    if (fish == null) return;
                    fish.refreshPositionAndAngles(w.getX() + 0.5, w.getY() + 0.3, w.getZ() + 0.5,
                            rand.nextFloat() * 360f, 0);
                    world.spawnEntity(fish);
                    return;
                }
            }
        }
    }
}
