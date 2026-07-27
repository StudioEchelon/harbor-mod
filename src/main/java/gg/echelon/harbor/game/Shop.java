package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.network.ShopActionPayload;
import gg.echelon.harbor.network.ShopDataPayload;
import gg.echelon.harbor.network.ShopResultPayload;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.List;

import static net.minecraft.server.command.CommandManager.literal;

/**
 * BOUTIQUE DU SERVEUR ({@code /shop}) — on achète et on vend au serveur à prix
 * FIXE, façon serveur faction. Monnaie : {@link CoinZ} (⛃), la seule du mod.
 *
 * <p>Système autonome, volontairement séparé de {@link Market} : celui-ci mêle
 * encore un vieux catalogue serveur et les annonces joueur→joueur (devenues
 * l'HDV). Le catalogue de {@code Market} est désormais <b>redondant</b> avec
 * celui-ci et devra être retiré dans une passe ultérieure.
 *
 * <h2>Invariant économique</h2>
 * Pour tout article : {@code sell = clamp(round(buy × 0.45), 1, buy - 1)}. Le
 * prix de vente est donc <b>strictement</b> inférieur au prix d'achat, ce qui
 * rend toute boucle acheter→revendre perdante par construction. L'invariant est
 * revérifié au démarrage ({@link #verifyMargins()}) et le serveur refuse de
 * charger un article qui le violerait.
 *
 * <h2>Sécurité</h2>
 * Le client n'affiche que ce qu'on lui a envoyé. À CHAQUE transaction le
 * serveur : borne l'index, borne la quantité, <b>recalcule le prix depuis son
 * propre catalogue</b>, vérifie la place en inventaire (achat) ou la possession
 * réelle (vente), et débite via {@link CoinZ#trySpend} (atomique).
 */
public final class Shop {

    // ── catégories (ordre imposé par la direction) ──────────────────────
    public static final int CAT_AGRICULTURE = 0;
    public static final int CAT_LOOTS = 1;
    public static final int CAT_ALCHIMIE = 2;
    public static final int CAT_MINERAIS = 3;
    public static final int CAT_PECHE = 4;
    public static final int CAT_BUILDER = 5;
    public static final int CAT_EQUIPEMENT = 6;
    public static final String[] CATEGORIES = {"AGRICULTURE", "LOOTS", "ALCHIMIE", "MINERAIS", "PÊCHE", "BUILDER", "ÉQUIPEMENT"};

    /** marge du serveur : on rachète à 45 % du prix de vente. */
    public static final float SELL_RATIO = 0.45f;
    /**
     * plancher du prix d'achat. Sous ce seuil un objet deviendrait vendable à
     * 1 ⛃ tout en s'achetant à ~1 ⛃ ailleurs dans le mod (les bonus de vente
     * cumulés — rang, recherche, prestige — plafonnent autour de ×2).
     */
    public static final int MIN_BUY = 4;
    /** plafond d'une transaction : 36 slots × 64 = un inventaire plein. */
    public static final int MAX_QTY = 2304;

    /** un article de la boutique. {@code sell} est DÉRIVÉ, jamais saisi à la main. */
    public record Entry(Item item, int buy, int sell, int cat) {}

    private static final List<Entry> CATALOG = new ArrayList<>();

    private Shop() {}

    public static List<Entry> catalog() { return CATALOG; }

    // ══════════════════════════════════════════════════════════════════
    //  INIT
    // ══════════════════════════════════════════════════════════════════
    public static void init() {
        PayloadTypeRegistry.playS2C().register(ShopDataPayload.ID, ShopDataPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(ShopResultPayload.ID, ShopResultPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(ShopActionPayload.ID, ShopActionPayload.CODEC);

        buildCatalog();
        verifyMargins();

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            dispatcher.register(literal("shop").executes(ctx -> {
                ServerPlayerEntity pl = ctx.getSource().getPlayer();
                if (pl == null) return 0;
                open(pl);
                return 1;
            }));
            dispatcher.register(literal("boutique").executes(ctx -> {
                ServerPlayerEntity pl = ctx.getSource().getPlayer();
                if (pl == null) return 0;
                open(pl);
                return 1;
            }));
        });

        ServerPlayNetworking.registerGlobalReceiver(ShopActionPayload.ID, (payload, context) ->
                context.server().execute(() -> handle(context.player(), payload)));
    }

