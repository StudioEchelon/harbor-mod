package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.HarborFisher;
import gg.echelon.harbor.HarborFoods;
import gg.echelon.harbor.util.SafeIO;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.item.FishingRodItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.random.Random;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * PÊCHE AVANCÉE — le cœur du métier de PÊCHEUR : appâts, table de prises
 * partagée, prises trophées et records serveur.
 *
 * <ul>
 *   <li><b>Appâts</b> — 5 appâts craftables, stockés SUR la canne (clic droit
 *       de l'appât sur la canne dans l'inventaire, composant CUSTOM_DATA).
 *       Un appât est consommé PAR PRISE (relevé pour la triple). Effets :
 *       vitesse, rareté, ciblage, trésor, double prise — cf. {@link Bait}.</li>
 *   <li><b>Canne vanilla</b> — l'appât dope {@code lureLevel}/{@code luckOfTheSeaLevel}
 *       du bouchon (mixin {@code FishingBobberBaitMixin}) ; la consommation et
 *       les bonus (double prise, ciblage) passent par {@link #onVanillaCatch},
 *       branché sur le delta de stat FISH_CAUGHT de {@link Jobs}.</li>
 *   <li><b>Trophées</b> — chaque prise-poisson a une petite chance d'être un
 *       TROPHÉE : taille/poids aléatoires persistés dans l'item, record
 *       par espèce persisté serveur ({@code harbor_fishing.json}), annonce
 *       globale quand un record tombe.</li>
 * </ul>
 */
public final class Fishing {

    private Fishing() {}

    // ═════════════════════════ APPÂTS ═════════════════════════════════════════

    /**
     * Les 5 appâts. Chiffres :
     * <ul>
     *   <li>waitMul — multiplicateur d'attente des bouchons Harbor (triple/abysses) ;</li>
     *   <li>lure/luck — bonus appliqués au bouchon VANILLA (1 lure ≈ −5 s d'attente) ;</li>
     *   <li>rare — multiplicateur des prises rares de la table Harbor ;</li>
     *   <li>treasure — chance ADDITIVE de prise trésor (émeraude/nacre) ;</li>
     *   <li>doubleCatch — chance de doubler la prise ;</li>
     *   <li>saveChance — chance que l'appât ne soit PAS consommé ;</li>
     *   <li>deepBias — vrai : oriente vers les espèces des profondeurs.</li>
     * </ul>
     */
    public enum Bait {
        //        id               nom                   waitMul lure luck rare treasure double save  deep
        MUDWORM ("mudworm_bait",   "Ver de vase",         0.60f,  3,  0, 1.0f, 0.00f, 0.00f, 0.00f, false),
        SHRIMP  ("shrimp_bait",    "Appât crevette",      0.90f,  1,  2, 2.0f, 0.02f, 0.00f, 0.00f, false),
        GLOW    ("glow_bait",      "Calamar luisant",     0.85f,  1,  1, 1.3f, 0.00f, 0.00f, 0.00f, true),
        CHROME  ("chrome_lure",    "Cuillère chromée",    0.90f,  1,  2, 1.0f, 0.12f, 0.00f, 0.25f, false),
        ROE     ("roe_bait",       "Œufs de poisson",     0.85f,  1,  1, 1.0f, 0.00f, 0.30f, 0.00f, false);

        public final String id, label;
        public final float waitMul;
        public final int lure, luck;
        public final float rareMul, treasureAdd, doubleCatch, saveChance;
        public final boolean deepBias;

        Bait(String id, String label, float waitMul, int lure, int luck,
             float rareMul, float treasureAdd, float doubleCatch, float saveChance, boolean deepBias) {
            this.id = id; this.label = label; this.waitMul = waitMul;
            this.lure = lure; this.luck = luck; this.rareMul = rareMul;
            this.treasureAdd = treasureAdd; this.doubleCatch = doubleCatch;
            this.saveChance = saveChance; this.deepBias = deepBias;
        }

        public static Bait byId(String id) {
            for (Bait b : values()) if (b.id.equals(id)) return b;
            return null;
        }
    }

    /** cap d'appâts stockés sur une canne. */
    public static final int BAIT_CAP = 64;

    private static final String NBT_BAIT = "harbor_bait";
    private static final String NBT_BAIT_N = "harbor_bait_n";

    /** l'item est-il une canne qui accepte les appâts ? */
    public static boolean isRod(ItemStack stack) {
        return stack.getItem() instanceof FishingRodItem
                || stack.getItem() instanceof gg.echelon.harbor.item.TripleRodItem
                || stack.getItem() instanceof gg.echelon.harbor.item.AbyssRodItem;
    }

    /** appât monté sur la canne (null si aucun). */
    public static Bait baitOf(ItemStack rod) {
        NbtComponent c = rod.get(DataComponentTypes.CUSTOM_DATA);
        if (c == null) return null;
        NbtCompound n = c.copyNbt();
        return n.getInt(NBT_BAIT_N) > 0 ? Bait.byId(n.getString(NBT_BAIT)) : null;
    }

    /** nombre d'appâts restants sur la canne. */
    public static int baitCount(ItemStack rod) {
        NbtComponent c = rod.get(DataComponentTypes.CUSTOM_DATA);
        return c == null ? 0 : c.copyNbt().getInt(NBT_BAIT_N);
    }

    private static void writeBait(ItemStack rod, Bait bait, int count) {
        NbtComponent c = rod.get(DataComponentTypes.CUSTOM_DATA);
        NbtCompound n = c == null ? new NbtCompound() : c.copyNbt();
        if (count <= 0 || bait == null) { n.remove(NBT_BAIT); n.remove(NBT_BAIT_N); }
        else { n.putString(NBT_BAIT, bait.id); n.putInt(NBT_BAIT_N, count); }
        rod.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(n));
    }

    /**
     * Monte {@code offered} appâts sur la canne. Même appât : complète jusqu'au
     * cap. Appât différent : REMPLACE (l'ancien est perdu — c'est de l'appât).
     *
     * @return nombre d'appâts effectivement pris dans la pile.
     */
    public static int applyBait(ItemStack rod, Bait bait, int offered) {
        Bait cur = baitOf(rod);
        int have = cur == bait ? baitCount(rod) : 0;
        int take = Math.min(offered, BAIT_CAP - have);
        if (take <= 0) return 0;
        writeBait(rod, bait, have + take);
        return take;
    }

    /**
     * Consomme UN appât de la canne (à la prise). Respecte la chance de
     * sauvegarde de l'appât (cuillère chromée) et du chapeau de pêcheur (20 %).
     *
     * @return l'appât qui a agi (null si la canne n'en portait pas).
     */
    public static Bait consumeBait(ServerPlayerEntity pl, ItemStack rod) {
        Bait b = baitOf(rod);
        if (b == null) return null;
        float save = b.saveChance + (hatWorn(pl) ? 0.20f : 0f);
        if (pl.getRandom().nextFloat() >= save) {
            writeBait(rod, b, baitCount(rod) - 1);
        }
        return b;
    }

    /** multiplicateur d'attente des bouchons Harbor (appât monté sur {@code rod}). */
    public static float waitMul(ItemStack rod) {
        Bait b = baitOf(rod);
        if (b == null) return 1f;
        float m = b.waitMul;
        if (b == Bait.GLOW) m = 0.75f;      // le calamar luisant brille surtout la nuit
        return m;
    }

    // ═════════════════════════ CHAPEAU DE PÊCHEUR ═════════════════════════════

    /** vrai si le joueur porte le chapeau de pêcheur (et a le niveau 40). */
    public static boolean hatWorn(ServerPlayerEntity pl) {
        ItemStack helm = pl.getInventory().getArmorStack(3);
        return helm.getItem() == HarborFisher.FISHER_HAT
                && Jobs.level(pl.getUuid(), Jobs.Job.PECHEUR) >= 40;
    }

    /** bonus de « prise bonus » du chapeau (+8 %), lu par Jobs.maybeBonusFish. */
    public static float hatBonus(ServerPlayerEntity pl) {
        return hatWorn(pl) ? 0.08f : 0f;
    }

    // ═════════════════════════ TABLE DE PRISES HARBOR ═════════════════════════

    /**
     * Table de surface (celle du filet/triple canne, biaisée par l'appât).
     * Base : commun 60 %, rare 34 %, trésor 6 %.
     */
    public static ItemStack rollCatch(ServerPlayerEntity pl, Bait bait, boolean deep) {
        Random r = pl.getRandom();
        float rareMul = bait == null ? 1f : bait.rareMul;
        float treasure = 0.06f + (bait == null ? 0f : bait.treasureAdd);
        boolean deepBias = deep || (bait != null && bait.deepBias && r.nextFloat() < 0.5f);

        if (r.nextFloat() < treasure) {                       // ── TRÉSOR ──
            return r.nextFloat() < 0.35f ? new ItemStack(HarborFisher.NACRE)
                    : new ItemStack(Items.EMERALD);
        }
        if (deepBias) {                                       // ── ABYSSES ──
            float f = r.nextFloat();
            return f < 0.34f ? new ItemStack(HarborFoods.RAW_LANTERNFISH)
                    : f < 0.62f ? new ItemStack(HarborFoods.RAW_ANGLERFISH)
                    : f < 0.76f ? new ItemStack(Items.GLOW_INK_SAC)
                    : f < 0.88f ? new ItemStack(HarborFoods.RAW_SHARK_MEAT)
                    : new ItemStack(Items.PUFFERFISH);
        }
        float rare = Math.min(0.70f, 0.34f * rareMul);
        if (r.nextFloat() < rare) {                           // ── RARE ──
            float f = r.nextFloat();
            return f < 0.35f ? new ItemStack(HarborFoods.RAW_LANTERNFISH)
                    : f < 0.60f ? new ItemStack(HarborFoods.RAW_ANGLERFISH)
                    : f < 0.80f ? new ItemStack(HarborFoods.RAW_SHARK_MEAT)
                    : new ItemStack(Items.PUFFERFISH);
        }
        float f = r.nextFloat();                              // ── COMMUN ──
        return f < 0.34f ? new ItemStack(Items.COD)
                : f < 0.62f ? new ItemStack(Items.SALMON)
                : f < 0.80f ? new ItemStack(Items.TROPICAL_FISH)
                : new ItemStack(Items.KELP, 2);
    }

    // ═════════════════════════ CANNE VANILLA ══════════════════════════════════

    /**
     * {@code n} prise(s) à la canne VANILLA (delta FISH_CAUGHT, appelé par
     * {@link Jobs#init}) : consomme l'appât, applique double prise / ciblage /
     * trésor (le butin vanilla est déjà tombé, on AJOUTE), roulette trophée.
     */
    public static void onVanillaCatch(ServerPlayerEntity pl, int n) {
        ItemStack rod = pl.getMainHandStack();
        if (!(rod.getItem() instanceof FishingRodItem)) rod = pl.getOffHandStack();
        boolean isRod = rod.getItem() instanceof FishingRodItem;
        for (int i = 0; i < n; i++) {
            Bait b = isRod ? consumeBait(pl, rod) : null;
            if (b != null) {
                if (b.doubleCatch > 0 && pl.getRandom().nextFloat() < b.doubleCatch) {
                    give(pl, rollCatch(pl, b, false));
                    pl.sendMessage(Text.literal("🎣 Prise doublée (œufs de poisson) !")
                            .styled(s -> s.withColor(0x5AC8E6)), true);
                }
                if (b.deepBias && pl.getRandom().nextFloat() < 0.35f) {
                    give(pl, rollCatch(pl, b, true));
                }
                if (b.treasureAdd > 0 && pl.getRandom().nextFloat() < b.treasureAdd) {
                    give(pl, pl.getRandom().nextFloat() < 0.35f
                            ? new ItemStack(HarborFisher.NACRE) : new ItemStack(Items.EMERALD));
                    pl.sendMessage(Text.literal("✨ La cuillère chromée a accroché un trésor !")
                            .styled(s -> s.withColor(0xF2B33D)), true);
                }
            }
            maybeTrophy(pl, null, b);
        }
    }

    private static void give(ServerPlayerEntity pl, ItemStack stack) {
        if (!pl.giveItemStack(stack)) pl.dropItem(stack, false);
    }

    // ═════════════════════════ TROPHÉES + RECORDS ═════════════════════════════

    /** poids record par espèce (clé = id d'item), persisté. */
    private static final Map<String, Double> RECORDS = new ConcurrentHashMap<>();
    private static volatile boolean dirty;
    private static MinecraftServer server;

    /** chance de trophée par prise-poisson (4 %, +2 % chapeau, +2 % crevette). */
    private static float trophyChance(ServerPlayerEntity pl, Bait bait) {
        return 0.04f + (hatWorn(pl) ? 0.02f : 0f) + (bait == Bait.SHRIMP ? 0.02f : 0f);
    }

    /**
     * Roulette trophée. {@code caught} = la prise (null → on tire une espèce de
     * la table). Donne un poisson NOMMÉ (taille/poids en NBT + lore), 40 XP
     * pêcheur, et annonce serveur si le record de l'espèce tombe.
     */
    public static void maybeTrophy(ServerPlayerEntity pl, ItemStack caught, Bait bait) {
        if (pl.getRandom().nextFloat() >= trophyChance(pl, bait)) return;
        ItemStack base = caught != null ? caught.copyWithCount(1)
                : rollCatch(pl, null, false);
        if (!isFish(base)) base = new ItemStack(Items.SALMON);

        Random r = pl.getRandom();
        int cm = 25 + r.nextInt(96) + (r.nextFloat() < 0.10f ? 60 : 0);   // 25-120, 10 % de monstres
        double kg = Math.round(Math.pow(cm / 30.0, 2.6) * 10) / 10.0;

        ItemStack trophy = base.copy();
        NbtCompound n = new NbtCompound();
        n.putBoolean("trophy", true);
        n.putInt("trophy_cm", cm);
        n.putDouble("trophy_kg", kg);
        trophy.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(n));
        trophy.set(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true);
        String species = base.getName().getString();
        trophy.set(DataComponentTypes.CUSTOM_NAME,
                Text.literal("🏆 " + species + " trophée").styled(s ->
                        s.withColor(0xF2B33D).withItalic(false)));
        trophy.set(DataComponentTypes.LORE, new LoreComponent(List.of(
                Text.literal(cm + " cm · " + kg + " kg").formatted(Formatting.AQUA),
                Text.literal("Pêché par " + pl.getGameProfile().getName())
                        .formatted(Formatting.GRAY))));
        give(pl, trophy);
        Jobs.addFisherXp(pl, 40);
        pl.sendMessage(Text.literal("🏆 Prise trophée : " + species + " de " + kg + " kg !")
                .styled(s -> s.withColor(0xF2B33D)), true);

        String key = net.minecraft.registry.Registries.ITEM.getId(base.getItem()).toString();
        Double best = RECORDS.get(key);
        if (best == null || kg > best) {
            RECORDS.put(key, kg);
            dirty = true;
            if (best != null && server != null) {     // pas d'annonce pour le tout premier
                server.getPlayerManager().broadcast(Text.literal(
                        "🏆 RECORD DE PÊCHE — " + pl.getGameProfile().getName() + " remonte un "
                                + species + " de " + kg + " kg (ancien record : " + best + " kg) !")
                        .styled(s -> s.withColor(0xF2B33D)), false);
            }
        }
    }

    private static boolean isFish(ItemStack s) {
        return s.isOf(Items.COD) || s.isOf(Items.SALMON) || s.isOf(Items.TROPICAL_FISH)
                || s.isOf(Items.PUFFERFISH) || s.isOf(HarborFoods.RAW_LANTERNFISH)
                || s.isOf(HarborFoods.RAW_ANGLERFISH);
    }

    // ═════════════════════════ persistance (pattern Jobs) ═════════════════════

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());
        Perf.tick("fishing", srv -> {
            if (dirty && srv.getTicks() % 1200 == 0) { dirty = false; save(); }
        });
    }

    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_fishing.json");
    }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        for (var e : RECORDS.entrySet()) root.addProperty(e.getKey(), e.getValue());
        try {
            SafeIO.writeString(file(), root.toString());
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde records de pêche impossible", e);
        }
    }

    private static void load() {
        RECORDS.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(
                    Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (var e : root.entrySet()) RECORDS.put(e.getKey(), e.getValue().getAsDouble());
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement records de pêche impossible", e);
        }
    }
}
