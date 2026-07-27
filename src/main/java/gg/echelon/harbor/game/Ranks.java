package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.entity.attribute.EntityAttributeModifier;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.WorldSavePath;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import gg.echelon.harbor.util.SafeIO;

/**
 * RANGS PIRATES — plus tu navigues, plus tu montes : Moussaillon → Matelot →
 * Quartier-Maître → Canonnier → Second → Capitaine → Corsaire → Légende des
 * Mers. Débloqués au temps de jeu. Bonus : +1 ❤ tous les 2 rangs et +5 % sur
 * les ventes HarborOS par rang. /rang pour voir sa progression.
 */
public final class Ranks {

    public record Rank(String name, String icon, int color, long hours) {}

    public static final Rank[] RANKS = {
            new Rank("Moussaillon", "•", 0x9AB0A4, 0),
            new Rank("Matelot", "⚓", 0x7CC8A0, 1),
            new Rank("Quartier-Maître", "☸", 0x54C8E6, 3),
            new Rank("Canonnier", "⚔", 0xE6A054, 6),
            new Rank("Second", "✦", 0xC88AFF, 12),
            new Rank("Capitaine", "★", 0xFFD060, 24),
            new Rank("Corsaire", "☠", 0xFF7A5A, 48),
            new Rank("Légende des Mers", "♛", 0x7CFFE8, 96),
    };

    private static final Map<UUID, Long> PLAYED = new HashMap<>();     // ticks joués
    /** ACCOMPLISSEMENTS (Phase 5) : crédit en « ticks-équivalents » qui accélère le
     *  rang au même titre que le temps de jeu (ventes de cargo, world-events,
     *  recherche). Persisté à part → NON destructif pour l'ancien fichier de rangs. */
    private static final Map<UUID, Long> ACH = new HashMap<>();
    private static final Map<UUID, Integer> LAST_RANK = new HashMap<>();
    private static final Identifier HP_ID = Identifier.of("harbor", "rank_hp");
    private static MinecraftServer server;

    // barème d'accomplissements, en ticks (72000 ticks = 1 h de progression)
    public static final long ACH_RESEARCH = 18000L;     // débloquer un nœud de recherche (0,25 h)
    public static final long ACH_CARGO = 3600L;         // vendre un cargo au comptoir (0,05 h)
    public static final long ACH_WORLD_EVENT = 36000L;  // boucler un world-event (0,5 h)

    private Ranks() {}

    public static int rankIdx(UUID id) {
        long hours = (PLAYED.getOrDefault(id, 0L) + ACH.getOrDefault(id, 0L)) / 72000L;
        int idx = 0;
        for (int i = 0; i < RANKS.length; i++) if (hours >= RANKS[i].hours()) idx = i;
        return idx;
    }

    /** crédite un ACCOMPLISSEMENT : accélère le rang (Phase 5). Le tick d'annonce
     *  du rang détecte la montée automatiquement. */
    public static void addAchievement(net.minecraft.server.network.ServerPlayerEntity pl, long ticks) {
        if (pl == null || ticks <= 0) return;
        ACH.merge(pl.getUuid(), ticks, Long::sum);
        // PERF : saveAch() réécrivait tout harbor_ranks_ach.json à chaque crédit,
        // y compris dans les boucles de récompense de WorldEvents/Cargo/Research.
        // Le fichier voisin harbor_ranks.json était DÉJÀ throttlé (% 6000) : on
        // aligne simplement les deux sur le même gate.
        dirtyAch = true;
    }

    /** un accomplissement attend d'être écrit (flush sur le gate du tick). */
    private static boolean dirtyAch;

    public static Rank rank(UUID id) { return RANKS[rankIdx(id)]; }

    /** multiplicateur de vente HarborOS. */
    public static float sellBonus(UUID id) { return 1f + 0.05f * rankIdx(id); }

    public static void init() {
        net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry.playS2C().register(
                gg.echelon.harbor.network.RankDataPayload.ID, gg.echelon.harbor.network.RankDataPayload.CODEC);
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); loadAch(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> { save(); saveAch(); });

        Perf.tick("rangs", srv -> {
            if (srv.getOverworld().getTime() % 20 != 0) return;
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                PLAYED.merge(pl.getUuid(), 20L, Long::sum);
                int idx = rankIdx(pl.getUuid());
                int last = LAST_RANK.getOrDefault(pl.getUuid(), -1);
                if (idx != last) {
                    LAST_RANK.put(pl.getUuid(), idx);
                    applyBonuses(pl, idx);
                    if (last >= 0 && idx > last) {
                        Rank r = RANKS[idx];
                        srv.getPlayerManager().broadcast(Text.literal("§6🏴 "
                                + pl.getGameProfile().getName() + " §fpasse §e" + r.name().toUpperCase() + " §f!"), false);
                        pl.getWorld().playSound(null, pl.getBlockPos(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE,
                                SoundCategory.PLAYERS, 0.9f, 1.2f);
                    }
                }
            }
            if (srv.getOverworld().getTime() % 6000 == 0) {
                save();
                if (dirtyAch) { saveAch(); dirtyAch = false; }
            }
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(net.minecraft.server.command.CommandManager.literal("rang")
                        .executes(ctx -> {
                            ServerPlayerEntity pl = ctx.getSource().getPlayer();
                            if (pl == null) return 0;
                            net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(pl,
                                    new gg.echelon.harbor.network.RankDataPayload(
                                            PLAYED.getOrDefault(pl.getUuid(), 0L)));
                            return 1;
                        })));
    }

    private static void applyBonuses(ServerPlayerEntity pl, int idx) {
        var hp = pl.getAttributeInstance(EntityAttributes.GENERIC_MAX_HEALTH);
        if (hp != null) {
            hp.removeModifier(HP_ID);
            int bonus = (idx / 2) * 2;   // +1 ❤ (2 PV) tous les 2 rangs
            if (bonus > 0) {
                hp.addPersistentModifier(new EntityAttributeModifier(HP_ID, bonus,
                        EntityAttributeModifier.Operation.ADD_VALUE));
            }
        }
    }

    // ── persistance ───────────────────────────────────────────────────
    private static Path file() { return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_ranks.json"); }

    private static void save() {
        if (server == null) return;
        try {
            JsonObject root = new JsonObject();
            for (var e : PLAYED.entrySet()) root.addProperty(e.getKey().toString(), e.getValue());
            SafeIO.writeString(file(), root.toString());
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde rangs impossible", e);
        }
    }

    private static void load() {
        PLAYED.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (String k : root.keySet()) PLAYED.put(UUID.fromString(k), root.get(k).getAsLong());
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement rangs impossible", e);
        }
    }

    // ── accomplissements (fichier séparé, non destructif) ───────────────
    private static Path achFile() { return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_ranks_ach.json"); }

    private static void saveAch() {
        if (server == null) return;
        try {
            JsonObject root = new JsonObject();
            for (var e : ACH.entrySet()) if (e.getValue() > 0) root.addProperty(e.getKey().toString(), e.getValue());
            SafeIO.writeString(achFile(), root.toString());
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde accomplissements impossible", e);
        }
    }

    private static void loadAch() {
        ACH.clear();
        try {
            Path f = achFile();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (String k : root.keySet()) ACH.put(UUID.fromString(k), root.get(k).getAsLong());
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement accomplissements impossible", e);
        }
    }
}