    /**
     * NÉGOCE (Lab.T_TRADE) : prix de vente bonifié PAR JOUEUR, borné {@code buy-1}
     * — l'invariant vente &lt; achat reste STRUCTUREL même au niveau 5
     * (45 % × 1,20 = 54 % &lt; 100 %, et le clamp couvre tous les arrondis).
     * Utilisé à l'ENCAISSEMENT ({@link #doSell}) ET à l'affichage ({@link #open}) :
     * le client voit exactement ce que le serveur paiera.
     */
    private static int boostedSell(Entry e, float mul) {
        return Math.min(e.buy() - 1, Math.max(e.sell(), Math.round(e.sell() * mul)));
    }

    /** envoie le catalogue complet + le solde : ouvre l'écran côté client. */
    public static void open(ServerPlayerEntity pl) {
        float mul = Lab.sellMul(pl.getUuid());
        List<ShopDataPayload.Line> lines = new ArrayList<>(CATALOG.size());
        for (Entry e : CATALOG) {
            lines.add(new ShopDataPayload.Line(
                    Registries.ITEM.getId(e.item()).toString(), e.buy(), boostedSell(e, mul), (byte) e.cat()));
        }
        ServerPlayNetworking.send(pl, new ShopDataPayload(lines, Gold.balance(pl.getUuid())));
    }

    // ══════════════════════════════════════════════════════════════════
    //  TRANSACTIONS (thread serveur — tout est revérifié ici)
    // ══════════════════════════════════════════════════════════════════
    private static void handle(ServerPlayerEntity pl, ShopActionPayload p) {
        if (pl == null) return;

        // 1. index : borné au catalogue DU SERVEUR
        if (p.index() < 0 || p.index() >= CATALOG.size()) { result(pl, ShopResultPayload.ERR_INVALID, 0); return; }
        // 2. quantité : bornée, jamais négative, jamais > un inventaire plein
        int qty = p.qty();
        if (qty < 1 || qty > MAX_QTY) { result(pl, ShopResultPayload.ERR_INVALID, 0); return; }

        // 3. prix : relus dans le catalogue serveur (le client n'en envoie aucun)
        Entry e = CATALOG.get(p.index());
        if (p.sell()) doSell(pl, e, qty); else doBuy(pl, e, qty);
    }

    private static void doBuy(ServerPlayerEntity pl, Entry e, int qty) {
        long total = (long) e.buy() * qty;              // long : pas d'overflow possible

        // place en inventaire AVANT de débiter (sinon on paie pour du sol)
        if (room(pl, e.item()) < qty) {
            deny(pl, "Pas assez de place dans ton inventaire.");
            result(pl, ShopResultPayload.ERR_FULL, 0);
            return;
        }
        // débit ATOMIQUE : refuse net si le solde ne suit pas
        if (!Gold.trySpend(pl.getUuid(), total)) {
            deny(pl, "Solde insuffisant (" + Gold.format(total) + " " + Gold.SYMBOL + " requis).");
            result(pl, ShopResultPayload.ERR_COINZ, 0);
            return;
        }
        give(pl, e.item(), qty);
        Gold.flushNow();                                // la boutique est un chemin durable
        ok(pl, "Acheté ×" + qty + " pour " + Gold.format(total) + " " + Gold.SYMBOL + ".");
        result(pl, ShopResultPayload.OK_BUY, qty);
    }

    private static void doSell(ServerPlayerEntity pl, Entry e, int qty) {
        // possession RÉELLE, recomptée sur l'inventaire serveur
        if (countOwned(pl, e.item()) < qty) {
            deny(pl, "Tu ne possèdes pas ×" + qty + " de cet objet.");
            result(pl, ShopResultPayload.ERR_ITEMS, 0);
            return;
        }
        int taken = takeOwned(pl, e.item(), qty);        // on retire D'ABORD
        if (taken <= 0) { result(pl, ShopResultPayload.ERR_ITEMS, 0); return; }
        // NÉGOCE : même prix bonifié que celui affiché à l'ouverture de l'écran
        long total = (long) boostedSell(e, Lab.sellMul(pl.getUuid())) * taken;   // ... on crédite ce qui a VRAIMENT été pris
        Gold.add(pl.getUuid(), total);
        Gold.flushNow();
        ok(pl, "Vendu ×" + taken + " pour " + Gold.format(total) + " " + Gold.SYMBOL + ".");
        result(pl, ShopResultPayload.OK_SELL, taken);
        // PONT DE BOUCLE (1×/session) : première vente → pointer vers le Négoce
        // du labo, qui bonifie tous les prix de vente. Chat discret, pas actionbar.
        if (SELL_NUDGED.add(pl.getUuid())) {
            pl.sendMessage(Text.literal("§7💡 Astuce : la recherche §fNégoce§7 du labo augmente tes prix de vente (jusqu'à +20 %)."), false);
        }
    }

