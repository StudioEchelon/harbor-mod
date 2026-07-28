package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.network.ThirstPayload;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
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
import gg.echelon.harbor.util.SafeIO;

/**
 * LA SOIF (boucle du jeu Raft) — deux jauges qui se répondent :
 * <ul>
 *   <li><b>soif</b> 0-20 (gouttes du HUD) : baisse avec le temps, plus vite en
 *       sprint et en plein soleil. Sous 6 : lenteur. Sous 3 : lenteur +
 *       faiblesse. À 0 : dégâts.</li>
 *   <li><b>sel</b> 0-20 : monte quand on boit de l'eau de mer. Le sel ne fait
 *       pas de dégâts directs — il <b>accélère la soif</b> (jusqu'à ×3 à
 *       saturation). C'est ça, « l'eau de mer désaltère sur le moment et te tue
 *       ensuite » : le joueur voit sa jauge fondre et comprend.
 *       Boire de l'eau DOUCE rince le sel ({@link #FLUSH_PER_SIP} par point
 *       d'hydratation) — la purification a donc un intérêt lisible.</li>
 * </ul>
 * Circuit complet : mer → récipient (eau salée) → purificateur → eau douce →
 * boire. Chaque étape parle (message actionbar + son), rien n'est silencieux.
 */
public final class Thirst {

    /** jauge de soif max (= 10 gouttes de HUD). */
    public static final float MAX = 20f;
    /** jauge de sel max. */
    public static final float SALT_MAX = 20f;
    /** sel ajouté par gorgée d'eau de mer. */
    public static final float SALT_PER_SIP = 5f;
    /** hydratation réellement rendue par une gorgée d'eau de mer (dérisoire). */
    public static final float SALT_HYDRATION = 2f;
    /** sel rincé par point d'hydratation d'eau douce. */
    public static final float FLUSH_PER_SIP = 0.5f;
    /** décroissance naturelle du sel par passe (une passe = 5 s). */
    private static final float SALT_DECAY = 0.08f;

    private static final Map<UUID, Float> THIRST = new HashMap<>();
    private static final Map<UUID, Float> SALT = new HashMap<>();
    private static MinecraftServer server;

    private Thirst() {}

    public static float get(UUID id) { return THIRST.getOrDefault(id, MAX); }
    public static float salt(UUID id) { return SALT.getOrDefault(id, 0f); }

    /**
     * gorgée d'EAU DOUCE : hydrate ET rince le sel accumulé. Toujours suivie
     * d'un message : on doit savoir ce que la gorgée a fait.
     */
    public static void drink(ServerPlayerEntity pl, float amount) {
        drink(pl, amount, "§b💧 §fGorgée");
    }

    /** idem, en nommant la source (« Eau douce », « Purificateur »…). */
    public static void drink(ServerPlayerEntity pl, float amount, String label) {
        UUID id = pl.getUuid();
        float before = get(id);
        float saltBefore = salt(id);
        THIRST.put(id, Math.min(MAX, before + amount));
        float flushed = Math.min(saltBefore, amount * FLUSH_PER_SIP);
        if (flushed > 0f) SALT.put(id, saltBefore - flushed);
        sync(pl);

        float gained = get(id) - before;
        String msg = label + " §7— §a+" + fmt(gained) + " §7soif";
        if (flushed > 0f) msg += " §8· §7sel §a-" + fmt(flushed);
        if (gained < amount - 0.01f) msg += " §8(jauge déjà pleine)";
        pl.sendMessage(Text.literal(msg), true);
    }

