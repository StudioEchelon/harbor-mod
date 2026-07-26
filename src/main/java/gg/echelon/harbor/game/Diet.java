package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.HarborFoods;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * LE RÉGIME DU MARIN (3ᵉ jauge de survie, sœur de la Soif et de la Pression).
 *
 * <p>Deux signaux couplés, calculés côté serveur, retenus dans le monde :
 * <ul>
 *   <li><b>Vitamines 0-100</b> : ne se remplissent QUE avec du végétal (fruits,
 *       algues, soupes de corail, jus, noix de coco, cultures du bac flottant).
 *       Elles s'épuisent lentement (~2,3 jours MC sans végétal). Sous les seuils,
 *       c'est le <b>SCORBUT</b> : teint pâle → faiblesse → fatigue de la pioche →
 *       dégâts. Un poisson/viande ne soigne pas le scorbut — il faut du frais.</li>
 *   <li><b>Variété du dernier repas</b> : manger des catégories différentes
 *       (poisson / viande / végétal / féculent) sur les 6 derniers repas donne
 *       une <b>ration équilibrée</b> : une courte régénération. Manger monotone
 *       ne punit pas — il ne récompense simplement pas.</li>
 * </ul>
 * Ça transforme la nourriture d'une taxe en décision, donne une raison aux 15
 * plats existants et aux îles/bacs de culture, et pèse sur le long terme.
 *
 * <p>Feedback : actionbar + effets visibles à l'inventaire (pas de HUD custom).
 * Persistance : {@code harbor_diet.json} (comme la Soif / les Votes).
 */
public final class Diet {

    // ── réglage ────────────────────────────────────────────────────────
    private static final float MAX = 100f;
    /** perte de vitamines par pas de 5 s (≈ 43/jour MC → vide en ~2,3 jours). */
    private static final float DECAY = 0.15f;
    /** fenêtre de repas récents prise en compte pour la variété. */
    private static final int WINDOW = 6;
    /** nombre de catégories distinctes qui déclenche la ration équilibrée. */
    private static final int VARIETY_TARGET = 3;

    // ── catégories ─────────────────────────────────────────────────────
    private static final int OTHER = 0, FISH = 1, MEAT = 2, GREENS = 3, STARCH = 4;

    /** végétal → gain de vitamines (l'appartenance à cette table = catégorie GREENS). */
    private static final Map<Item, Float> GREENS_GAIN = new IdentityHashMap<>();
    private static final Map<Item, Integer> CATEGORY = new IdentityHashMap<>();

    // ── état runtime ───────────────────────────────────────────────────
    private static final Map<UUID, Float> VITAMINS = new HashMap<>();
    private static final Map<UUID, ArrayDeque<Integer>> RECENT = new HashMap<>();
    private static MinecraftServer server;

    private Diet() {}

    public static float vitamins(UUID id) { return VITAMINS.getOrDefault(id, MAX); }

    // ── classification (table construite une fois, après HarborFoods) ──
    private static void buildTables() {
        // -- végétal (source de vitamines) --
        greens(HarborFoods.COCONUT, 45f);
        greens(HarborFoods.COCONUT_MILK, 30f);
        greens(HarborFoods.FRUIT_JUICE, 35f);
        greens(HarborFoods.CORAL_SOUP, 40f);
        greens(HarborFoods.DRIED_SEAWEED, 22f);
        greens(Items.APPLE, 20f);
        greens(Items.MELON_SLICE, 18f);
        greens(Items.CARROT, 20f);
        greens(Items.SWEET_BERRIES, 18f);
        greens(Items.GLOW_BERRIES, 18f);
        greens(Items.BEETROOT, 16f);
        greens(Items.DRIED_KELP, 16f);
        greens(Items.CHORUS_FRUIT, 20f);
        greens(Items.GOLDEN_APPLE, 60f);
        greens(Items.ENCHANTED_GOLDEN_APPLE, 80f);
        greens(Items.GOLDEN_CARROT, 55f);
        greens(Items.BEETROOT_SOUP, 30f);
        greens(Items.MUSHROOM_STEW, 28f);
        greens(Items.PUMPKIN_PIE, 22f);

        // -- poisson --
        cat(FISH, HarborFoods.RAW_LANTERNFISH, HarborFoods.COOKED_LANTERNFISH,
                HarborFoods.RAW_ANGLERFISH, HarborFoods.GRILLED_ANGLERFISH,
                HarborFoods.SHRIMP_SKEWER, HarborFoods.SUSHI);
        cat(FISH, Items.COD, Items.COOKED_COD, Items.SALMON, Items.COOKED_SALMON,
                Items.TROPICAL_FISH, Items.PUFFERFISH);

        // -- viande / protéine --
        cat(MEAT, HarborFoods.RAW_SHARK_MEAT, HarborFoods.COOKED_SHARK_MEAT, HarborFoods.GULL_EGG);
        cat(MEAT, Items.BEEF, Items.COOKED_BEEF, Items.PORKCHOP, Items.COOKED_PORKCHOP,
                Items.CHICKEN, Items.COOKED_CHICKEN, Items.MUTTON, Items.COOKED_MUTTON,
                Items.RABBIT, Items.COOKED_RABBIT, Items.RABBIT_STEW, Items.ROTTEN_FLESH);

        // -- féculent / plat préparé --
        cat(STARCH, HarborFoods.SEA_BISCUIT, HarborFoods.SAILOR_STEW);
        cat(STARCH, Items.BREAD, Items.COOKIE, Items.BAKED_POTATO, Items.POTATO,
                Items.CAKE, Items.SUSPICIOUS_STEW);
    }

