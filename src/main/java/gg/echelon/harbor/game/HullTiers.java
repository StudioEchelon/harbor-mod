package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.network.HullActionPayload;
import gg.echelon.harbor.network.HullDataPayload;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.literal;

/**
 * PALIERS DE COQUE — PHASE 3, la progression durable du cargo. PAS de coque
 * physiquement modulaire (trop risqué en mer) : on persiste un NIVEAU par joueur
 * qui améliore des STATS. Calqué sur {@link gg.echelon.harbor.block.OffshoreRigBlockEntity}
 * (tableaux {@code UPGRADE_COST} + niveau borné) et acheté en {@link CoinZ}.
 *
 * <p>Stats RÉELLEMENT appliquées :
 * <ul>
 *   <li>{@link #sailFactor} — vitesse de voile, lue par {@link BlockSail} et
 *       {@link gg.echelon.harbor.entity.RaftEntity} ;</li>
 *   <li>{@link #cargoCapacity} — nombre de cargos transportables sans surcharge,
 *       lu par {@link Cargo} (au-delà = malus de lenteur aggravé).</li>
 * </ul>
 * Hooks prêts pour la Phase 4 : {@link #sonarRange}, {@link #cannonSockets}.</p>
 *
 * <p>L'accès aux paliers est GATÉ par la {@link Reputation} (il faut monter chez
 * une faction pour agrandir sa coque), en plus du coût CoinZ. UI d'achat = écran
 * texte cliquable {@code /coque} (même patron que {@code /warp}).</p>
 */
public final class HullTiers {

    public static final int MAX_LEVEL = 5;

    /** multiplicateur de vitesse de voile par niveau (index = niveau-1). */
    private static final double[] SAIL_FACTOR = {1.00, 1.12, 1.25, 1.40, 1.60};
    /** cargos transportables sans surcharge par niveau. */
    private static final int[] CARGO_CAP = {1, 2, 3, 4, 6};
    /** portée sonar (blocs) par niveau — hook Phase 4. */
    private static final int[] SONAR_RANGE = {96, 128, 160, 200, 256};
    /** socles de canon disponibles par niveau — hook Phase 4. */
    private static final int[] CANNON_SOCKETS = {1, 1, 2, 2, 3};
    /** coût CoinZ pour passer du niveau N au N+1 (index = N-1). */
    private static final int[] UPGRADE_COST = {1500, 4000, 9000, 20000};

    private static final Map<UUID, Integer> LEVELS = new HashMap<>();
    private static MinecraftServer server;

    private HullTiers() {}

    public static void init() {
        // écran DA Harbor : data S2C + action C2S (patron Voyages/Research)
        PayloadTypeRegistry.playS2C().register(HullDataPayload.ID, HullDataPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(HullActionPayload.ID, HullActionPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(HullActionPayload.ID, (payload, ctx) ->
                ctx.server().execute(() -> handleAction(ctx.player(), payload.op())));

        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("coque")
                        .executes(ctx -> open(ctx.getSource().getPlayer()))
                        // sous-commande conservée (compat / power-user) : améliore puis
                        // rafraîchit l'écran s'il est ouvert.
                        .then(literal("upgrade").executes(ctx -> {
                            ServerPlayerEntity pl = ctx.getSource().getPlayer();
                            upgrade(pl);
                            send(pl, false);
                            return 1;
                        }))));
    }

    /** action réseau de l'écran : améliore (autorité serveur) puis rafraîchit. */
    private static void handleAction(ServerPlayerEntity pl, byte op) {
        if (pl == null) return;
        if (op == 1) upgrade(pl);
        send(pl, false);
    }

    private static int clampLvl(int l) { return Math.max(1, Math.min(MAX_LEVEL, l)); }

    // ── stats exposées ──────────────────────────────────────────────────
    public static int level(UUID id) { return id == null ? 1 : clampLvl(LEVELS.getOrDefault(id, 1)); }
    /** voile = palier de coque × bonus RECHERCHE × bonus PRESTIGE (Phase 5). */
    public static double sailFactor(UUID id) {
        return SAIL_FACTOR[level(id) - 1] * Research.sailMult(id) * Prestige.sailMult(id);
    }
    /** cargos = palier de coque + bonus RECHERCHE + slots de départ PRESTIGE (Phase 5). */
    public static int cargoCapacity(UUID id) {
        return CARGO_CAP[level(id) - 1] + Research.cargoBonus(id) + Prestige.cargoBonus(id);
    }

