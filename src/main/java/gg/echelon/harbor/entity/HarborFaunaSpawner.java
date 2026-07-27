package gg.echelon.harbor.entity;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Heightmap;
import net.minecraft.world.World;

/**
 * SPAWNER des 12 mobs aquatiques Harbor : caps locaux stricts (max 2-4/type
 * dans un rayon de 48 blocs autour de chaque joueur), rythme cohérent
 * biome/heure (méduses la nuit, murènes/sirénides/kraken juvénile plus rares
 * que le reste), et RÈGLE ANTI-SPAM DE REQUINS : jamais plus de 3 requins
 * (SharkEntity existant + requin végétarien + requin taureau confondus) dans
 * un même rayon de 48 blocs — comptage fait AVANT de spawner un des deux
 * nouveaux requins.
 *
 * <p>NOTE : {@link gg.echelon.harbor.entity.SharkEntity} est lui-même spawné
 * ailleurs par {@code game.SeaEvents} (méthode {@code spawnShark}, ~ligne 430,
 * et le tick ambiant ~ligne 404-417) avec son propre cap de 3 dans un rayon de
 * 64 — SANS connaissance des deux nouveaux requins. Ce fichier ne peut pas
 * modifier {@code SeaEvents.java} (hors périmètre) : un futur passage devra y
 * brancher le même comptage 3-classes pour que le cap soit symétrique dans les
 * deux sens.</p>
 */
public final class HarborFaunaSpawner {

    private HarborFaunaSpawner() {}

    private static final int CAP_RADIUS = 48;
    private static final double SHARK_CAP_RADIUS = 48;

    public static void init() {
        ServerTickEvents.END_SERVER_TICK.register(HarborFaunaSpawner::tick);
    }

    private static void tick(MinecraftServer server) {
        for (ServerPlayerEntity pl : server.getPlayerManager().getPlayerList()) {
            ServerWorld world = pl.getServerWorld();
            if (!pl.isTouchingWater() && world.getTime() % 20 != 0) continue;
            long t = world.getTime();

            // rythmes décalés par espèce pour étaler le coût (1 tentative / ~seconde / joueur)
            if (t % 60 == 0) trySpawnCommon(world, pl, JellyfishEntity.class, gg.echelon.harbor.Harbor.JELLYFISH,
                    4, isNight(world) ? 0.12f : 0.01f);
            if (t % 70 == 7) trySpawnCommon(world, pl, SardineSchoolEntity.class, gg.echelon.harbor.Harbor.SARDINE_SCHOOL,
                    3, 0.06f);
            if (t % 90 == 14) trySpawnCommon(world, pl, HullCrabEntity.class, gg.echelon.harbor.Harbor.HULL_CRAB,
                    3, 0.05f);
            if (t % 100 == 21) trySpawnCommon(world, pl, PufferGlobeEntity.class, gg.echelon.harbor.Harbor.PUFFER_GLOBE,
                    3, 0.05f);
            if (t % 110 == 28) trySpawnCommon(world, pl, SwordfishEntity.class, gg.echelon.harbor.Harbor.SWORDFISH,
                    2, 0.04f);
            if (t % 130 == 35) trySpawnCommon(world, pl, MantaRayEntity.class, gg.echelon.harbor.Harbor.MANTA_RAY,
                    2, 0.03f);

            // rares
            if (t % 400 == 42) trySpawnCommon(world, pl, ChestTurtleEntity.class, gg.echelon.harbor.Harbor.CHEST_TURTLE,
                    1, 0.015f);
            if (t % 300 == 49) trySpawnCommon(world, pl, MorayEntity.class, gg.echelon.harbor.Harbor.MORAY,
                    2, 0.03f);
            if (t % 600 == 56) trySpawnCommon(world, pl, SirenidEntity.class, gg.echelon.harbor.Harbor.SIRENID,
                    1, 0.008f);
            if (t % 500 == 63) trySpawnCommon(world, pl, KrakenJuvenileEntity.class, gg.echelon.harbor.Harbor.KRAKEN_JUVENILE,
                    1, 0.012f);

            // requins (règle anti-spam 3 toutes espèces confondues / 48 blocs)
            if (t % 240 == 70) trySpawnSharkGuarded(world, pl, gg.echelon.harbor.Harbor.HERBIVORE_SHARK, 2, 0.02f);
            if (t % 260 == 77) trySpawnSharkGuarded(world, pl, gg.echelon.harbor.Harbor.BULL_SHARK, 1, 0.012f);
        }
    }

    private static boolean isNight(ServerWorld world) {
        long tod = world.getTimeOfDay() % 24000;
        return tod > 13000 && tod < 23000;
    }

    /** cap local générique : max {@code cap} instances de cette classe dans CAP_RADIUS. */
    private static <T extends net.minecraft.entity.Entity> void trySpawnCommon(
            ServerWorld world, ServerPlayerEntity near, Class<T> cls,
            net.minecraft.entity.EntityType<?> type, int cap, float chance) {
        if (world.random.nextFloat() > chance) return;
        int count = world.getEntitiesByClass(cls, near.getBoundingBox().expand(CAP_RADIUS), e -> true).size();
        if (count >= cap) return;
        spawnNear(world, near, type);
    }

    /** requins : comptage COMMUN des 3 classes (SharkEntity + HerbivoreShark + BullShark). */
    private static void trySpawnSharkGuarded(ServerWorld world, ServerPlayerEntity near,
                                              net.minecraft.entity.EntityType<?> type, int perSpeciesCap, float chance) {
        if (world.random.nextFloat() > chance) return;
        var box = near.getBoundingBox().expand(SHARK_CAP_RADIUS);
        int sharks = world.getEntitiesByClass(SharkEntity.class, box, e -> true).size()
                + world.getEntitiesByClass(HerbivoreSharkEntity.class, box, e -> true).size()
                + world.getEntitiesByClass(BullSharkEntity.class, box, e -> true).size();
        if (sharks >= 3) return;   // plafond global anti-spam
        int ofThisType = world.getEntitiesByClass(type.getBaseClass(), box, e -> true).size();
        if (ofThisType >= perSpeciesCap) return;
        spawnNear(world, near, type);
    }

    private static void spawnNear(ServerWorld world, ServerPlayerEntity near, net.minecraft.entity.EntityType<?> type) {
        double a = world.random.nextDouble() * Math.PI * 2;
        double d = 20 + world.random.nextDouble() * 24;
        double x = near.getX() + Math.cos(a) * d, z = near.getZ() + Math.sin(a) * d;
        if (!world.isChunkLoaded(((int) x) >> 4, ((int) z) >> 4)) return;
        int top = world.getTopY(Heightmap.Type.MOTION_BLOCKING, (int) x, (int) z);
        // spawn quelque part entre le fond et la surface, toujours dans l'eau
        int y = top - 2 - world.random.nextInt(Math.max(1, Math.min(20, top - 1)));
        BlockPos pos = new BlockPos((int) x, y, (int) z);
        if (!world.getFluidState(pos).isIn(FluidTags.WATER)) return;
        var entity = type.create(world);
        if (entity == null) return;
        entity.refreshPositionAndAngles(x, y, z, world.random.nextFloat() * 360f, 0);
        world.spawnEntity(entity);
    }
}
