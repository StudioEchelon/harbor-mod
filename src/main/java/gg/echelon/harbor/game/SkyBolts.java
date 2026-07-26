package gg.echelon.harbor.game;

import gg.echelon.harbor.network.LightningPayload;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.registry.RegistryKey;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * ÉCLAIRS CUSTOM serveur : pendant TEMPÊTE / OURAGAN, planifie un éclair
 * toutes les 60-200 ticks à 40-120 blocs d'un joueur (chunk chargé), choisit
 * un style pondéré (1..10), broadcast LightningPayload puis joue le TONNERRE
 * avec retard par joueur selon la distance (~17 blocs/tick, cap 3 s).
 * Appelé chaque tick depuis Weather.tick.
 */
public final class SkyBolts {

    /** styles — voir LightningFx côté client. */
    public static final int CLASSIC = 1, SHEET = 2, BLUE = 3, VIOLET = 4, DOUBLE = 5,
            CURTAIN = 6, SPIDER = 7, GOLD = 8, SPHERE = 9, CRIMSON = 10;

    private static final class Thunder {
        final UUID player; final double x, z; int ticksLeft;
        Thunder(UUID player, double x, double z, int ticksLeft) {
            this.player = player; this.x = x; this.z = z; this.ticksLeft = ticksLeft;
        }
    }

    private static final Map<RegistryKey<World>, Integer> TIMERS = new HashMap<>();
    private static final Map<RegistryKey<World>, List<Thunder>> PENDING = new HashMap<>();

    private SkyBolts() {}

    /** un tick de monde : weatherType = Weather.type courant. */
    public static void tick(ServerWorld world, int weatherType) {
        tickThunder(world);
        boolean stormy = weatherType == Weather.STORM || weatherType == Weather.HURRICANE;
        if (!stormy || world.getPlayers().isEmpty()) {
            TIMERS.remove(world.getRegistryKey());
            return;
        }
        boolean hurricane = weatherType == Weather.HURRICANE;
        int left = TIMERS.computeIfAbsent(world.getRegistryKey(),
                k -> delay(world, hurricane));
        left--;
        if (left > 0) {
            TIMERS.put(world.getRegistryKey(), left);
            return;
        }
        TIMERS.put(world.getRegistryKey(), delay(world, hurricane));
        strike(world, hurricane);
    }

    private static int delay(ServerWorld w, boolean hurricane) {
        int d = 60 + w.random.nextInt(141);          // 60-200 ticks
        return hurricane ? Math.max(30, d / 2) : d;  // ouragan : 2× plus fréquent
    }

    private static void strike(ServerWorld world, boolean hurricane) {
        var players = world.getPlayers();
        ServerPlayerEntity pl = players.get(world.random.nextInt(players.size()));
        double a = world.random.nextDouble() * Math.PI * 2;
        double d = 40 + world.random.nextDouble() * 80;          // 40-120 blocs
        double x = pl.getX() + Math.cos(a) * d, z = pl.getZ() + Math.sin(a) * d;
        if (!world.isChunkLoaded((int) x >> 4, (int) z >> 4)) return;

        int style = pickStyle(world, hurricane);
        LightningPayload payload = new LightningPayload(x, z, (byte) style);
        List<Thunder> pending = PENDING.computeIfAbsent(world.getRegistryKey(), k -> new ArrayList<>());
        for (ServerPlayerEntity p : players) {
            ServerPlayNetworking.send(p, payload);
            // vitesse du son ~17 blocs/tick, cap 3 s (60 ticks)
            int wait = (int) Math.min(60, Math.hypot(p.getX() - x, p.getZ() - z) / 17.0);
            pending.add(new Thunder(p.getUuid(), x, z, Math.max(1, wait)));
        }
    }

    /** pondération des 10 styles ; CRIMSON réservé aux tempêtes violentes. */
    private static int pickStyle(ServerWorld w, boolean hurricane) {
        // {style, poids}
        int[][] table = hurricane
                ? new int[][]{{CLASSIC, 8}, {SHEET, 6}, {BLUE, 8}, {VIOLET, 6}, {DOUBLE, 8},
                              {CURTAIN, 18}, {SPIDER, 6}, {GOLD, 4}, {SPHERE, 18}, {CRIMSON, 18}}
                : new int[][]{{CLASSIC, 22}, {SHEET, 14}, {BLUE, 15}, {VIOLET, 8}, {DOUBLE, 12},
                              {CURTAIN, 7}, {SPIDER, 9}, {GOLD, 6}, {SPHERE, 7}, {CRIMSON, 0}};
        int total = 0;
        for (int[] e : table) total += e[1];
        int roll = w.random.nextInt(total);
        for (int[] e : table) {
            roll -= e[1];
            if (roll < 0) return e[0];
        }
        return CLASSIC;
    }

    private static void tickThunder(ServerWorld world) {
        List<Thunder> pending = PENDING.get(world.getRegistryKey());
        if (pending == null || pending.isEmpty()) return;
        Iterator<Thunder> it = pending.iterator();
        while (it.hasNext()) {
            Thunder t = it.next();
            if (--t.ticksLeft > 0) continue;
            it.remove();
            var p = world.getPlayerByUuid(t.player);
            if (p == null) continue;
            float dist = (float) Math.hypot(p.getX() - t.x, p.getZ() - t.z);
            float vol = Math.max(0.35f, 1.6f - dist / 120f);       // plus loin = plus sourd
            float pitch = 0.75f + world.random.nextFloat() * 0.4f;
            world.playSound(null, p.getBlockPos(), SoundEvents.ENTITY_LIGHTNING_BOLT_THUNDER,
                    SoundCategory.WEATHER, vol, pitch);
        }
    }
}
