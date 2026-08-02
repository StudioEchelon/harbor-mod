package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.util.SafeIO;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.block.Block;
import net.minecraft.registry.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * TOOLTIP À LA PREMIÈRE POSE — généralisation du pattern
 * {@link AquaFarmGuide} à TOUS les blocs à mécanique du mod.
 *
 * <p>Le problème : la moitié des systèmes du mod (labo, runes, reliques, tour
 * de combat, phares, grue…) n'expliquaient jamais rien. Le joueur posait le
 * bloc et devait deviner. Ici, la PREMIÈRE fois — et une seule fois à vie —
 * qu'il pose un bloc du registre, il reçoit un toast court près de la hotbar
 * plus une ligne concrète dans le fil d'infos : ce que ça fait, comment on
 * s'en sert.</p>
 *
 * <h3>Contrat</h3>
 * <ul>
 *   <li>Un BIT par bloc, par joueur — l'index du bit est la POSITION dans
 *       {@link #IDS}. Ne JAMAIS réordonner ce tableau : les bits déjà
 *       persistés se décaleraient et les joueurs reverraient de vieux
 *       tooltips. On n'ajoute qu'À LA FIN (64 places, {@code long}).</li>
 *   <li>Les blocs sont résolus par IDENTIFIANT au premier usage, pas par champ
 *       statique : ça évite tout ordre d'initialisation entre les ~15 classes
 *       d'enregistrement.</li>
 *   <li>Les 4 bacs de culture flottants restent gérés par {@link AquaFarmGuide}
 *       (son propre one-shot) — ils ne sont PAS dans {@link #IDS}, sinon le
 *       joueur recevrait deux toasts pour la même pose.</li>
 * </ul>
 *
 * <p>Persistance : JSON {@code harbor_block_guide.json} dans le dossier du
 * monde, écrit par {@link SafeIO} (même approche qu'{@link AquaFarmGuide}).</p>
 *
 * <p>Câblage : {@code Harbor.onInitialize → BlockGuide.init()} et
 * {@code BlockItemPlaceMixin} (le seul point qui voit à la fois le poseur, le
 * bloc et la réussite de la pose).</p>
 */
public final class BlockGuide {

    /**
     * L'ORDRE EST LE FORMAT DE SAUVEGARDE (index = numéro de bit).
     * Ajouter uniquement à la fin. Clés de lang associées :
     * {@code toast.harbor.guide.<id>} et {@code harbor.guide.<id>}.
     */
    private static final String[] IDS = {
            // ── systèmes « muets » : la raison d'être de ce fichier ──────
            "lab",              // 0
            "rune_table",       // 1
            "relic_forge",      // 2
            "tower_gate",       // 3
            "lighthouse",       // 4
            "dark_beacon",      // 5
            "hatchery",         // 6
            "crane",            // 7
            "growth_totem",     // 8
            "scarecrow",        // 9
            "lucky_block",      // 10
            // ── les machines à interface ────────────────────────────────
            "grill",            // 11
            "sieve",            // 12
            "crucible",         // 13
            "wood_crucible",    // 14
            "compost_barrel",   // 15
            "rain_collector",   // 16
            "purifier",         // 17
            "collector",        // 18
            "fishing_net",      // 19
            "alembic",          // 20
            "vivier",           // 21
            "drill",            // 22
            "crusher",          // 23
            "sawmill",          // 24
    };

    /** icône du toast — glyphes déjà présents dans la police Harbor. */
    private static final String[] ICONS = {
            "❖", "✨", "◆", "⚑", "☀", "☁", "💧", "🪝", "🌾", "🕊", "🎁",
            "🍖", "🔧", "🔧", "💧", "🌾", "💧", "💧", "📦", "🪝", "✨", "🍖",
            "🔧", "🔧", "🔧",
    };

    /** liseré du toast / du fil d'infos. */
    private static final int[] ACCENTS = {
            Notices.LILAC, Notices.LILAC, Notices.GOLD, Notices.RED, Notices.GOLD,
            Notices.LILAC, Notices.TEAL, Notices.TEAL, Notices.GREEN, Notices.GREEN,
            Notices.GOLD,
            Notices.GOLD, Notices.TEAL, Notices.GOLD, Notices.TEAL, Notices.GREEN,
            Notices.TEAL, Notices.TEAL, Notices.TEAL, Notices.TEAL, Notices.LILAC,
            Notices.GREEN, Notices.GOLD, Notices.GOLD, Notices.GOLD,
    };

    /** bloc → index de bit, résolu une fois (les registres sont figés). */
    private static Map<Block, Integer> index;

    private static final Map<UUID, Long> FLAGS = new HashMap<>();
    private static MinecraftServer server;

    private BlockGuide() {}

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(srv -> { server = srv; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(srv -> save());
    }

    /**
     * Appelé par {@code BlockItemPlaceMixin} après une pose RÉUSSIE.
     * Silencieux si le bloc n'est pas au registre, si le joueur l'a déjà posé
     * une fois, ou si le bloc n'est déjà plus là (une règle de pose l'a cassé —
     * cf. {@code LabBlock.onPlaced} hors de son propre raft).
     */
    public static void onPlaced(ServerPlayerEntity pl, World world, BlockPos pos, Block block) {
        if (pl == null || block == null || world == null || world.isClient) return;
        if (Bots.isBot(pl.getUuid())) return;
        Integer bit = map().get(block);
        if (bit == null) return;
        if (world.getBlockState(pos).getBlock() != block) return;   // pose annulée
        if (has(pl, bit)) return;
        set(pl, bit);

        String id = IDS[bit];
        Notices.toast(pl, ICONS[bit], "toast.harbor.guide." + id, ACCENTS[bit]);
        Notify.info(pl, Text.literal(ICONS[bit] + " ").setStyle(Chat.style(ACCENTS[bit]))
                        .append(Text.translatable("harbor.guide." + id)
                                .setStyle(Chat.style(0xE8F5EC))),
                ACCENTS[bit]);
    }

    // ── registre bloc → bit ───────────────────────────────────────────

    private static Map<Block, Integer> map() {
        Map<Block, Integer> m = index;
        if (m != null) return m;
        m = new HashMap<>(IDS.length * 2);
        for (int i = 0; i < IDS.length; i++) {
            Block b = Registries.BLOCK.get(Identifier.of(Harbor.MOD_ID, IDS[i]));
            // get() renvoie AIR pour un id inconnu : on ne mappe jamais l'air,
            // sinon poser n'importe quoi déclencherait un tooltip.
            if (b != net.minecraft.block.Blocks.AIR) m.put(b, i);
        }
        index = m;
        return m;
    }

    // ── bits par joueur ───────────────────────────────────────────────

    private static boolean has(ServerPlayerEntity pl, int bit) {
        return (FLAGS.getOrDefault(pl.getUuid(), 0L) & (1L << bit)) != 0L;
    }

    private static void set(ServerPlayerEntity pl, int bit) {
        FLAGS.merge(pl.getUuid(), 1L << bit, (a, b) -> a | b);
        save();   // one-shots rarissimes : sauvegarde immédiate, coût nul
    }

    // ── persistance JSON (pattern AquaFarmGuide / Logbook) ────────────

    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_block_guide.json");
    }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        for (var en : FLAGS.entrySet()) root.addProperty(en.getKey().toString(), en.getValue());
        try {
            SafeIO.writeString(file(), root.toString());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Sauvegarde guide des blocs impossible", ex);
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
                FLAGS.put(UUID.fromString(en.getKey()), en.getValue().getAsLong());
            }
        } catch (Exception ex) {
            Harbor.LOGGER.error("Chargement guide des blocs impossible", ex);
        }
    }
}
