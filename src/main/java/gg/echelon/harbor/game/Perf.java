package gg.echelon.harbor.game;

import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.text.Text;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Profilage maison des systèmes Harbor : chaque tick serveur est chronométré
 * par système, moyenne glissante sur 200 ticks. /harbor perf pour lire.
 */
public final class Perf {

    private static final class Stat { long total; long max; int n; }

    private static final Map<String, Stat> STATS = new LinkedHashMap<>();
    private static final int WINDOW = 200;

    private Perf() {}

    public static void time(String name, Runnable r) {
        long t0 = System.nanoTime();
        r.run();
        long dt = System.nanoTime() - t0;
        Stat s = STATS.computeIfAbsent(name, k -> new Stat());
        s.total += dt;
        s.max = Math.max(s.max, dt);
        if (++s.n >= WINDOW) { s.total = dt; s.max = dt; s.n = 1; }
    }

    public static void init() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(net.minecraft.server.command.CommandManager.literal("harbor")
                        .then(net.minecraft.server.command.CommandManager.literal("perf")
                                .executes(ctx -> {
                                    ctx.getSource().sendFeedback(() ->
                                            Text.literal("§b⚓ Harbor perf §7(budget tick : 50 000 µs)"), false);
                                    long grand = 0;
                                    for (var e : STATS.entrySet()) {
                                        Stat s = e.getValue();
                                        if (s.n == 0) continue;
                                        long avg = s.total / s.n / 1000;
                                        grand += avg;
                                        final String line = String.format("§f%-12s §aavg %4d µs §7/ tick   §6max %5d µs",
                                                e.getKey(), avg, s.max / 1000);
                                        ctx.getSource().sendFeedback(() -> Text.literal(line), false);
                                    }
                                    final long g = grand;
                                    ctx.getSource().sendFeedback(() -> Text.literal(
                                            "§fTOTAL Harbor : §a" + g + " µs §7= " + String.format("%.2f", g / 500.0) + " % du tick"), false);
                                    return 1;
                                }))));
    }
}
