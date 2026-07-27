package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.block.SeaPlanterBlock;
import gg.echelon.harbor.util.SafeIO;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * ONBOARDING DES FERMES AQUATIQUES — deux nudges ONE-SHOT par joueur,
 * persistés dans le dossier du monde (pattern JSON + {@link SafeIO}, comme
 * {@link Logbook}) :
 * <ul>
 *   <li><b>Premières graines</b> : dès qu'un joueur d'un monde-radeau porte
 *       des graines/boutures plantables, une ligne discrète + toast lui
 *       apprend que ça pousse sur un Potager marin (craft + wiki H) ;</li>
 *   <li><b>Première pose</b> d'un bac de culture (potager, verger, canne,
 *       algues) : toast de confirmation, une seule fois, à vie.</li>
 * </ul>
 * Aucun spam : chaque bit ne se déclenche qu'une fois, sauvegarde immédiate.
 */
public final class AquaFarmGuide {

    private static final int F_SEEDS = 1;    // nudge « tes graines poussent en mer »
    private static final int F_PLACED = 2;   // premier bac posé

    private static final Map<UUID, Integer> FLAGS = new HashMap<>();
    private static MinecraftServer server;

    private AquaFarmGuide() {}

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(srv -> { server = srv; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(srv -> save());
        Perf.tick("aquafarm-guide", srv -> {
            if (srv.getTicks() % 100 != 0) return;   // scan léger toutes les 5 s
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                if (Bots.isBot(pl.getUuid()) || has(pl, F_SEEDS)) continue;
                if (!isRaftWorld(pl)) continue;
                if (!carriesSeeds(pl)) continue;
                set(pl, F_SEEDS);
                Notices.toast(pl, "🌱", "toast.harbor.aquafarm.seeds", Notices.GOLD);
                pl.sendMessage(Text.literal("🌱 ").setStyle(Chat.style(0x9BE8A7))
                        .append(Text.literal("Tes graines poussent en pleine mer sur un ")
                                .setStyle(Chat.style(0xE8F5EC)))
                        .append(Text.literal("Potager marin").setStyle(Chat.style(0x5AE68C)))
                        .append(Text.literal(" — craft : 7 planches + 1 terre.")
                                .setStyle(Chat.style(0xE8F5EC)))
                        .append(Text.literal("  ▸ recettes, touche H").setStyle(Chat.style(0x8FD8FF))), false);
            }
        });
    }

    /** appelé par les blocs de culture flottants à la POSE (one-shot à vie). */
    public static void onAquaPlaced(ServerPlayerEntity pl) {
        if (has(pl, F_PLACED)) return;
        set(pl, F_PLACED);
        Notices.toast(pl, "🌾", "toast.harbor.aquafarm.placed", Notices.GOLD);
        pl.sendMessage(Text.literal("🌾 ").setStyle(Chat.style(0x9BE8A7))
                .append(Text.literal("Clic droit avec une graine pour planter — ")
                        .setStyle(Chat.style(0xE8F5EC)))
                .append(Text.literal("récolte au clic droit, replante toute seule.")
                        .setStyle(Chat.style(0x5AE68C))), false);
    }

    /** le joueur porte-t-il une graine/bouture plantable dans un bac ? */
    private static boolean carriesSeeds(ServerPlayerEntity pl) {
        for (ItemStack st : pl.getInventory().main) {
            if (st.isEmpty()) continue;
            var it = st.getItem();
            if (SeaPlanterBlock.plantable(it)
                    || it == Items.OAK_SAPLING || it == Items.BIRCH_SAPLING
                    || it == Items.CHERRY_SAPLING || it == Items.SWEET_BERRIES
                    || it == Items.SUGAR_CANE || it == Items.BAMBOO || it == Items.KELP) {
                return true;
            }
        }
        return false;
    }

    private static boolean isRaftWorld(ServerPlayerEntity pl) {
        var id = pl.getServerWorld().getRegistryKey().getValue();
        return id.getNamespace().equals("harbor") && id.getPath().startsWith("raft/");
    }

    private static boolean has(ServerPlayerEntity pl, int bit) {
        return (FLAGS.getOrDefault(pl.getUuid(), 0) & bit) != 0;
    }

    private static void set(ServerPlayerEntity pl, int bit) {
        FLAGS.merge(pl.getUuid(), bit, (a, b) -> a | b);
        save();   // one-shots rarissimes : sauvegarde immédiate, coût nul
    }

    // ── persistance JSON dans le dossier du monde (pattern Logbook) ────
    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_aquafarm_guide.json");
    }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        for (var en : FLAGS.entrySet()) root.addProperty(en.getKey().toString(), en.getValue());
        try {
            SafeIO.writeString(file(), root.toString());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Sauvegarde guide fermes aquatiques impossible", ex);
        }
    }

    private static void load() {
        FLAGS.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            for (var en : root.entrySet()) {
                FLAGS.put(UUID.fromString(en.getKey()), en.getValue().getAsInt());
            }
        } catch (Exception ex) {
            Harbor.LOGGER.error("Chargement guide fermes aquatiques impossible", ex);
        }
    }
}
