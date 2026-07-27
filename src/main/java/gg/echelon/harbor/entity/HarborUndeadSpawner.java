package gg.echelon.harbor.entity;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.world.Heightmap;

/**
 * SPAWNER des morts-vivants marins — même discipline que
 * {@link HarborFaunaSpawner}, à savoir : <b>un cap LOCAL par espèce ET un cap
 * GLOBAL toutes espèces confondues</b>, tous deux mesurés dans le même rayon
 * ({@link #CAP_RADIUS}), avec un rayon de despawn plus grand pour que la
 * population ne « fuie » pas hors du cap avant d'être recomptée.
 *
 * <p>Le cap global {@link #GLOBAL_CAP} est le vrai garde-fou : sans lui, six
 * espèces avec chacune un petit cap de 2-3 additionnent leurs plafonds et on se
 * retrouve à 15 hostiles autour d'un raft. Il est vérifié AVANT tout tirage.</p>
 *
 * <p>Tout est nocturne : de jour, ce fichier ne fait strictement rien (un seul
 * test d'heure par joueur et par tick de scrutation).</p>
 */
public final class HarborUndeadSpawner {

    private HarborUndeadSpawner() {}

    /** rayon commun des caps (cohérent avec le despawn vanilla à 32/128). */
    public static final int CAP_RADIUS = 48;
    /** plafond TOUTES espèces mortes-vivantes confondues dans CAP_RADIUS. */
    private static final int GLOBAL_CAP = 8;
    /** rayon de non-recouvrement des mini-boss. */
    private static final int BOSS_RADIUS = 128;

    public static void init() {
        ServerTickEvents.END_SERVER_TICK.register(HarborUndeadSpawner::tick);
    }

    private static void tick(MinecraftServer server) {
        for (ServerPlayerEntity pl : server.getPlayerManager().getPlayerList()) {
            ServerWorld world = pl.getServerWorld();
            long t = world.getTime();
            if (t % 20 != 0 && t % 23 != 0) continue;      // scrutation légère
            if (!isNight(world)) continue;                  // TOUT est nocturne

            Box box = pl.getBoundingBox().expand(CAP_RADIUS);
            if (countUndead(world, box) >= GLOBAL_CAP) continue;

            // ── troupe commune ─────────────────────────────────────────
            if (t % 140 == 0) trySpawn(world, pl, box, CorsairDrownedEntity.class,
                    gg.echelon.harbor.HarborUndead.CORSAIR_DROWNED, 3, 0.10f, Where.WATER);
            if (t % 160 == 20) trySpawn(world, pl, box, CrewSkeletonEntity.class,
                    gg.echelon.harbor.HarborUndead.CREW_SKELETON, 3, 0.09f, Where.SURFACE);
            if (t % 240 == 40) trySpawn(world, pl, box, CannoneerSkeletonEntity.class,
                    gg.echelon.harbor.HarborUndead.CANNONEER_SKELETON, 1, 0.05f, Where.SURFACE);

            // ── rares ──────────────────────────────────────────────────
            if (t % 400 == 60) trySpawn(world, pl, box, ReefWitchEntity.class,
                    gg.echelon.harbor.HarborUndead.REEF_WITCH, 1, 0.025f, Where.SURFACE);
            if (t % 600 == 80) trySpawn(world, pl, box, IceWalkerEntity.class,
                    gg.echelon.harbor.HarborUndead.ICE_WALKER, 1, 0.020f, Where.SURFACE);

            // ── mini-boss : très rare, jamais deux dans BOSS_RADIUS ─────
            if (t % 1200 == 100) tryBoss(world, pl);
        }
    }

    /** compte TOUTES les espèces mortes-vivantes Harbor dans la boîte. */
    private static int countUndead(ServerWorld world, Box box) {
        return world.getEntitiesByClass(CorsairDrownedEntity.class, box, e -> true).size()
                + world.getEntitiesByClass(CrewSkeletonEntity.class, box, e -> true).size()
                + world.getEntitiesByClass(CannoneerSkeletonEntity.class, box, e -> true).size()
                + world.getEntitiesByClass(ReefWitchEntity.class, box, e -> true).size()
                + world.getEntitiesByClass(IceWalkerEntity.class, box, e -> true).size();
    }

    private static <T extends Entity> void trySpawn(ServerWorld world, ServerPlayerEntity near, Box box,
                                                    Class<T> cls, EntityType<?> type,
                                                    int cap, float chance, Where where) {
        if (world.random.nextFloat() > chance) return;
        if (world.getEntitiesByClass(cls, box, e -> true).size() >= cap) return;
        spawnNear(world, near, type, where);
    }

    private static void tryBoss(ServerWorld world, ServerPlayerEntity near) {
        if (world.random.nextFloat() > 0.012f) return;
        if (!world.getEntitiesByClass(UndeadBossEntity.class,
                near.getBoundingBox().expand(BOSS_RADIUS), e -> e.isAlive()).isEmpty()) return;

        EntityType<?> type = switch (world.random.nextInt(3)) {
            case 0 -> gg.echelon.harbor.HarborUndead.SKELETON_KING;
            case 1 -> gg.echelon.harbor.HarborUndead.ZOMBIE_KING;
            default -> gg.echelon.harbor.HarborUndead.DROWNED_ADMIRAL;
        };
        spawnNear(world, near, type, Where.SURFACE);
    }

    /** où poser le mob : à la surface (marche/nage) ou entre deux eaux. */
    public enum Where { SURFACE, WATER }

    /** apparition à 24-44 blocs du joueur — assez loin pour qu'on le voie venir. */
    private static Entity spawnNear(ServerWorld world, ServerPlayerEntity near,
                                    EntityType<?> type, Where where) {
        double a = world.random.nextDouble() * Math.PI * 2;
        double d = 24 + world.random.nextDouble() * 20;
        double x = near.getX() + Math.cos(a) * d, z = near.getZ() + Math.sin(a) * d;
        if (!world.isChunkLoaded(((int) x) >> 4, ((int) z) >> 4)) return null;

        int top = world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, (int) x, (int) z);
        double y;
        if (where == Where.WATER) {
            // entre deux eaux : 2 à 8 blocs sous la surface, jamais dans le fond
            int depth = 2 + world.random.nextInt(7);
            BlockPos p = new BlockPos((int) x, top - depth, (int) z);
            if (!world.getFluidState(p).isIn(FluidTags.WATER)) return null;
            y = top - depth;
        } else {
            BlockPos p = new BlockPos((int) x, top - 1, (int) z);
            // surface : eau OU sol solide, mais pas dans un mur
            if (!world.getFluidState(p).isIn(FluidTags.WATER)
                    && !world.getBlockState(p).isSolidBlock(world, p)) return null;
            y = top;
        }
        return spawnAt(world, type, x, y, z);
    }

    /**
     * Pose un mob à une position donnée. PUBLIC et sans dépendance au cycle
     * jour/nuit : c'est le point d'entrée pour la lune de sang
     * ({@code game/OceanEvents}) et pour le futur raid pirate.
     */
    public static Entity spawnAt(ServerWorld world, EntityType<?> type, double x, double y, double z) {
        Entity e = type.create(world);
        if (e == null) return null;
        e.refreshPositionAndAngles(x, y, z, world.random.nextFloat() * 360f, 0);
        if (e instanceof MobEntity mob) mob.setCanPickUpLoot(false);
        world.spawnEntity(e);
        return e;
    }

    public static boolean isNight(ServerWorld world) {
        long tod = world.getTimeOfDay() % 24000L;
        return tod > 13000 && tod < 23000;
    }
}
