package gg.echelon.harbor.game;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.network.BestiaryActionPayload;
import gg.echelon.harbor.network.BestiaryDataPayload;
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
import gg.echelon.harbor.util.SafeIO;

/**
 * BESTIAIRE — la CAROTTE long terme de la PHASE 5. Chaque {@link Species}
 * capturée s'inscrit dans une collection persistante ; compléter TOUTES les
 * espèces d'une région donne une récompense (PR + CoinZ). Zéro nouvelle donnée
 * d'espèce : on lit le catalogue {@link Species} existant (Phase 1/2). La
 * capture est branchée sur le crochet de raft ({@code HookProjectileEntity} →
 * {@link #onCapture}), qui crédite aussi les PR de {@link Research}.
 */
public final class Bestiary {

    /** récompenses de complétion d'une région. */
    private static final int REGION_PR = 40;
    private static final long REGION_COINZ = 500;

    private static final Map<UUID, int[]> COUNTS = new HashMap<>();     // par ordinal Species
    private static final Map<UUID, Integer> CLAIMED = new HashMap<>();  // bitmask régions
    private static MinecraftServer server;
    private static boolean dirty;

    private Bestiary() {}

    public static void init() {
        PayloadTypeRegistry.playS2C().register(BestiaryDataPayload.ID, BestiaryDataPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(BestiaryActionPayload.ID, BestiaryActionPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(BestiaryActionPayload.ID, (payload, ctx) ->
                ctx.server().execute(() -> handle(ctx.player(), payload.op(), payload.a())));

        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> { if (dirty) save(); });

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("bestiaire").executes(ctx -> {
                    ServerPlayerEntity pl = ctx.getSource().getPlayer();
                    if (pl != null) send(pl, true);
                    return 1;
                })));
    }

    /** région de bestiaire d'une espèce (les communes ANYWHERE → LAGON). Partagé client. */
    public static int regionOf(Species s) {
        return s.region() < 0 ? SeaRegions.LAGON : s.region();
    }

    private static int[] counts(UUID id) {
        return COUNTS.computeIfAbsent(id, k -> new int[Species.values().length]);
    }

    // ── capture (branché sur le crochet de raft) ────────────────────────
    /** enregistre une capture ; 1re découverte = message ; crédite les PR recherche. */
    public static void onCapture(ServerPlayerEntity pl, Species sp) {
        if (pl == null || sp == null) return;
        int[] c = counts(pl.getUuid());
        boolean first = c[sp.ordinal()] == 0;
        c[sp.ordinal()]++;
        dirty = true;
        Research.award(pl, Research.Source.CAPTURE, 1);
        if (first) {
            pl.sendMessage(Text.translatable("harbor.bestiary.discovered",
                    Text.translatable(sp.nameKey())).setStyle(Chat.style(0x5AE68C)), true);
            pl.getServerWorld().playSound(null, pl.getBlockPos(),
                    SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP, SoundCategory.PLAYERS, 0.7f, 1.5f);
        }
    }

    // ── état pour l'écran ────────────────────────────────────────────────
    public static boolean discovered(UUID id, Species s) {
        int[] c = COUNTS.get(id);
        return c != null && c[s.ordinal()] > 0;
    }

    /** nombre d'espèces d'une région + combien découvertes (pour le %). */
    public static int[] regionProgress(UUID id, int region) {
        int total = 0, got = 0;
        for (Species s : Species.values()) {
            if (regionOf(s) != region) continue;
            total++;
            if (discovered(id, s)) got++;
        }
        return new int[]{got, total};
    }

    /** vrai si toutes les espèces d'une région sont découvertes — accès externe (Achievements). */
    public static boolean regionComplete(UUID id, int region) {
        int[] p = regionProgress(id, region);
        return p[1] > 0 && p[0] >= p[1];
    }

    // ── actions ──────────────────────────────────────────────────────────
    private static void handle(ServerPlayerEntity pl, byte op, int a) {
        if (pl == null) return;
        if (op == 1) claim(pl, a);
        send(pl, op == 1);
    }

    private static void claim(ServerPlayerEntity pl, int region) {
        if (region < 0 || region >= SeaRegions.COUNT) return;
        int claimed = CLAIMED.getOrDefault(pl.getUuid(), 0);
        if ((claimed & (1 << region)) != 0) { deny(pl, "harbor.bestiary.already"); return; }
        if (!regionComplete(pl.getUuid(), region)) { deny(pl, "harbor.bestiary.incomplete"); return; }
        CLAIMED.put(pl.getUuid(), claimed | (1 << region));
        dirty = true;
        CoinZ.add(pl.getUuid(), REGION_COINZ);
        Research.addPr(pl.getUuid(), REGION_PR);   // récompense exacte en PR
        pl.sendMessage(Text.translatable("harbor.bestiary.reward",
                Text.translatable(SeaRegions.nameKey(region)),
                REGION_PR, CoinZ.format(REGION_COINZ)).setStyle(Chat.style(0xFFD060)), false);
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.PLAYERS, 0.9f, 1.1f);
    }

    private static void deny(ServerPlayerEntity pl, String key) {
        pl.sendMessage(Text.translatable(key).setStyle(Chat.style(0xD64538)), true);
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.BLOCK_NOTE_BLOCK_BASS.value(), SoundCategory.PLAYERS, 0.6f, 0.7f);
    }

    // ── réseau ────────────────────────────────────────────────────────────
    public static void open(ServerPlayerEntity pl) { send(pl, true); }

    private static void send(ServerPlayerEntity pl, boolean open) {
        int[] c = counts(pl.getUuid());
        ServerPlayNetworking.send(pl, new BestiaryDataPayload(open, c.clone(),
                CLAIMED.getOrDefault(pl.getUuid(), 0)));
    }

    // ── persistance ─────────────────────────────────────────────────────
    private static Path file() { return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_bestiary.json"); }

    private static void save() {
        if (server == null) return;
        try {
            JsonObject root = new JsonObject();
            for (var e : COUNTS.entrySet()) {
                boolean any = false;
                for (int v : e.getValue()) if (v > 0) { any = true; break; }
                if (!any && CLAIMED.getOrDefault(e.getKey(), 0) == 0) continue;
                JsonObject o = new JsonObject();
                JsonArray arr = new JsonArray();
                for (int v : e.getValue()) arr.add(v);
                o.add("c", arr);
                o.addProperty("claimed", CLAIMED.getOrDefault(e.getKey(), 0));
                root.add(e.getKey().toString(), o);
            }
            SafeIO.writeString(file(), root.toString());
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde bestiaire impossible", e);
        }
    }

    private static void load() {
        COUNTS.clear();
        CLAIMED.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            int n = Species.values().length;
            for (String k : root.keySet()) {
                UUID id = UUID.fromString(k);
                JsonObject o = root.getAsJsonObject(k);
                int[] c = new int[n];
                if (o.has("c")) {
                    JsonArray arr = o.getAsJsonArray("c");
                    for (int i = 0; i < Math.min(n, arr.size()); i++) c[i] = arr.get(i).getAsInt();
                }
                COUNTS.put(id, c);
                CLAIMED.put(id, o.has("claimed") ? o.get("claimed").getAsInt() : 0);
            }
            Harbor.LOGGER.info("Harbor — bestiaire : {} joueur(s).", COUNTS.size());
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement bestiaire impossible", e);
        }
    }
}
