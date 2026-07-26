package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import gg.echelon.harbor.Harbor;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.HoverEvent;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

/**
 * GRAND DÉPART — le PRESTIGE de la PHASE 5, la vraie raison de « recommencer en
 * mieux ». Un rituel VOLONTAIRE (bloc « Grand Départ » au comptoir, ou
 * {@code /granddepart}) à DOUBLE CONFIRMATION stricte : le joueur qui a poussé
 * son {@link Research arbre de recherche} et sa {@link Reputation} relance sa
 * PROGRESSION (recherche + coque + réputation + cartes de voyage) tout en gardant
 * des BONUS PERMANENTS qui s'empilent par ÉTOILE de prestige.
 *
 * <p>GARDES-FOUS ANTI-WIPE : jamais accidentel (deux clics + jeton anti-mismatch,
 * expiration 60 s), et on NE TOUCHE NI au radeau-maison, NI aux items, NI au
 * CoinZ — c'est la PROGRESSION qui repart, pas le monde. Chaque prestige crédite
 * le classement {@link Echelonium} (prestige = points). North-star exposé à
 * l'écran de recherche via {@link #eligible}.
 */
public final class Prestige {

    // ── conditions d'accès (north-star) ─────────────────────────────────
    /** nœuds de recherche à débloquer (toutes branches) avant de pouvoir prestige. */
    public static final int NEED_NODES = 12;
    /** meilleur palier de réputation requis. */
    public static final int NEED_REP = 2;
    /** points de classement Echelonium gagnés par prestige. */
    private static final int ECHELONIUM_PER_STAR = 100;
    /** validité du jeton de rituel (ms). */
    private static final long TOKEN_TTL_MS = 60_000L;

    private static final Map<UUID, Integer> STARS = new HashMap<>();
    private static final Map<UUID, long[]> PENDING = new HashMap<>();   // {token, step, expiresAt}
    private static MinecraftServer server;
    private static final java.util.Random RNG = new java.util.Random();

