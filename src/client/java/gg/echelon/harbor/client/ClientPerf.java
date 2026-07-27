package gg.echelon.harbor.client;

import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Pendant CLIENT de {@link gg.echelon.harbor.game.Perf}.
 *
 * <p>Le profilage serveur ({@code /harbor perf}) ne voit QUE le MSPT. Or le lag
 * ressenti en jeu peut tout aussi bien être du coût par <b>frame</b> : le mod
 * enregistre 23 rendus monde, 18 couches de HUD et 16 handlers de tick client,
 * qui n'étaient jusqu'ici mesurés par rien du tout.</p>
 *
 * <p>Volontairement séparé de {@code Perf} : en solo le serveur intégré tourne
 * sur son propre thread, partager la même map serait une corruption assurée.</p>
 *
 * <p>Lecture : {@code /harborperf} (commande CLIENT, marche aussi en multi).
 * Les lignes {@code frame} sont un coût par image — à 60 fps le budget total
 * est de 16 666 µs, donc tout ce qui dépasse ~1 000 µs par frame coûte
 * visiblement des images. Les lignes {@code tick} sont par tick client (20 Hz).</p>
 */
public final class ClientPerf {

    private static final class Stat { long total; long max; int n; String unit; }

    private static final Map<String, Stat> STATS = new LinkedHashMap<>();
    /** fenêtre plus large que côté serveur : on échantillonne des frames, pas des ticks. */
    private static final int WINDOW = 400;

    private ClientPerf() {}

    public static void time(String name, String unit, Runnable r) {
        long t0 = System.nanoTime();
        r.run();
        long dt = System.nanoTime() - t0;
        Stat s = STATS.computeIfAbsent(name, k -> new Stat());
        s.unit = unit;
        s.total += dt;
        s.max = Math.max(s.max, dt);
        if (++s.n >= WINDOW) { s.total = dt; s.max = dt; s.n = 1; }
    }

    public static void time(String name, Runnable r) { time(name, "frame", r); }

    // ── enregistreurs instrumentés : mêmes call sites, mesure en plus ────────

    /** rendu monde après les entités. */
    public static void world(String name, Consumer<WorldRenderContext> h) {
        WorldRenderEvents.AFTER_ENTITIES.register(c -> time(name, "frame", () -> h.accept(c)));
    }

    /** rendu monde après le translucide (océan, lumières colorées…). */
    public static void translucent(String name, Consumer<WorldRenderContext> h) {
        WorldRenderEvents.AFTER_TRANSLUCENT.register(c -> time(name, "frame", () -> h.accept(c)));
    }

    /** couche de HUD 2D. */
    public static void hud(String name, BiConsumer<DrawContext, RenderTickCounter> h) {
        HudRenderCallback.EVENT.register((ctx, tick) -> time(name, "frame", () -> h.accept(ctx, tick)));
    }

    /** tick client (20 Hz). */
    public static void tick(String name, Consumer<MinecraftClient> h) {
        ClientTickEvents.END_CLIENT_TICK.register(c -> time(name, "tick", () -> h.accept(c)));
    }

    private static void reset() { STATS.clear(); }

    public static void init() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) ->
                dispatcher.register(ClientCommandManager.literal("harborperf")
                        .then(ClientCommandManager.literal("reset")
                                .executes(ctx -> {
                                    reset();
                                    ctx.getSource().sendFeedback(
                                            Text.literal("§b⚓ Harbor perf client §7— compteurs remis à zéro"));
                                    return 1;
                                }))
                        .executes(ctx -> {
                            int fps = MinecraftClient.getInstance().getCurrentFps();
                            long budget = fps > 0 ? 1_000_000L / fps : 16666L;
                            ctx.getSource().sendFeedback(Text.literal(
                                    "§b⚓ Harbor perf CLIENT §7— " + fps + " fps, budget frame ≈ " + budget + " µs"));

                            var rows = new ArrayList<Map.Entry<String, Stat>>(STATS.entrySet());
                            rows.removeIf(e -> e.getValue().n == 0);
                            rows.sort((a, b) -> Long.compare(
                                    b.getValue().total / b.getValue().n,
                                    a.getValue().total / a.getValue().n));

                            long grandFrame = 0;
                            for (var e : rows) {
                                Stat s = e.getValue();
                                long avg = s.total / s.n / 1000;
                                if ("frame".equals(s.unit)) grandFrame += avg;
                                // seuils pensés pour une frame de 16 ms : 1 000 µs = 6 % d'une image
                                String col = avg >= 1000 ? "§c" : avg >= 200 ? "§e" : "§a";
                                ctx.getSource().sendFeedback(Text.literal(String.format(
                                        "§f%-18s %savg %5d µs §7/ %-5s §6max %6d µs",
                                        e.getKey(), col, avg, s.unit, s.max / 1000)));
                            }
                            ctx.getSource().sendFeedback(Text.literal(
                                    "§fTOTAL rendu Harbor : §a" + grandFrame + " µs §7/ frame = "
                                            + String.format("%.1f", grandFrame * 100.0 / budget) + " % du budget image"));
                            return 1;
                        })));
    }
}