    /** joueurs déjà nudgés cette session (reset au restart : volontaire, c'est un rappel doux). */
    private static final java.util.Set<java.util.UUID> SELL_NUDGED = new java.util.HashSet<>();

    private static void result(ServerPlayerEntity pl, byte code, int qty) {
        ServerPlayNetworking.send(pl, new ShopResultPayload(Gold.balance(pl.getUuid()), code, qty));
    }

    // ── inventaire (36 slots principaux + main secondaire) ──────────────
    private static final int MAIN_SLOTS = 36;
    private static final int OFFHAND_SLOT = 40;

    private static int slotIndex(int i) { return i < MAIN_SLOTS ? i : OFFHAND_SLOT; }

    /**
     * un exemplaire est vendable s'il est NU : bon objet, non endommagé, sans
     * nom personnalisé ni enchantement. Empêche de brader (ou d'exploiter) une
     * pioche enchantée au tarif d'une pioche de base.
     */
    private static boolean sellable(ItemStack s, Item item) {
        return !s.isEmpty() && s.getItem() == item && !s.isDamaged()
                && !s.contains(DataComponentTypes.CUSTOM_NAME)
                && s.getEnchantments().isEmpty();
    }

    /** nombre d'exemplaires nus possédés. */
    private static int countOwned(ServerPlayerEntity pl, Item item) {
        int n = 0;
        for (int i = 0; i <= MAIN_SLOTS; i++) {
            ItemStack s = pl.getInventory().getStack(slotIndex(i));
            if (sellable(s, item)) n += s.getCount();
        }
        return n;
    }

    /** retire jusqu'à {@code qty} exemplaires, rend le nombre réellement retiré. */
    private static int takeOwned(ServerPlayerEntity pl, Item item, int qty) {
        int left = qty;
        for (int i = 0; i <= MAIN_SLOTS && left > 0; i++) {
            ItemStack s = pl.getInventory().getStack(slotIndex(i));
            if (!sellable(s, item)) continue;
            int take = Math.min(left, s.getCount());
            s.decrement(take);
            left -= take;
        }
        return qty - left;
    }

    /** places libres pour {@code item} (slots vides + piles nues incomplètes). */
    private static int room(ServerPlayerEntity pl, Item item) {
        int max = item.getMaxCount();
        long free = 0;
        for (int i = 0; i <= MAIN_SLOTS; i++) {
            ItemStack s = pl.getInventory().getStack(slotIndex(i));
            if (s.isEmpty()) free += max;
            else if (sellable(s, item)) free += Math.max(0, max - s.getCount());
            if (free >= MAX_QTY) return MAX_QTY;
        }
        return (int) free;
    }

    private static void give(ServerPlayerEntity pl, Item item, int qty) {
        int left = qty, max = item.getMaxCount();
        while (left > 0) {
            int n = Math.min(left, max);
            ItemStack st = new ItemStack(item, n);
            pl.getInventory().insertStack(st);
            if (!st.isEmpty()) pl.dropItem(st, false);   // filet de sécurité (ne devrait jamais arriver)
            left -= n;
        }
    }