    private Prestige() {}

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            dispatcher.register(literal("granddepart")
                    .executes(ctx -> { beginRitual(ctx.getSource().getPlayer()); return 1; })
                    .then(literal("confirm").then(argument("token", IntegerArgumentType.integer())
                            .executes(ctx -> { confirm(ctx.getSource().getPlayer(),
                                    IntegerArgumentType.getInteger(ctx, "token")); return 1; })))
                    .then(literal("execute").then(argument("token", IntegerArgumentType.integer())
                            .executes(ctx -> { execute(ctx.getSource().getPlayer(),
                                    IntegerArgumentType.getInteger(ctx, "token")); return 1; }))));
            dispatcher.register(literal("prestige")
                    .executes(ctx -> { status(ctx.getSource().getPlayer()); return 1; }));
        });
    }

    // ── état / bonus permanents ─────────────────────────────────────────
    public static int stars(UUID id) { return id == null ? 0 : STARS.getOrDefault(id, 0); }

    /** +cargos de départ (empilé dans {@link HullTiers#cargoCapacity}). */
    public static int cargoBonus(UUID id) { return stars(id); }
    /** +3 % de voile par étoile (empilé dans {@link HullTiers#sailFactor}). */
    public static double sailMult(UUID id) { return 1.0 + 0.03 * stars(id); }
    /** +5 % de production de ranch par étoile. */
    public static double productionMult(UUID id) { return 1.0 + 0.05 * stars(id); }
    /** +4 % de vente par étoile (empilé dans les ventes). */
    public static float sellBonus(UUID id) { return 1f + 0.04f * stars(id); }

    /** classement décroissant (name, étoiles) — agrégé par {@link Leaderboards}. */
    public static java.util.List<Object[]> topList(int limit) {
        java.util.List<Map.Entry<UUID, Integer>> sorted = new java.util.ArrayList<>(STARS.entrySet());
        sorted.sort((a, b) -> b.getValue() - a.getValue());
        java.util.List<Object[]> out = new java.util.ArrayList<>();
        for (int i = 0; i < Math.min(limit, sorted.size()); i++) {
            if (sorted.get(i).getValue() <= 0) break;
            out.add(new Object[]{CoinZ.nameOf(sorted.get(i).getKey()), sorted.get(i).getValue()});
        }
        return out;
    }

    /** le joueur peut-il lancer le Grand Départ ? (north-star recherche). */
    public static boolean eligible(ServerPlayerEntity pl) {
        return pl != null
                && Research.totalUnlocked(pl.getUuid()) >= NEED_NODES
                && Reputation.bestTier(pl.getUuid()) >= NEED_REP;
    }

    // ── rituel (double confirmation + jeton) ────────────────────────────
    public static void beginRitual(ServerPlayerEntity pl) {
        if (pl == null) return;
        if (!eligible(pl)) {
            pl.sendMessage(Text.translatable("harbor.prestige.not_ready",
                    Research.totalUnlocked(pl.getUuid()), NEED_NODES, NEED_REP).setStyle(Chat.style(0xE0645A)), false);
            pl.getServerWorld().playSound(null, pl.getBlockPos(),
                    SoundEvents.BLOCK_NOTE_BLOCK_BASS.value(), SoundCategory.PLAYERS, 0.7f, 0.7f);
            return;
        }
        int token = 1000 + RNG.nextInt(9000);
        PENDING.put(pl.getUuid(), new long[]{token, 1, System.currentTimeMillis() + TOKEN_TTL_MS});

        pl.sendMessage(Text.translatable("harbor.prestige.warn1").setStyle(Chat.style(0xF2B33D)), false);
        pl.sendMessage(Text.translatable("harbor.prestige.warn2", stars(pl.getUuid()) + 1).setStyle(Chat.style(0x9AB0C8)), false);
        MutableText btn = Text.literal("  ▸ ").setStyle(Chat.style(0x445E66))
                .append(Text.translatable("harbor.prestige.confirm_btn").setStyle(Chat.style(0xE0645A)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/granddepart confirm " + token))
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                Text.translatable("harbor.prestige.confirm_hover")))));
        pl.sendMessage(btn, false);
    }

    private static void confirm(ServerPlayerEntity pl, int token) {
        if (pl == null) return;
        long[] p = PENDING.get(pl.getUuid());
        if (p == null || p[1] != 1 || p[0] != token || System.currentTimeMillis() > p[2]) {
            expire(pl); return;
        }
        if (!eligible(pl)) { expire(pl); return; }
        int token2 = 1000 + RNG.nextInt(9000);
        PENDING.put(pl.getUuid(), new long[]{token2, 2, System.currentTimeMillis() + TOKEN_TTL_MS});
        pl.sendMessage(Text.translatable("harbor.prestige.warn3").setStyle(Chat.style(0xE0645A)), false);
        MutableText btn = Text.literal("  ▸ ").setStyle(Chat.style(0x445E66))
                .append(Text.translatable("harbor.prestige.execute_btn").setStyle(Chat.style(0xD64538)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/granddepart execute " + token2))
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                Text.translatable("harbor.prestige.execute_hover")))));
        pl.sendMessage(btn, false);
    }

    private static void execute(ServerPlayerEntity pl, int token) {
        if (pl == null) return;
        long[] p = PENDING.get(pl.getUuid());
        if (p == null || p[1] != 2 || p[0] != token || System.currentTimeMillis() > p[2]) {
            expire(pl); return;
        }
        if (!eligible(pl)) { expire(pl); return; }
        PENDING.remove(pl.getUuid());
        doPrestige(pl);
    }

    private static void expire(ServerPlayerEntity pl) {
        PENDING.remove(pl.getUuid());
        pl.sendMessage(Text.translatable("harbor.prestige.expired").setStyle(Chat.style(0x9AB0C8)), false);
    }

    /** LE RESET : progression seulement (recherche/coque/réputation/voyages).
     *  On ne touche NI aux items, NI au CoinZ, NI au monde/radeau. */
    private static void doPrestige(ServerPlayerEntity pl) {
        UUID id = pl.getUuid();
        int newStars = stars(id) + 1;
        STARS.put(id, newStars);
        save();

        // reset de la PROGRESSION (chaque système garde son autorité)
        Research.resetProgress(id);
        HullTiers.reset(id);
        Reputation.reset(id);
        Voyages.resetProgress(id);

        // prestige = points au classement Echelonium
        Echelonium.addPoints(id, pl.getGameProfile().getName(), ECHELONIUM_PER_STAR);

        // cérémonie serveur
        server.getPlayerManager().broadcast(Text.translatable("harbor.prestige.broadcast",
                pl.getGameProfile().getName(), newStars).setStyle(Chat.style(0xFFD060)), false);
        pl.sendMessage(Text.translatable("harbor.prestige.done", newStars).setStyle(Chat.style(0x5AE68C)), false);
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.PLAYERS, 1f, 0.8f);
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.ENTITY_PLAYER_LEVELUP, SoundCategory.PLAYERS, 1f, 0.6f);
        pl.getServerWorld().spawnParticles(net.minecraft.particle.ParticleTypes.TOTEM_OF_UNDYING,
                pl.getX(), pl.getY() + 1, pl.getZ(), 80, 0.6, 1.0, 0.6, 0.4);
    }

    // ── /prestige : la fiche (north-star + bonus permanents) ────────────
    private static void status(ServerPlayerEntity pl) {
        if (pl == null) return;
        int s = stars(pl.getUuid());
        pl.sendMessage(Text.translatable("harbor.prestige.title", stars(pl.getUuid())).setStyle(Chat.style(0xFFD060)), false);
        if (s > 0) {
            pl.sendMessage(Text.translatable("harbor.prestige.bonus",
                    cargoBonus(pl.getUuid()),
                    String.format("%.0f", (sailMult(pl.getUuid()) - 1) * 100),
                    String.format("%.0f", (productionMult(pl.getUuid()) - 1) * 100),
                    String.format("%.0f", (sellBonus(pl.getUuid()) - 1) * 100)).setStyle(Chat.style(0x9BE8A7)), false);
        }
        if (eligible(pl)) {
            pl.sendMessage(Text.translatable("harbor.prestige.ready").setStyle(Chat.style(0x5AE68C)), false);
        } else {
            pl.sendMessage(Text.translatable("harbor.prestige.progress",
                    Research.totalUnlocked(pl.getUuid()), NEED_NODES,
                    Reputation.bestTier(pl.getUuid()), NEED_REP).setStyle(Chat.style(0x9AB0C8)), false);
        }
    }

    // ── persistance ─────────────────────────────────────────────────────
    private static Path file() { return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_prestige.json"); }

    private static void save() {
        if (server == null) return;
        try {
            JsonObject root = new JsonObject();
            for (var e : STARS.entrySet()) if (e.getValue() > 0) root.addProperty(e.getKey().toString(), e.getValue());
            Files.writeString(file(), root.toString(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde prestige impossible", e);
        }
    }

    private static void load() {
        STARS.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (String k : root.keySet()) STARS.put(UUID.fromString(k), root.get(k).getAsInt());
            Harbor.LOGGER.info("Harbor — prestige : {} joueur(s).", STARS.size());
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement prestige impossible", e);
        }
    }
}