    private static void greens(Item it, float gain) {
        if (it == null) return;
        GREENS_GAIN.put(it, gain);
        CATEGORY.put(it, GREENS);
    }

    private static void cat(int c, Item... items) {
        for (Item it : items) if (it != null && !CATEGORY.containsKey(it)) CATEGORY.put(it, c);
    }

    private static int category(Item it) { return CATEGORY.getOrDefault(it, OTHER); }

    // ── point d'entrée depuis le mixin de consommation ─────────────────
    public static void onEat(ServerPlayerEntity pl, ItemStack stack) {
        if (pl.isCreative()) return;
        Item it = stack.getItem();
        UUID id = pl.getUuid();

        // 1) vitamines si végétal
        Float gain = GREENS_GAIN.get(it);
        if (gain != null) {
            float before = vitamins(id);
            VITAMINS.put(id, Math.min(MAX, before + gain));
            if (before < 40f) {
                pl.sendMessage(Text.literal("§a🍋 §fUn peu de frais — le scorbut recule."), true);
                pl.getServerWorld().playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_GENERIC_DRINK,
                        SoundCategory.PLAYERS, 0.6f, 1.4f);
            }
        }

        // 2) variété du repas
        int c = category(it);
        ArrayDeque<Integer> recent = RECENT.computeIfAbsent(id, k -> new ArrayDeque<>());
        recent.addLast(c);
        while (recent.size() > WINDOW) recent.removeFirst();

        int mask = 0, distinct = 0;
        for (int cc : recent) {
            int bit = 1 << cc;
            if ((mask & bit) == 0) { mask |= bit; distinct++; }
        }
        if (distinct >= VARIETY_TARGET) {
            pl.addStatusEffect(new StatusEffectInstance(StatusEffects.REGENERATION, 120, 0, true, false, true));
            pl.sendMessage(Text.literal("§6🍽 §fRation équilibrée — tu te sens en pleine forme."), true);
        }
    }

    // ── boucle serveur ─────────────────────────────────────────────────
    public static void init() {
        buildTables();
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());
        // la fenêtre de variété est éphémère : on la purge à la déconnexion
        // (VITAMINS, lui, persiste — c'est l'état durable du joueur)
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT.register(
                (handler, srv) -> RECENT.remove(handler.getPlayer().getUuid()));

        ServerTickEvents.END_SERVER_TICK.register(srv -> {
            long time = srv.getOverworld().getTime();
            if (time % 100 != 0) return;   // 1× / 5 s
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                if (pl.isCreative() || pl.isSpectator()) continue;
                UUID id = pl.getUuid();
                float v = Math.max(0f, vitamins(id) - DECAY);
                VITAMINS.put(id, v);

                // SCORBUT : escalade lisible, chaque palier dit quoi faire
                if (v <= 0f) {
                    // le scorbut affaiblit mais ne tue pas seul : plancher à 1 cœur
                    if (pl.getHealth() > 2.0f) pl.damage(pl.getDamageSources().starve(), 1.0f);
                    pl.addStatusEffect(new StatusEffectInstance(StatusEffects.WEAKNESS, 160, 1, true, false, true));
                    pl.addStatusEffect(new StatusEffectInstance(StatusEffects.MINING_FATIGUE, 160, 0, true, false, true));
                    pl.sendMessage(Text.literal("§4☠ §cScorbut ! Il te faut un fruit, vite."), true);
                } else if (v < 12f) {
                    pl.addStatusEffect(new StatusEffectInstance(StatusEffects.WEAKNESS, 160, 0, true, false, true));
                    pl.addStatusEffect(new StatusEffectInstance(StatusEffects.MINING_FATIGUE, 160, 0, true, false, true));
                    if (time % 300 == 0)
                        pl.sendMessage(Text.literal("§c🩸 §fScorbut naissant — mange du végétal (fruit, algue, coco)."), true);
                } else if (v < 25f) {
                    pl.addStatusEffect(new StatusEffectInstance(StatusEffects.WEAKNESS, 160, 0, true, false, true));
                    if (time % 400 == 0)
                        pl.sendMessage(Text.literal("§6🩸 §fTu faiblis — il te faut du frais."), true);
                } else if (v < 40f) {
                    if (time % 600 == 0)
                        pl.sendMessage(Text.literal("§e🍽 §fTon teint pâlit… pense à manger un fruit."), true);
                }
            }
            if (time % 6000 == 0) save();
        });
    }

    // ── persistance ────────────────────────────────────────────────────
    private static Path file() { return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_diet.json"); }

    private static void save() {
        if (server == null) return;
        try {
            JsonObject root = new JsonObject();
            for (var e : VITAMINS.entrySet()) root.addProperty(e.getKey().toString(), e.getValue());
            Files.writeString(file(), root.toString(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde régime impossible", e);
        }
    }

    private static void load() {
        VITAMINS.clear();
        RECENT.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (String k : root.keySet()) VITAMINS.put(UUID.fromString(k), root.get(k).getAsFloat());
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement régime impossible", e);
        }
    }
}