    /** remet la coque au niveau 1 (Grand Départ, {@link Prestige}). */
    public static void reset(UUID id) {
        if (id == null) return;
        LEVELS.remove(id);
        save();
    }
    public static int sonarRange(UUID id) { return SONAR_RANGE[level(id) - 1]; }
    public static int cannonSockets(UUID id) { return CANNON_SOCKETS[level(id) - 1]; }

    public static int upgradeCost(int level) { return level >= MAX_LEVEL ? 0 : UPGRADE_COST[level - 1]; }
    /** palier de réputation (meilleure faction) requis pour ATTEINDRE ce niveau. */
    public static int requiredTier(int level) { return Math.max(0, level - 1); }

    // ── achat ───────────────────────────────────────────────────────────
    private static int upgrade(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        int lvl = level(pl.getUuid());
        if (lvl >= MAX_LEVEL) {
            pl.sendMessage(Text.translatable("harbor.hull.max").setStyle(Chat.style(0xFFD060)), true);
            return 0;
        }
        int nextLvl = lvl + 1;
        int needTier = requiredTier(nextLvl);
        if (Reputation.bestTier(pl.getUuid()) < needTier) {
            pl.sendMessage(Text.translatable("harbor.hull.need_rep",
                    Text.translatable(Reputation.tierKey(needTier))).setStyle(Chat.style(0xE0645A)), false);
            pl.getServerWorld().playSound(null, pl.getBlockPos(),
                    SoundEvents.BLOCK_NOTE_BLOCK_BASS.value(), SoundCategory.PLAYERS, 0.6f, 0.7f);
            return 0;
        }
        int cost = upgradeCost(lvl);
        if (!CoinZ.trySpend(pl.getUuid(), cost)) {
            pl.sendMessage(Text.translatable("harbor.hull.no_coinz", CoinZ.format(cost)).setStyle(Chat.style(0xE0645A)), false);
            return 0;
        }
        LEVELS.put(pl.getUuid(), nextLvl);
        save();
        pl.sendMessage(Text.translatable("harbor.hull.upgraded", nextLvl).setStyle(Chat.style(0x5AE68C)), false);
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.BLOCK_ANVIL_USE, SoundCategory.PLAYERS, 0.8f, 1.3f);
        pl.getServerWorld().spawnParticles(net.minecraft.particle.ParticleTypes.HAPPY_VILLAGER,
                pl.getX(), pl.getY() + 1, pl.getZ(), 24, 0.5, 0.6, 0.5, 0.06);
        return 1;
    }

    // ── UI : écran DA Harbor (data S2C, patron Voyages) ─────────────────
    private static int open(ServerPlayerEntity pl) {
        send(pl, true);
        return 1;
    }

    /** envoie l'état complet des paliers (stats scellées serveur) à l'écran. */
    private static void send(ServerPlayerEntity pl, boolean open) {
        if (pl == null) return;
        int max = MAX_LEVEL;
        int[] sail = new int[max], cap = new int[max], sonar = new int[max],
                cannon = new int[max], cost = new int[max], req = new int[max];
        for (int i = 0; i < max; i++) {
            sail[i] = (int) Math.round(SAIL_FACTOR[i] * 100);   // % de vitesse de voile
            cap[i] = CARGO_CAP[i];
            sonar[i] = SONAR_RANGE[i];
            cannon[i] = CANNON_SOCKETS[i];
            cost[i] = upgradeCost(i + 1);       // coût palier (i+1)→(i+2) ; 0 au max
            req[i] = requiredTier(i + 1);       // palier de réputation pour ATTEINDRE (i+1)
        }
        ServerPlayNetworking.send(pl, new HullDataPayload(open, level(pl.getUuid()), max,
                CoinZ.balance(pl.getUuid()), Reputation.bestTier(pl.getUuid()),
                sail, cap, sonar, cannon, cost, req));
    }

    // ── persistance JSON dossier monde ──────────────────────────────────
    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_hull.json");
    }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        for (var e : LEVELS.entrySet()) {
            if (e.getValue() == null || e.getValue() <= 1) continue;
            root.addProperty(e.getKey().toString(), e.getValue());
        }
        try {
            Files.writeString(file(), root.toString(), StandardCharsets.UTF_8);
        } catch (Exception ex) {
            Harbor.LOGGER.error("Sauvegarde coques impossible", ex);
        }
    }

    private static void load() {
        LEVELS.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (var e : root.entrySet()) LEVELS.put(UUID.fromString(e.getKey()), clampLvl(e.getValue().getAsInt()));
            Harbor.LOGGER.info("Harbor — coques : {} joueur(s).", LEVELS.size());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Chargement coques impossible", ex);
        }
    }
}
