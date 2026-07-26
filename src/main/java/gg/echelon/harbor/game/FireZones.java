package gg.echelon.harbor.game;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Zones de flammes (bouteilles de rhum) : nappe de feu au sol pendant 6 s,
 * enflamme et brûle tout ce qui y traîne. Que des particules — aucun bloc
 * de feu posé, rien à nettoyer.
 */
public final class FireZones {

    private static final class Zone {
        ServerWorld world; Vec3d pos; Entity owner; int ticks = 120;
        Zone(ServerWorld w, Vec3d p, Entity o) { world = w; pos = p; owner = o; }
    }

    private static final List<Zone> ZONES = new ArrayList<>();
    private static final double RADIUS = 3.5;

    private FireZones() {}

    public static void init() {
        ServerTickEvents.END_SERVER_TICK.register(srv -> Perf.time("zones-feu", () -> {
            for (Iterator<Zone> it = ZONES.iterator(); it.hasNext(); ) {
                Zone z = it.next();
                if (--z.ticks <= 0) { it.remove(); continue; }

                // crépitement sonore
                if (z.ticks % 25 == 0) {
                    z.world.playSound(null, net.minecraft.util.math.BlockPos.ofFloored(z.pos),
                            net.minecraft.sound.SoundEvents.BLOCK_FIRE_AMBIENT,
                            net.minecraft.sound.SoundCategory.BLOCKS, 1f, 1f);
                }

                // brûlure : toutes les 10 ticks
                if (z.ticks % 10 == 0) {
                    for (Entity e : z.world.getOtherEntities(null,
                            new Box(z.pos.add(-RADIUS, -1, -RADIUS), z.pos.add(RADIUS, 2.5, RADIUS)),
                            en -> en instanceof LivingEntity && en.isAlive() && en != null)) {
                        if (e.getPos().subtract(z.pos).horizontalLength() > RADIUS) continue;
                        e.setOnFireFor(3);
                        e.damage(z.world.getDamageSources().inFire(), 1.5f);
                    }
                }
            }
        }));
    }

    public static void ignite(ServerWorld world, Vec3d pos, Entity owner) {
        Zone z = new Zone(world, pos, owner);
        ZONES.add(z);
        var payload = new gg.echelon.harbor.network.FireZonePayload(pos.x, pos.y, pos.z, z.ticks);
        for (var pl : world.getPlayers()) {
            if (pl.getPos().squaredDistanceTo(pos) < 96 * 96) {
                net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(pl, payload);
            }
        }
    }
}