    /**
     * gorgée d'EAU DE MER : hydrate à peine, sale beaucoup, écœure. Le malus
     * n'est pas un dégât aléatoire — c'est la soif elle-même qui va s'emballer,
     * et le message le dit explicitement.
     */
    public static void drinkSalt(ServerPlayerEntity pl) {
        UUID id = pl.getUuid();
        THIRST.put(id, Math.min(MAX, get(id) + SALT_HYDRATION));
        float s = Math.min(SALT_MAX, salt(id) + SALT_PER_SIP);
        SALT.put(id, s);
        sync(pl);

        pl.addStatusEffect(new StatusEffectInstance(StatusEffects.NAUSEA, 160, 0, true, false, true));
        pl.getWorld().playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_GENERIC_DRINK,
                SoundCategory.PLAYERS, 0.9f, 0.65f);
        pl.sendMessage(Text.literal("§2🌊 §fEau salée §7— §a+" + fmt(SALT_HYDRATION)
                + " §7soif mais §c+" + fmt(SALT_PER_SIP) + " §7sel §8(la soif va tomber ×"
                + fmt(drainMul(s)) + " plus vite) §8— purifie-la !"), true);
    }

    /** multiplicateur de perte de soif induit par le sel : 1 → 3. */
    public static float drainMul(float saltLevel) {
        return 1f + saltLevel / 10f;
    }

    private static String fmt(float v) {
        return v >= 10f || v == Math.floor(v) ? String.valueOf((int) v) : String.format("%.1f", v);
    }

    private static void sync(ServerPlayerEntity pl) {
        ServerPlayNetworking.send(pl, new ThirstPayload(get(pl.getUuid()), salt(pl.getUuid())));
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
                UUID id = pl.getUuid();
                float loss = 0.14f;
                if (pl.isSprinting()) loss += 0.10f;
                if (pl.getWorld().isDay() && pl.getWorld().isSkyVisible(pl.getBlockPos())
                        && !pl.isTouchingWater()) loss += 0.06f;
                // GOURDE MARINE (Lab.T_CANTEEN) : drain ralenti de 8 → 45 %
                loss *= Lab.thirstMul(id);

                // ── LE SEL : c'est LUI le malus de l'eau de mer ──
                float s = salt(id);
                if (s > 0f) {
                    loss *= drainMul(s);
                    float ns = Math.max(0f, s - SALT_DECAY);
                    SALT.put(id, ns);
                    // rappel périodique tant que le sel mord (1×/25 s, jamais spammé)
                    if (time % 500 == 0) {
                        pl.sendMessage(Text.literal("§2🧂 Sel §7dans le sang §8("
                                + fmt(s) + "/" + (int) SALT_MAX + ") §7— soif ×"
                                + fmt(drainMul(s)) + ", bois de l'eau douce."), true);
                    }
                }

                float t = Math.max(0f, get(id) - loss);
                THIRST.put(id, t);
                sync(pl);

                // déshydratation progressive : lenteur → faiblesse → dégâts
                if (t <= 0f) {
                    pl.damage(pl.getDamageSources().dryOut(), 1.0f);
                    pl.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOWNESS, 120, 1, true, false, true));
                    pl.addStatusEffect(new StatusEffectInstance(StatusEffects.WEAKNESS, 120, 0, true, false, true));
                    pl.sendMessage(Text.literal("§c☀ La soif te tue — bois !"), true);
                } else if (t < 3f) {
                    pl.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOWNESS, 120, 0, true, false, true));
                    pl.addStatusEffect(new StatusEffectInstance(StatusEffects.WEAKNESS, 120, 0, true, false, true));
                    pl.sendMessage(Text.literal("§6💧 Gorge sèche — trouve de l'eau, vite."), true);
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
            // format historique conservé (uuid → soif) + section "salt" ajoutée :
            // les sauvegardes d'avant se relisent sans migration.
            for (var e : THIRST.entrySet()) root.addProperty(e.getKey().toString(), e.getValue());
            JsonObject salt = new JsonObject();
            for (var e : SALT.entrySet()) if (e.getValue() > 0f) salt.addProperty(e.getKey().toString(), e.getValue());
            root.add("salt", salt);
            SafeIO.writeString(file(), root.toString());
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde soif impossible", e);
        }
    }

    private static void load() {
        THIRST.clear();
        SALT.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (String k : root.keySet()) {
                if (k.equals("salt")) continue;
                THIRST.put(UUID.fromString(k), root.get(k).getAsFloat());
            }
            if (root.has("salt") && root.get("salt").isJsonObject()) {
                JsonObject salt = root.getAsJsonObject("salt");
                for (String k : salt.keySet()) SALT.put(UUID.fromString(k), salt.get(k).getAsFloat());
            }
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement soif impossible", e);
        }
    }
}
