package gg.echelon.harbor.game;

import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Profilage maison des systèmes Harbor : chaque tick serveur est chronométré
 * par système, moyenne glissante sur 200 ticks. /harbor perf pour lire.
 *
 * Deux façons d'instrumenter :
 *   - Perf.tick("nom", srv -> { ... })   → enregistre ET chronomètre le handler
 *   - Perf.time("nom", () -> { ... })    → chronomètre un bloc quelconque
 */
public final class Perf {

    private static final class Stat { long total; long max; int n; long calls; }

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
        s.calls++;
        if (++s.n >= WINDOW) { s.total = dt; s.max = dt; s.n = 1; }
    }

    /** Enregistre un handler de fin de tick serveur, déjà chronométré. */
    public static void tick(String name, ServerTickEvents.EndTick handler) {
        ServerTickEvents.END_SERVER_TICK.register(srv -> time(name, () -> handler.onEndTick(srv)));
    }

    private static void reset() { STATS.clear(); }

    /**
     * Recensement des entités par monde. Sert à CONFIRMER (ou infirmer) une
     * accumulation au lieu de la supposer : si le lag monte avec le temps,
     * cette liste doit grossir entre deux appels espacés d'une minute.
     * Affiche aussi le nombre de mondes chargés — un compte qui grimpe trahit
     * des mondes-radeau jamais déchargés.
     */
    private static int dumpEntities(net.minecraft.server.command.ServerCommandSource src) {
        int worlds = 0;
        int grand = 0;
        for (net.minecraft.server.world.ServerWorld w : src.getServer().getWorlds()) {
            worlds++;
            Map<String, Integer> byType = new java.util.HashMap<>();
            int total = 0;
            for (net.minecraft.entity.Entity e : w.iterateEntities()) {
                total++;
                byType.merge(net.minecraft.registry.Registries.ENTITY_TYPE
                        .getId(e.getType()).toString(), 1, Integer::sum);
            }
            grand += total;
            if (total == 0) continue;
            final String head = "§b" + w.getRegistryKey().getValue() + " §7— §f" + total + " entités";
            src.sendFeedback(() -> Text.literal(head), false);
            byType.entrySet().stream()
                    .sorted((a, b) -> Integer.compare(b.getValue(), a.getValue()))
                    .limit(12)
                    .forEach(e -> {
                        // on met en avant ce qui vient du mod : c'est ce qui s'accumule
                        String col = e.getKey().startsWith("harbor:") ? "§e" : "§8";
                        src.sendFeedback(() -> Text.literal(
                                String.format("  %s%-34s §f%4d", col, e.getKey(), e.getValue())), false);
                    });
        }
        final int nw = worlds, ng = grand;
        src.sendFeedback(() -> Text.literal(
                "§fTOTAL : §a" + ng + " entités §7sur §a" + nw + " mondes chargés"), false);
        return 1;
    }

    public static void init() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(net.minecraft.server.command.CommandManager.literal("harbor")
                        .then(net.minecraft.server.command.CommandManager.literal("entities")
                                .executes(ctx -> dumpEntities(ctx.getSource())))
                        .then(net.minecraft.server.command.CommandManager.literal("perf")
                                .then(net.minecraft.server.command.CommandManager.literal("reset")
                                        .executes(ctx -> {
                                            reset();
                                            ctx.getSource().sendFeedback(() ->
                                                    Text.literal("§b⚓ Harbor perf §7— compteurs remis à zéro"), false);
                                            return 1;
                                        }))
                                .executes(ctx -> {
                                    ctx.getSource().sendFeedback(() ->
                                            Text.literal("§b⚓ Harbor perf §7(budget tick : 50 000 µs)"), false);

                                    // Copie triée par coût moyen décroissant : le pire en haut.
                                    var rows = new ArrayList<Map.Entry<String, Stat>>(STATS.entrySet());
                                    rows.removeIf(e -> e.getValue().n == 0);
                                    rows.sort((a, b) -> Long.compare(
                                            b.getValue().total / b.getValue().n,
                                            a.getValue().total / a.getValue().n));

                                    long grand = 0;
                                    long grandMax = 0;
                                    for (var e : rows) {
                                        Stat s = e.getValue();
                                        long avg = s.total / s.n / 1000;
                                        grand += avg;
                                        grandMax += s.max / 1000;
                                        // > 1000 µs de moyenne = 2 % du tick à lui seul : on le passe en rouge.
                                        String colAvg = avg >= 1000 ? "§c" : avg >= 200 ? "§e" : "§a";
                                        final String line = String.format("§f%-16s %savg %5d µs §7/ tick   §6max %6d µs",
                                                e.getKey(), colAvg, avg, s.max / 1000);
                                        ctx.getSource().sendFeedback(() -> Text.literal(line), false);
                                    }
                                    final long g = grand;
                                    final long gm = grandMax;
                                    final int n = rows.size();
                                    ctx.getSource().sendFeedback(() -> Text.literal(
                                            "§fTOTAL Harbor : §a" + g + " µs §7= " + String.format("%.2f", g / 500.0)
                                                    + " % du tick §8(" + n + " systèmes, somme des max " + gm + " µs)"), false);
                                    return 1;
                                }))));
    }
}