    private static void ok(ServerPlayerEntity pl, String msg) {
        pl.sendMessage(Text.literal("§6⛃ " + msg), true);
        pl.getWorld().playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_NOTE_BLOCK_BELL.value(),
                SoundCategory.PLAYERS, 0.5f, 1.6f);
    }

    private static void deny(ServerPlayerEntity pl, String msg) {
        pl.sendMessage(Text.literal("§c⛃ " + msg), true);
        pl.getWorld().playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_NOTE_BLOCK_BASS.value(),
                SoundCategory.PLAYERS, 0.5f, 0.7f);
    }

    // ══════════════════════════════════════════════════════════════════
    //  CATALOGUE
    // ══════════════════════════════════════════════════════════════════
    /** ajoute un article ; le prix de vente est DÉRIVÉ (marge serveur). */
    private static void add(int cat, Item item, int buy) {
        if (item == null) return;                                    // objet du mod pas encore enregistré
        int b = Math.max(MIN_BUY, buy);
        int sell = Math.max(1, Math.min(b - 1, Math.round(b * SELL_RATIO)));
        CATALOG.add(new Entry(item, b, sell, cat));
    }

    /**
     * même chose, mais l'article est désigné par son chemin d'identifiant Harbor.
     * <p>Volontairement découplé à l'exécution : les armes et accessoires vivent
     * dans des fichiers d'enregistrement séparés qui évoluent souvent. Résoudre
     * par identifiant évite qu'un renommage de champ casse le shop, et un article
     * pas encore enregistré est simplement absent du catalogue au lieu de faire
     * planter le démarrage.
     */
    private static void addById(int cat, String path, int buy) {
        Item item = Registries.ITEM.get(net.minecraft.util.Identifier.of("harbor", path));
        if (item == null || item == Items.AIR) return;
        add(cat, item, buy);
    }

    private static void buildCatalog() {
        CATALOG.clear();

        // ── 0 · AGRICULTURE ─────────────────────────────────────────────
        final int A = CAT_AGRICULTURE;
        add(A, Items.WHEAT_SEEDS, 4);
        add(A, Items.BEETROOT_SEEDS, 5);
        add(A, Items.MELON_SEEDS, 6);
        add(A, Items.PUMPKIN_SEEDS, 6);
        add(A, Items.TORCHFLOWER_SEEDS, 90);
        add(A, Items.PITCHER_POD, 90);
        add(A, Items.WHEAT, 6);
        add(A, Items.CARROT, 6);
        add(A, Items.POTATO, 6);
        add(A, Items.BEETROOT, 6);
        add(A, Items.APPLE, 10);
        add(A, Items.SUGAR_CANE, 5);
        add(A, Items.CACTUS, 5);
        add(A, Items.BAMBOO, 4);
        add(A, Items.KELP, 4);
        add(A, Items.DRIED_KELP, 6);
        add(A, Items.MELON, 10);
        add(A, Items.PUMPKIN, 10);
        add(A, Items.BROWN_MUSHROOM, 6);
        add(A, Items.RED_MUSHROOM, 6);
        add(A, Items.DIRT, 4);
        add(A, Items.COARSE_DIRT, 4);
        add(A, Items.ROOTED_DIRT, 5);
        add(A, Items.SAND, 4);
        add(A, Items.GRAVEL, 4);
        add(A, Items.MOSS_BLOCK, 12);
        add(A, Items.BONE, 8);
        add(A, Items.BONE_MEAL, 5);
        add(A, Items.OAK_SAPLING, 6);
        add(A, Items.SPRUCE_SAPLING, 6);
        add(A, Items.BIRCH_SAPLING, 6);
        add(A, Items.JUNGLE_SAPLING, 8);
        add(A, Items.OAK_LOG, 6);
        add(A, Items.OAK_PLANKS, 4);
        add(A, Items.STICK, 4);
        add(A, Items.HAY_BLOCK, 40);
        add(A, Items.COMPOSTER, 24);
        add(A, Items.BUCKET, 40);
        add(A, Items.WATER_BUCKET, 48);
        add(A, HarborBlocks.SEA_PLANTER_ITEM, 120);
        add(A, HarborBlocks.BANANA_PALM_ITEM, 90);

        // ── 1 · LOOTS ───────────────────────────────────────────────────
        final int L = CAT_LOOTS;
        add(L, HarborBlocks.CRATE_ITEM, 250);
        add(L, HarborBlocks.CRATE_KEY, 400);
        add(L, HarborBlocks.TREASURE_MAP, 220);
        add(L, HarborBlocks.DUNGEON_MAP, 320);
        add(L, HarborBlocks.GOLDEN_TREASURE, 900);
        add(L, HarborBlocks.EMERALD_BOOK, 600);
        add(L, HarborBlocks.CANTEEN, 80);
        add(L, HarborBlocks.HARPOON, 120);
        add(L, HarborBlocks.RAFT_HOOK, 110);
        add(L, HarborBlocks.RUM_BOTTLE, 45);
        add(L, HarborBlocks.BANANA, 8);
        add(L, HarborBlocks.FLOAT_VEST, 150);
        add(L, HarborBlocks.DIVING_HELMET, 260);
        add(L, HarborBlocks.PIRATE_HAT, 180);
        add(L, HarborBlocks.PLAN, 60);
        add(L, HarborBlocks.SONAR_ITEM, 300);
        add(L, HarborBlocks.ANTENNA_ITEM, 90);
        add(L, HarborBlocks.HELM_ITEM, 160);
        add(L, HarborBlocks.COLLECTOR_ITEM, 350);
        add(L, HarborBlocks.LAB_ITEM, 1200);
        add(L, Items.EMERALD, 24);
        add(L, Items.CHEST, 20);
        add(L, Items.BARREL, 20);
        add(L, Items.ENDER_CHEST, 400);
        add(L, Items.SHULKER_SHELL, 700);
        add(L, Items.NAME_TAG, 200);
        add(L, Items.SADDLE, 180);
        add(L, Items.LEAD, 40);
        add(L, Items.BOOK, 12);
        add(L, Items.PAPER, 5);
        add(L, Items.LEATHER, 12);
        add(L, Items.STRING, 5);
        add(L, Items.FLINT, 5);
        add(L, Items.ROTTEN_FLESH, 4);
        add(L, Items.GUNPOWDER, 12);
        add(L, Items.TNT, 90);
        add(L, Items.ARROW, 6);
        add(L, Items.SPYGLASS, 140);
        add(L, Items.COMPASS, 60);
        add(L, Items.CLOCK, 60);

        // ── 2 · ALCHIMIE ────────────────────────────────────────────────
        final int C = CAT_ALCHIMIE;
        add(C, Items.NETHER_WART, 20);
        add(C, Items.NETHER_WART_BLOCK, 160);
        add(C, Items.BLAZE_POWDER, 60);
        add(C, Items.BLAZE_ROD, 100);
        add(C, Items.GHAST_TEAR, 220);
        add(C, Items.SPIDER_EYE, 10);
        add(C, Items.FERMENTED_SPIDER_EYE, 30);
        add(C, Items.MAGMA_CREAM, 45);
        add(C, Items.SLIME_BALL, 14);
        add(C, Items.SUGAR, 5);
        add(C, Items.GLISTERING_MELON_SLICE, 40);
        add(C, Items.GOLDEN_CARROT, 45);
        add(C, Items.GOLDEN_APPLE, 350);
        add(C, Items.RABBIT_FOOT, 150);
        add(C, Items.PHANTOM_MEMBRANE, 90);
        add(C, Items.TURTLE_SCUTE, 120);
        add(C, Items.REDSTONE, 12);
        add(C, Items.GLOWSTONE_DUST, 14);
        add(C, Items.GLOWSTONE, 50);
        add(C, Items.DRAGON_BREATH, 400);
        add(C, Items.GLASS_BOTTLE, 8);
        add(C, Items.BREWING_STAND, 120);
        add(C, Items.CAULDRON, 60);
        add(C, Items.SOUL_SAND, 10);
        add(C, Items.HONEY_BOTTLE, 25);
        add(C, Items.HONEYCOMB, 20);
        add(C, Items.SWEET_BERRIES, 6);
        add(C, Items.GLOW_BERRIES, 10);
        add(C, Items.CHORUS_FRUIT, 30);
        add(C, Items.POPPED_CHORUS_FRUIT, 35);
        add(C, Items.ENDER_PEARL, 60);
        add(C, Items.ENDER_EYE, 120);
        add(C, Items.EXPERIENCE_BOTTLE, 80);
        add(C, Items.MILK_BUCKET, 48);
        add(C, HarborBlocks.PURIFIER_ITEM, 300);
        add(C, HarborBlocks.GREEN_REDSTONE_ITEM, 90);

        // ── 3 · MINERAIS ────────────────────────────────────────────────
        final int M = CAT_MINERAIS;
        add(M, Items.COAL, 8);
        add(M, Items.CHARCOAL, 8);
        add(M, Items.RAW_COPPER, 8);
        add(M, Items.COPPER_INGOT, 10);
        add(M, Items.RAW_IRON, 20);
        add(M, Items.IRON_INGOT, 24);
        add(M, Items.RAW_GOLD, 30);
        add(M, Items.GOLD_INGOT, 36);
        add(M, Items.LAPIS_LAZULI, 16);
        add(M, Items.QUARTZ, 18);
        add(M, Items.AMETHYST_SHARD, 30);
        add(M, Items.DIAMOND, 200);
        add(M, Items.NETHERITE_SCRAP, 900);
        add(M, Items.NETHERITE_INGOT, 4000);
        add(M, Items.ANCIENT_DEBRIS, 1000);
        // blocs : exactement 9× l'unité → aucun aller-retour d'artisanat rentable
        add(M, Items.COAL_BLOCK, 72);
        add(M, Items.COPPER_BLOCK, 90);
        add(M, Items.IRON_BLOCK, 216);
        add(M, Items.GOLD_BLOCK, 324);
        add(M, Items.REDSTONE_BLOCK, 108);
        add(M, Items.LAPIS_BLOCK, 144);
        add(M, Items.DIAMOND_BLOCK, 1800);
        add(M, Items.EMERALD_BLOCK, 216);
        add(M, Items.AMETHYST_BLOCK, 120);
        add(M, Items.QUARTZ_BLOCK, 72);
        add(M, Items.NETHERITE_BLOCK, 36000);
        add(M, Items.STONE, 4);
        add(M, Items.COBBLESTONE, 4);
        add(M, Items.DEEPSLATE, 5);
        add(M, Items.OBSIDIAN, 60);
        add(M, Items.TORCH, 4);
        add(M, Items.FLINT_AND_STEEL, 40);
        add(M, Items.STONE_PICKAXE, 20);
        add(M, Items.IRON_PICKAXE, 90);
        add(M, Items.GOLDEN_PICKAXE, 60);
        add(M, Items.DIAMOND_PICKAXE, 700);
        add(M, Items.IRON_SHOVEL, 60);
        add(M, Items.IRON_AXE, 90);
        add(M, HarborBlocks.ZIRCON_INGOT, 500);

        // ── 4 · PÊCHE ───────────────────────────────────────────────────
        final int P = CAT_PECHE;
        add(P, Items.COD, 8);
        add(P, Items.SALMON, 10);
        add(P, Items.TROPICAL_FISH, 40);
        add(P, Items.PUFFERFISH, 35);
        add(P, Items.COOKED_COD, 14);
        add(P, Items.COOKED_SALMON, 16);
        add(P, Items.FISHING_ROD, 60);
        add(P, HarborBlocks.FISHING_NET_ITEM, 220);
        add(P, Items.NAUTILUS_SHELL, 300);
        add(P, Items.HEART_OF_THE_SEA, 2500);
        add(P, Items.TRIDENT, 1500);
        add(P, Items.INK_SAC, 6);
        add(P, Items.GLOW_INK_SAC, 30);
        add(P, Items.PRISMARINE_SHARD, 30);
        add(P, Items.PRISMARINE_CRYSTALS, 45);
        add(P, Items.PRISMARINE, 60);
        add(P, Items.DARK_PRISMARINE, 60);
        add(P, Items.SEA_LANTERN, 120);
        add(P, Items.SPONGE, 250);
        add(P, Items.WET_SPONGE, 200);
        add(P, Items.SEA_PICKLE, 25);
        add(P, Items.SEAGRASS, 4);
        add(P, Items.LILY_PAD, 8);
        add(P, Items.TUBE_CORAL, 40);
        add(P, Items.BRAIN_CORAL, 40);
        add(P, Items.BUBBLE_CORAL, 40);
        add(P, Items.FIRE_CORAL, 40);
        add(P, Items.HORN_CORAL, 40);
        add(P, Items.TUBE_CORAL_BLOCK, 90);
        add(P, Items.BRAIN_CORAL_BLOCK, 90);
        add(P, Items.COD_BUCKET, 90);
        add(P, Items.SALMON_BUCKET, 95);
        add(P, Items.TROPICAL_FISH_BUCKET, 150);
        add(P, Items.PUFFERFISH_BUCKET, 140);
        add(P, Items.AXOLOTL_BUCKET, 400);
        add(P, Items.TADPOLE_BUCKET, 120);
        add(P, Items.TURTLE_EGG, 200);
        add(P, Items.TURTLE_HELMET, 400);
        add(P, Items.OAK_BOAT, 30);
        add(P, Items.SPRUCE_BOAT, 30);
        add(P, Items.BAMBOO_RAFT, 30);
        add(P, Items.OAK_CHEST_BOAT, 60);

        // ── 5 · BUILDER ─────────────────────────────────────────────────
        // Catalogue bâtisseur : blocs de construction en volume. Calibrage sur
        // l'existant (STONE 4, OAK_PLANKS 4, OAK_LOG 6, GLOWSTONE 50,
        // SEA_LANTERN 120). GARDE-FOU artisanat : les bûches sont à 8 ⛃ pour
        // que « acheter la bûche → scier → revendre 4 planches (4×2) » soit au
        // mieux NUL, jamais gagnant — même logique que les blocs de minerai à
        // exactement 9× l'unité. Le clamp sell = buy − 1 reste structurel.
        final int B = CAT_BUILDER;
        // bois — toutes les essences (le chêne vit déjà en AGRICULTURE)
        add(B, Items.SPRUCE_LOG, 8);
        add(B, Items.BIRCH_LOG, 8);
        add(B, Items.JUNGLE_LOG, 8);
        add(B, Items.ACACIA_LOG, 8);
        add(B, Items.DARK_OAK_LOG, 8);
        add(B, Items.MANGROVE_LOG, 8);
        add(B, Items.CHERRY_LOG, 10);
        add(B, Items.CRIMSON_STEM, 12);
        add(B, Items.WARPED_STEM, 12);
        add(B, Items.SPRUCE_PLANKS, 4);
        add(B, Items.BIRCH_PLANKS, 4);
        add(B, Items.JUNGLE_PLANKS, 4);
        add(B, Items.ACACIA_PLANKS, 4);
        add(B, Items.DARK_OAK_PLANKS, 4);
        add(B, Items.MANGROVE_PLANKS, 4);
        add(B, Items.CHERRY_PLANKS, 5);
        add(B, Items.BAMBOO_PLANKS, 4);
        add(B, Items.CRIMSON_PLANKS, 5);
        add(B, Items.WARPED_PLANKS, 5);
        // pierres brutes & taillées
        add(B, Items.GRANITE, 4);
        add(B, Items.DIORITE, 4);
        add(B, Items.ANDESITE, 4);
        add(B, Items.POLISHED_GRANITE, 5);
        add(B, Items.POLISHED_DIORITE, 5);
        add(B, Items.POLISHED_ANDESITE, 5);
        add(B, Items.STONE_BRICKS, 5);
        add(B, Items.MOSSY_STONE_BRICKS, 8);
        add(B, Items.CHISELED_STONE_BRICKS, 8);
        add(B, Items.SMOOTH_STONE, 6);
        add(B, Items.POLISHED_DEEPSLATE, 6);
        add(B, Items.DEEPSLATE_BRICKS, 6);
        add(B, Items.DEEPSLATE_TILES, 6);
        add(B, Items.TUFF, 4);
        add(B, Items.CALCITE, 6);
        add(B, Items.DRIPSTONE_BLOCK, 6);
        add(B, Items.BLACKSTONE, 6);
        add(B, Items.POLISHED_BLACKSTONE, 8);
        add(B, Items.BASALT, 5);
        add(B, Items.SMOOTH_BASALT, 6);
        add(B, Items.NETHERRACK, 4);
        // briques & grès
        add(B, Items.BRICKS, 12);
        add(B, Items.MUD, 4);
        add(B, Items.PACKED_MUD, 5);
        add(B, Items.MUD_BRICKS, 8);
        add(B, Items.NETHER_BRICKS, 10);
        add(B, Items.RED_NETHER_BRICKS, 14);
        add(B, Items.PRISMARINE_BRICKS, 70);
        add(B, Items.SANDSTONE, 5);
        add(B, Items.SMOOTH_SANDSTONE, 6);
        add(B, Items.CUT_SANDSTONE, 6);
        add(B, Items.CHISELED_SANDSTONE, 8);
        add(B, Items.RED_SANDSTONE, 5);
        add(B, Items.CLAY, 12);
        // verre & teintés
        add(B, Items.GLASS, 6);
        add(B, Items.GLASS_PANE, 4);
        add(B, Items.TINTED_GLASS, 40);
        add(B, Items.WHITE_STAINED_GLASS, 8);
        add(B, Items.LIGHT_BLUE_STAINED_GLASS, 8);
        add(B, Items.CYAN_STAINED_GLASS, 8);
        add(B, Items.BLUE_STAINED_GLASS, 8);
        add(B, Items.GREEN_STAINED_GLASS, 8);
        add(B, Items.YELLOW_STAINED_GLASS, 8);
        add(B, Items.ORANGE_STAINED_GLASS, 8);
        add(B, Items.RED_STAINED_GLASS, 8);
        add(B, Items.BLACK_STAINED_GLASS, 8);
        // béton & terre cuite
        add(B, Items.WHITE_CONCRETE, 6);
        add(B, Items.LIGHT_GRAY_CONCRETE, 6);
        add(B, Items.GRAY_CONCRETE, 6);
        add(B, Items.BLACK_CONCRETE, 6);
        add(B, Items.RED_CONCRETE, 6);
        add(B, Items.ORANGE_CONCRETE, 6);
        add(B, Items.YELLOW_CONCRETE, 6);
        add(B, Items.GREEN_CONCRETE, 6);
        add(B, Items.CYAN_CONCRETE, 6);
        add(B, Items.BLUE_CONCRETE, 6);
        add(B, Items.TERRACOTTA, 6);
        add(B, Items.WHITE_TERRACOTTA, 8);
        add(B, Items.RED_TERRACOTTA, 8);
        add(B, Items.CYAN_TERRACOTTA, 8);
        // lumières
        add(B, Items.LANTERN, 40);
        add(B, Items.SOUL_LANTERN, 60);
        add(B, Items.CANDLE, 25);
        add(B, Items.END_ROD, 90);
        add(B, Items.SHROOMLIGHT, 90);
        add(B, Items.OCHRE_FROGLIGHT, 250);
        add(B, Items.VERDANT_FROGLIGHT, 250);
        add(B, Items.PEARLESCENT_FROGLIGHT, 250);
        add(B, Items.CAMPFIRE, 45);
        add(B, Items.SOUL_CAMPFIRE, 60);
        // escaliers & dalles emblématiques
        add(B, Items.OAK_STAIRS, 4);
        add(B, Items.SPRUCE_STAIRS, 4);
        add(B, Items.DARK_OAK_STAIRS, 4);
        add(B, Items.STONE_BRICK_STAIRS, 5);
        add(B, Items.DEEPSLATE_BRICK_STAIRS, 6);
        add(B, Items.QUARTZ_STAIRS, 55);
        add(B, Items.OAK_SLAB, 4);
        add(B, Items.SPRUCE_SLAB, 4);
        add(B, Items.STONE_BRICK_SLAB, 4);
        add(B, Items.SMOOTH_STONE_SLAB, 5);
        add(B, Items.QUARTZ_SLAB, 26);
        // finitions du bâtisseur
        add(B, Items.SCAFFOLDING, 8);
        add(B, Items.LADDER, 5);
        add(B, Items.IRON_BARS, 12);
        add(B, Items.CHAIN, 15);
        add(B, Items.FLOWER_POT, 10);
        add(B, Items.ITEM_FRAME, 20);
        add(B, Items.ARMOR_STAND, 30);
        add(B, Items.PAINTING, 20);
        add(B, Items.BOOKSHELF, 60);
        add(B, Items.LECTERN, 45);
        add(B, Items.WHITE_WOOL, 10);

        // ── 6 · ÉQUIPEMENT ──────────────────────────────────────────────
        // Armes et accessoires du mod. Prix élevés : ce rayon est un puits à Or
        // de fin de boucle, pas une alternative au craft. Les 10 amulettes ne
        // sont PAS vendues — elles portent toute la valeur du loot de donjon.
        final int E = CAT_EQUIPEMENT;
        // accessoires (les moins puissants seulement)
        addById(E, "lunettes_plongee", 1200);
        addById(E, "gants_ouvrier", 2500);
        addById(E, "gants_brutaux", 2500);
        addById(E, "ceinture_gabier", 3000);
        addById(E, "cape_albatros", 4000);
        addById(E, "anneau_gardien", 6000);
        addById(E, "anneau_vitalite", 8000);
        // arcs
        addById(E, "bone_bow", 900);
        addById(E, "tide_bow", 3200);
        addById(E, "spotter_bow", 4500);
        // pistolets
        addById(E, "lead_pistol", 2600);
        addById(E, "venom_pistol", 3800);
        addById(E, "incendiary_pistol", 4200);
        addById(E, "harpoon_pistol", 4800);
        addById(E, "squid_bomb", 260);
        // mêlée : le palier fer s'achète, zircon et sphène se méritent au craft
        addById(E, "iron_warhammer", 2200);
        addById(E, "iron_spear", 1800);
        addById(E, "leather_whip", 1500);
    }

    /**
     * PREUVE DE L'INVARIANT, rejouée à chaque démarrage : aucun article ne doit
     * pouvoir se revendre au moins aussi cher qu'il s'achète. Un article fautif
     * est RETIRÉ du catalogue (mieux vaut un trou qu'une machine à CoinZ).
     */
    private static void verifyMargins() {
        int bad = 0;
        double worst = 0;   // pire ratio vente/achat constaté
        double best = 1;
        for (int i = CATALOG.size() - 1; i >= 0; i--) {
            Entry e = CATALOG.get(i);
            if (e.sell() >= e.buy() || e.sell() < 1) {
                Harbor.LOGGER.error("Harbor — Shop : marge invalide sur {} (achat {}, vente {}) → article retiré",
                        Registries.ITEM.getId(e.item()), e.buy(), e.sell());
                CATALOG.remove(i);
                bad++;
                continue;
            }
            double r = e.sell() / (double) e.buy();
            if (r > worst) worst = r;
            if (r < best) best = r;
        }
        int[] perCat = new int[CATEGORIES.length];
        for (Entry e : CATALOG) perCat[e.cat()]++;
        StringBuilder cats = new StringBuilder();
        for (int c = 0; c < CATEGORIES.length; c++) {
            if (c > 0) cats.append(", ");
            cats.append(perCat[c]).append(' ').append(CATEGORIES[c].toLowerCase());
        }
        Harbor.LOGGER.info("Harbor — Shop : {} article(s) [{}] — ratio vente/achat {}%..{}% ({} rejet(s)).",
                CATALOG.size(), cats, Math.round(best * 100), Math.round(worst * 100), bad);
    }
}
