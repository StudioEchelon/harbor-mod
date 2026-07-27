package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.network.ThirstPayload;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.WorldSavePath;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import gg.echelon.harbor.util.SafeIO;

/**
 * LA SOIF (boucle du jeu Raft) : jauge 0-20 en gouttes, baisse avec le temps
 * (plus vite en sprint et plein soleil). Sous 6 : lenteur. À 0 : dégâts.
 * On boit à la gourde, au purificateur — ou l'eau de mer, à ses risques.
 */
public final class Thirst {

    private static final Map<UUID, Float> THIRST = new HashMap<>();
    private static MinecraftServer server;

    private Thirst() {}

    public static float get(UUID id) { return THIRST.getOrDefault(id, 20f); }

    public static void drink(ServerPlayerEntity pl, float amount) {
        THIRST.put(pl.getUuid(), Math.min(20f, get(pl.getUuid()) + amount));
        sync(pl);
    }

    private static void sync(ServerPlayerEntity pl) {
        ServerPlayNetworking.send(pl, new ThirstPayload(get(pl.getUuid())));
    }

    public static void init() {
        PayloadTypeRegistry.playS2C().register(ThirstPayload.ID, ThirstPayload.CODEC);
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());

        Perf.tick("soif", srv -> {
            long time = srv.getOverworld().getTime();
            if (time % 100 != 0) return;
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                if (pl.isCreative() || pl.isSpectator()) continue;
                float loss = 0.14f;
                if (pl.isSprinting()) loss += 0.10f;
                if (pl.getWorld().isDay() && pl.getWorld().isSkyVisible(pl.getBlockPos())
                        && !pl.isTouchingWater()) loss += 0.06f;
                // GOURDE MARINE (Lab.T_CANTEEN) : drain ralenti de 8 → 45 %
                loss *= Lab.thirstMul(pl.getUuid());
                float t = Math.max(0f, get(pl.getUuid()) - loss);
                THIRST.put(pl.getUuid(), t);
                sync(pl);

                // déshydratation progressive : lenteur → faiblesse → dégâts
                if (t <= 0f) {
                    pl.damage(pl.getDamageSources().dryOut(), 1.0f);
                    pl.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOWNESS, 120, 1, true, false, true));
                    pl.addStatusEffect(new StatusEffectInstance(StatusEffects.WEAKNESS, 120, 0, true, false, true));
                    pl.sendMessage(net.minecraft.text.Text.literal("§c☀ La soif te tue — bois !"), true);
                } else if (t < 3f) {
                    pl.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOWNESS, 120, 0, true, false, true));
                    pl.addStatusEffect(new StatusEffectInstance(StatusEffects.WEAKNESS, 120, 0, true, false, true));
                    pl.sendMessage(net.minecraft.text.Text.literal("§6💧 Gorge sèche — trouve de l'eau, vite."), true);
                } else if (t < 6f) {
                    pl.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOWNESS, 120, 0, true, false, true));
                }
            }
            if (time % 6000 == 0) save();
        });
    }

    // ── persistance ───────────────────────────────────────────────────
    private static Path file() { return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_thirst.json"); }

    private static void save() {
        if (server == null) return;
        try {
            JsonObject root = new JsonObject();
            for (var e : THIRST.entrySet()) root.addProperty(e.getKey().toString(), e.getValue());
            SafeIO.writeString(file(), root.toString());
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde soif impossible", e);
        }
    }

    private static void load() {
        THIRST.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (String k : root.keySet()) THIRST.put(UUID.fromString(k), root.get(k).getAsFloat());
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement soif impossible", e);
        }
    }
}
