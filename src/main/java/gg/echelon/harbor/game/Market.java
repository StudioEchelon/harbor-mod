package gg.echelon.harbor.game;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.network.MarketDataPayload;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.StringNbtReader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;
import net.minecraft.world.World;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import gg.echelon.harbor.util.SafeIO;

/**
 * HarborOS — marché de survie. Boutique aux prix VIVANTS (ils suivent la
 * météo marine : tempête = armes en solde, mer calme = matériaux bradés) +
 * petites annonces entre joueurs (HDV), persistées. Monnaie : émeraudes.
 */
public final class Market {

    public record Entry(ItemStack stack, int basePrice, int category) {}

    public static final String[] CATEGORIES = {"FARM", "MINERAIS", "ARMES", "BLOCS", "VIVRES", "PLORTS"};
    public static final List<Entry> CATALOG = new ArrayList<>();

    public static final class Listing {
        public int id;
        public UUID seller;
        public String sellerName;
        public ItemStack stack;
        public int price;
    }

    /** une ligne d'historique : ce que CE joueur a acheté à l'HDV. */
    public static final class Purchase {
        public ItemStack stack;
        public int price;
        public String seller;
    }

    private static final List<Listing> LISTINGS = new ArrayList<>();
    private static final Map<UUID, Integer> CREDITS = new HashMap<>();
    /** derniers achats HDV par joueur (le plus récent en tête), borné. */
    private static final Map<UUID, List<Purchase>> HISTORY = new HashMap<>();
    private static final int MAX_HISTORY = 24;

    public static int credits(UUID id) { return CREDITS.getOrDefault(id, 0); }
    public static void giveCredits(UUID id, int amount) { CREDITS.merge(id, amount, Integer::sum); }
    public static boolean spendCredits(UUID id, int amount) {
        int c = credits(id);
        if (c < amount) return false;
        CREDITS.put(id, c - amount);
        return true;
    }
    private static int nextId = 1;
    private static MinecraftServer server;
    private static final int MAX_LISTINGS_PER_PLAYER = 4;
    /** plafond d'annonces simultanées PAR bot (l'HDV ne doit pas être noyé). */
    private static final int MAX_LISTINGS_PER_BOT = 2;

    private Market() {}

    /**
     * PUBLIE une annonce HDV au nom d'un FAUX JOUEUR (bot) — sans
     * {@link ServerPlayerEntity} : on n'a que son UUID + pseudo. Réutilise la
     * même structure {@link Listing} que les vrais joueurs (donc achetable
     * normalement, le crédit ira sur l'UUID du bot). Bornée par
     * {@link #MAX_LISTINGS_PER_BOT}. Rend {@code true} si l'annonce est passée.
     */
    public static boolean publishAsBot(UUID seller, String sellerName, ItemStack stack, int price) {
        if (server == null || stack == null || stack.isEmpty()) return false;
        long mine = LISTINGS.stream().filter(l -> l.seller.equals(seller)).count();
        if (mine >= MAX_LISTINGS_PER_BOT) return false;
        Listing l = new Listing();
        l.id = nextId++;
        l.seller = seller;
        l.sellerName = sellerName;
        l.stack = stack.copy();
        l.price = Math.max(1, Math.min(999, price));
        LISTINGS.add(l);
        save();
        return true;
    }

    public static void initCatalog() {
        CATALOG.clear();
        // 0 FARM
        CATALOG.add(new Entry(new ItemStack(Items.WHEAT_SEEDS, 8), 2, 0));
        CATALOG.add(new Entry(new ItemStack(Items.SUGAR_CANE, 6), 3, 0));
        CATALOG.add(new Entry(new ItemStack(Items.MELON_SEEDS, 4), 4, 0));
        CATALOG.add(new Entry(new ItemStack(Items.PUMPKIN_SEEDS, 4), 4, 0));
        CATALOG.add(new Entry(new ItemStack(Items.BONE_MEAL, 12), 5, 0));
        CATALOG.add(new Entry(new ItemStack(Items.KELP, 8), 2, 0));
        CATALOG.add(new Entry(new ItemStack(Items.DIRT, 16), 3, 0));
        // 1 MINERAIS
        CATALOG.add(new Entry(new ItemStack(Items.COAL, 8), 4, 1));
        CATALOG.add(new Entry(new ItemStack(Items.IRON_INGOT, 4), 6, 1));
        CATALOG.add(new Entry(new ItemStack(Items.COPPER_INGOT, 8), 4, 1));
        CATALOG.add(new Entry(new ItemStack(Items.SPYGLASS, 1), 22, 2));
        CATALOG.add(new Entry(new ItemStack(gg.echelon.harbor.HarborBlocks.CANTEEN, 1), 12, 4));
        CATALOG.add(new Entry(new ItemStack(gg.echelon.harbor.HarborBlocks.TREASURE_MAP, 1), 35, 4));
        CATALOG.add(new Entry(new ItemStack(gg.echelon.harbor.HarborBlocks.GOLDEN_TREASURE, 1), 220, 1));
        CATALOG.add(new Entry(new ItemStack(gg.echelon.harbor.HarborBlocks.BANANA_PALM_ITEM, 1), 14, 0));
        CATALOG.add(new Entry(new ItemStack(gg.echelon.harbor.HarborBlocks.BANANA, 4), 5, 4));
        CATALOG.add(new Entry(new ItemStack(Items.GOLD_INGOT, 3), 8, 1));
        CATALOG.add(new Entry(new ItemStack(Items.REDSTONE, 8), 5, 1));
        CATALOG.add(new Entry(new ItemStack(Items.LAPIS_LAZULI, 6), 5, 1));
        CATALOG.add(new Entry(new ItemStack(Items.DIAMOND, 1), 18, 1));
        // 2 ARMES & ÉQUIPEMENT
        CATALOG.add(new Entry(new ItemStack(Items.GUNPOWDER, 4), 5, 2));
        CATALOG.add(new Entry(new ItemStack(HarborBlocks.EXPLOSIVE_BARREL_ITEM, 1), 8, 2));
        CATALOG.add(new Entry(new ItemStack(HarborBlocks.RUM_BOTTLE, 2), 6, 2));
        CATALOG.add(new Entry(new ItemStack(HarborBlocks.HARPOON, 1), 12, 2));
        CATALOG.add(new Entry(new ItemStack(HarborBlocks.HARPOON_GUN, 1), 25, 2));
        CATALOG.add(new Entry(new ItemStack(HarborBlocks.TROMBLON, 1), 30, 2));
        CATALOG.add(new Entry(new ItemStack(HarborBlocks.PIRATE_PISTOL, 1), 22, 2));
        CATALOG.add(new Entry(new ItemStack(HarborBlocks.FLOAT_VEST, 1), 16, 2));
        // 3 BLOCS
        CATALOG.add(new Entry(new ItemStack(Items.OAK_PLANKS, 16), 2, 3));
        CATALOG.add(new Entry(new ItemStack(Items.OAK_LOG, 8), 3, 3));
        CATALOG.add(new Entry(new ItemStack(Items.GLASS, 8), 4, 3));
        CATALOG.add(new Entry(new ItemStack(Items.STONE, 16), 3, 3));
        CATALOG.add(new Entry(new ItemStack(Items.STRING, 6), 3, 3));
        CATALOG.add(new Entry(new ItemStack(HarborBlocks.HELM_ITEM, 1), 20, 3));
        CATALOG.add(new Entry(new ItemStack(HarborBlocks.ANTENNA_ITEM, 1), 10, 3));
        // 4 VIVRES
        CATALOG.add(new Entry(new ItemStack(Items.BREAD, 6), 4, 4));
        CATALOG.add(new Entry(new ItemStack(Items.COD, 4), 3, 4));
        CATALOG.add(new Entry(new ItemStack(Items.COOKED_COD, 4), 5, 4));
        CATALOG.add(new Entry(new ItemStack(Items.GOLDEN_CARROT, 2), 8, 4));
        CATALOG.add(new Entry(new ItemStack(Items.MELON_SLICE, 8), 3, 4));
        // 5 PLORTS (marché aux plorts, palier 1) — les cartes servent de vitrine
        // des cours ; la VENTE passe par « VENDRE MAIN » (valeur fixe en Or,
        // voir sellHand + HarborRanch.plortSellValue). Prix d'achat > prix de
        // vente : aucun aller-retour rentable. Les plorts rares = Phase 2.
        CATALOG.add(new Entry(new ItemStack(gg.echelon.harbor.HarborRanch.PLORT_JELLY_PEARL, 1), 24, 5));
        CATALOG.add(new Entry(new ItemStack(gg.echelon.harbor.HarborRanch.PLORT_LANTERN_EGG, 1), 36, 5));
        CATALOG.add(new Entry(new ItemStack(gg.echelon.harbor.HarborRanch.PLORT_GLIMMER_SCALE, 1), 50, 5));
        // palier 2 « abyssal » (Phase 2) : ces plorts se VENDENT en émeraudes
        // (via sellHand), pas en Gold. Vitrine du cours seulement.
        CATALOG.add(new Entry(new ItemStack(gg.echelon.harbor.HarborRanch.PLORT_ABYSS_PEARL, 1), 120, 5));
        CATALOG.add(new Entry(new ItemStack(gg.echelon.harbor.HarborRanch.PLORT_VOID_SCALE, 1), 300, 5));
    }

    public static void init() {
        initCatalog();
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());

        // /hdv — ouvre l'ÉCRAN HÔTEL DE VENTE (le même modèle serveur que la
        // boutique du bloc ordinateur ; seule la vue client change).
        net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback.EVENT.register(
                (dispatcher, registry, env) -> {
                    dispatcher.register(net.minecraft.server.command.CommandManager.literal("hdv")
                            .executes(ctx -> {
                                ServerPlayerEntity pl = ctx.getSource().getPlayer();
                                if (pl == null) return 0;
                                openHdv(pl);
                                return 1;
                            }));
                    // alias historique : redirigé vers l'HÔTEL DE VENTE. L'ancien
                    // écran boutique n'achète plus rien (cf. buyShop) — la vente au
                    // serveur est passée dans /shop.
                    dispatcher.register(net.minecraft.server.command.CommandManager.literal("marche")
                            .executes(ctx -> {
                                ServerPlayerEntity pl = ctx.getSource().getPlayer();
                                if (pl == null) return 0;
                                openHdv(pl);
                                return 1;
                            }));
                });
    }

    // ── prix vivants (formule DÉTERMINISTE : le client affiche la même) ──
    public static int price(World world, int idx) {
        Entry e = CATALOG.get(idx);
        float energy = Waves.energy(world);
        float mult = 1f;
        if (e.category() == 2 && energy > 0.6f) mult = 0.70f;                          // tempête : armes -30 %
        if ((e.category() == 1 || e.category() == 3) && energy < 0.35f) mult = 0.75f;  // mer calme : minerais/blocs -25 %
        if ((e.category() == 0 || e.category() == 4) && world.isRaining()) mult = 1.30f;  // pluie : farm/vivres +30 %
        float wobble = 0.92f + 0.16f * (float) Math.sin(world.getTime() * 0.0004 + idx * 1.7);
        return Math.max(1, Math.round(e.basePrice() * mult * wobble));
    }

    public static int sellPrice(World world, int idx) {
        return Math.max(1, (int) (price(world, idx) * 0.4f));
    }

    // ── session ───────────────────────────────────────────────────────
    public static void open(ServerPlayerEntity pl) {
        sync(pl, false);
    }

    /** ouvre l'écran HÔTEL DE VENTE (même données, autre vue client). */
    public static void openHdv(ServerPlayerEntity pl) {
        sync(pl, true);
    }

    private static void sync(ServerPlayerEntity pl) { sync(pl, false); }

    private static void sync(ServerPlayerEntity pl, boolean hdv) {
        List<MarketDataPayload.Listing> out = new ArrayList<>();
        for (Listing l : LISTINGS) {
            out.add(new MarketDataPayload.Listing(l.id, l.stack.copy(), l.price, l.sellerName,
                    l.seller.equals(pl.getUuid())));
        }
        List<MarketDataPayload.Purchase> hist = new ArrayList<>();
        for (Purchase h : HISTORY.getOrDefault(pl.getUuid(), List.of())) {
            hist.add(new MarketDataPayload.Purchase(h.stack.copy(), h.price, h.seller));
        }
        ServerPlayNetworking.send(pl, new MarketDataPayload(out,
                CREDITS.getOrDefault(pl.getUuid(), 0), Gold.balance(pl.getUuid()), hist, hdv));
    }

    // ── actions ───────────────────────────────────────────────────────
    public static void action(ServerPlayerEntity pl, byte op, int a) { action(pl, op, a, 0); }

    public static void action(ServerPlayerEntity pl, byte op, int a, int b) {
        switch (op) {
            case 0 -> buyShop(pl, a);
            case 1 -> sellHand(pl);
            case 2 -> buyListing(pl, a);
            case 3 -> publishHand(pl, a);
            case 4 -> claim(pl);
            case 5 -> publishSlot(pl, a, b);
        }
        sync(pl);
    }

    /**
     * RETIRÉ — l'achat en boutique vit désormais dans {@link Shop} (/shop).
     *
     * <p>Ce catalogue-ci vendait des LOTS au prix du lot (16 planches pour 1 ⛃)
     * alors que {@link Shop} rachète à l'UNITÉ : la boucle « acheter ici →
     * revendre là-bas » rapportait jusqu'à +255 ⛃ par cycle sur le trésor doré,
     * soit une machine à imprimer de la monnaie. On ferme la porte plutôt que
     * de maintenir deux barèmes en cohérence.</p>
     */
    private static void buyShop(ServerPlayerEntity pl, int idx) {
        deny(pl, "La boutique a déménagé — utilise /shop.");
    }

    /** PONT ÉCONOMIQUE : 1 émeraude = 8 Or (le butin de donjon/île/épave
     *  finance enfin l'économie du raft). Rate fixe et raisonnable — les émeraudes
     *  ne sont pas rachetables en boutique, donc pas d'aller-retour exploitable. */
    public static final int EMERALD_TO_GOLD = 8;

    private static void sellHand(ServerPlayerEntity pl) {
        ItemStack hand = pl.getMainHandStack();
        if (hand.isEmpty()) return;
        if (hand.getItem() == HarborBlocks.ECHELONIUM) {
            int total = Math.round(12 * hand.getCount() * Ranks.sellBonus(pl.getUuid())
                    * EmeraldEnchants.treasurerBonus(pl));   // Trésorier (enchant Émeraude)
            Gold.add(pl.getUuid(), total);
            hand.setCount(0);
            ok(pl, "Echelonium vendu : " + total + " Gold.");
            return;
        }
        if (hand.getItem() == Items.EMERALD) {
            int total = Math.round(EMERALD_TO_GOLD * hand.getCount() * Ranks.sellBonus(pl.getUuid())
                    * EmeraldEnchants.treasurerBonus(pl));   // Trésorier (enchant Émeraude)
            Gold.add(pl.getUuid(), total);
            hand.setCount(0);
            ok(pl, "Émeraudes converties : " + total + " Gold.");
            return;
        }
        // PONT PLORTS RARES → ÉMERAUDES (Phase 2) : les plorts abyssaux se
        // paient en émeraudes (butin de haut niveau), reconvertibles en Or
        // via le pont émeraude→Or ci-dessus. Testé AVANT le barème Gold.
        int emVal = gg.echelon.harbor.HarborRanch.plortEmeraldValue(hand.getItem());
        if (emVal > 0) {
            int ems = emVal * hand.getCount();
            hand.setCount(0);
            pl.getInventory().offerOrDrop(new ItemStack(Items.EMERALD, ems));
            ok(pl, "Plorts abyssaux vendus : " + ems + " émeraudes.");
            return;
        }
        // MARCHÉ AUX PLORTS : valeur FIXE en Or (avant le barème catalogue,
        // pour ne pas retomber sur les 40 % du cours). C'est le débouché de la
        // boucle d'élevage : produire des plorts → les vendre → ré-investir.
        int plortVal = gg.echelon.harbor.HarborRanch.plortSellValue(hand.getItem());
        if (plortVal > 0) {
            int total = Math.round(plortVal * hand.getCount() * Ranks.sellBonus(pl.getUuid())
                    * Research.sellBonus(pl.getUuid()) * Prestige.sellBonus(pl.getUuid()));  // PHASE 5
            Gold.add(pl.getUuid(), total);
            hand.setCount(0);
            ok(pl, "Plorts vendus : " + total + " Gold.");
            return;
        }
        for (int i = 0; i < CATALOG.size(); i++) {
            Entry e = CATALOG.get(i);
            if (e.stack().getItem() == hand.getItem()) {
                int unit = Math.max(1, sellPrice(pl.getWorld(), i) / e.stack().getCount());
                int total = Math.round(unit * hand.getCount() * Ranks.sellBonus(pl.getUuid())
                        * EmeraldEnchants.treasurerBonus(pl)                                  // Trésorier (enchant Émeraude)
                        * Research.sellBonus(pl.getUuid()) * Prestige.sellBonus(pl.getUuid())); // PHASE 5
                Gold.add(pl.getUuid(), total);
                hand.setCount(0);
                ok(pl, "Vendu pour " + total + " Gold.");
                return;
            }
        }
        deny(pl, "HarborOS n'achète pas cet objet.");
    }

    private static void buyListing(ServerPlayerEntity pl, int id) {
        Listing found = null;
        for (Listing l : LISTINGS) if (l.id == id) { found = l; break; }
        if (found == null) return;
        if (found.seller.equals(pl.getUuid())) {
            // retirer sa propre annonce
            LISTINGS.remove(found);
            if (!pl.giveItemStack(found.stack)) pl.dropItem(found.stack, false);
            ok(pl, "Annonce retirée.");
            save();
            return;
        }
        // HDV payé en Or (monnaie de jeu — distincte du CoinZ de la boutique web) :
        // débit atomique de l'acheteur.
        if (!Gold.trySpend(pl.getUuid(), found.price)) {
            deny(pl, "Pas assez d'Or (" + found.price + " requis).");
            return;
        }
        LISTINGS.remove(found);
        // historique d'achat (« Mes achats » côté HDV) — copié AVANT la remise,
        // giveItemStack pouvant vider la pile en la fusionnant dans l'inventaire.
        Purchase h = new Purchase();
        h.stack = found.stack.copy();
        h.price = found.price;
        h.seller = found.sellerName;
        List<Purchase> mine = HISTORY.computeIfAbsent(pl.getUuid(), k -> new ArrayList<>());
        mine.add(0, h);
        while (mine.size() > MAX_HISTORY) mine.remove(mine.size() - 1);
        if (!pl.giveItemStack(found.stack)) pl.dropItem(found.stack, false);
        // le vendeur (vrai joueur OU bot, via son UUID) est crédité DIRECTEMENT en Gold.
        Gold.add(found.seller, found.price);
        ServerPlayerEntity seller = server.getPlayerManager().getPlayer(found.seller);
        if (seller != null) {
            Notify.info(seller, Text.literal("§a🖥 HarborOS : ton annonce s'est vendue ! §7(+"
                    + found.price + " Or)"));
        }
        ok(pl, "Acheté à " + found.sellerName + ".");
        save();
    }

    private static void publishHand(ServerPlayerEntity pl, int askedPrice) {
        publish(pl, pl.getMainHandStack(), askedPrice, "Prends l'objet à vendre en main.");
    }

    /**
     * HDV : publie l'objet d'un SLOT d'inventaire choisi à l'écran (0..40, mêmes
     * index que {@code PlayerInventory}). Passe par le même {@link #publish}
     * que la main — un seul chemin de persistance, un seul plafond d'annonces.
     */
    private static void publishSlot(ServerPlayerEntity pl, int slot, int askedPrice) {
        if (slot < 0 || slot >= pl.getInventory().size()) { deny(pl, "Slot invalide."); return; }
        publish(pl, pl.getInventory().getStack(slot), askedPrice, "Ce slot est vide.");
    }

    /** cœur commun de la mise en vente : {@code src} est VIDÉ si l'annonce passe. */
    private static void publish(ServerPlayerEntity pl, ItemStack src, int askedPrice, String emptyMsg) {
        if (src == null || src.isEmpty()) { deny(pl, emptyMsg); return; }
        long mine = LISTINGS.stream().filter(l -> l.seller.equals(pl.getUuid())).count();
        if (mine >= MAX_LISTINGS_PER_PLAYER) { deny(pl, "Max " + MAX_LISTINGS_PER_PLAYER + " annonces."); return; }
        int p = Math.max(1, Math.min(999, askedPrice));
        Listing l = new Listing();
        l.id = nextId++;
        l.seller = pl.getUuid();
        l.sellerName = pl.getGameProfile().getName();
        l.stack = src.copy();
        l.price = p;
        LISTINGS.add(l);
        src.setCount(0);
        ok(pl, "Annonce publiée : " + p + " Gold.");
        save();
    }

    private static void claim(ServerPlayerEntity pl) {
        int c = CREDITS.getOrDefault(pl.getUuid(), 0);
        if (c <= 0) return;
        CREDITS.remove(pl.getUuid());
        ItemStack em = new ItemStack(Items.EMERALD, c);
        if (!pl.giveItemStack(em)) pl.dropItem(em, false);
        ok(pl, c + " émeraudes réclamées.");
        save();
    }

    private static boolean takeEmeralds(ServerPlayerEntity pl, int count) {
        int have = 0;
        for (int i = 0; i < pl.getInventory().size(); i++) {
            if (pl.getInventory().getStack(i).getItem() == Items.EMERALD) have += pl.getInventory().getStack(i).getCount();
        }
        if (have < count) return false;
        int left = count;
        for (int i = 0; i < pl.getInventory().size() && left > 0; i++) {
            ItemStack s = pl.getInventory().getStack(i);
            if (s.getItem() == Items.EMERALD) {
                int take = Math.min(left, s.getCount());
                s.decrement(take);
                left -= take;
            }
        }
        return true;
    }

    private static void ok(ServerPlayerEntity pl, String msg) {
        pl.sendMessage(Text.literal("§a🖥 " + msg), true);
        pl.getWorld().playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_NOTE_BLOCK_BIT.value(),
                SoundCategory.PLAYERS, 0.6f, 1.8f);
    }

    private static void deny(ServerPlayerEntity pl, String msg) {
        pl.sendMessage(Text.literal("§c🖥 " + msg), true);
        pl.getWorld().playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_NOTE_BLOCK_BASS.value(),
                SoundCategory.PLAYERS, 0.6f, 0.7f);
    }

    // ── persistance ───────────────────────────────────────────────────
    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_market.json");
    }

    private static void save() {
        if (server == null) return;
        try {
            JsonObject root = new JsonObject();
            root.addProperty("nextId", nextId);
            JsonArray arr = new JsonArray();
            for (Listing l : LISTINGS) {
                JsonObject o = new JsonObject();
                o.addProperty("id", l.id);
                o.addProperty("seller", l.seller.toString());
                o.addProperty("sellerName", l.sellerName);
                o.addProperty("price", l.price);
                var nbt = l.stack.encode(server.getRegistryManager());
                o.addProperty("item", nbt.toString());
                arr.add(o);
            }
            root.add("listings", arr);
            JsonObject cr = new JsonObject();
            for (var e : CREDITS.entrySet()) cr.addProperty(e.getKey().toString(), e.getValue());
            root.add("credits", cr);
            // historique d'achats HDV (borné à MAX_HISTORY par joueur)
            JsonObject hist = new JsonObject();
            for (var e : HISTORY.entrySet()) {
                JsonArray ha = new JsonArray();
                for (Purchase h : e.getValue()) {
                    JsonObject o = new JsonObject();
                    o.addProperty("price", h.price);
                    o.addProperty("seller", h.seller);
                    o.addProperty("item", h.stack.encode(server.getRegistryManager()).toString());
                    ha.add(o);
                }
                hist.add(e.getKey().toString(), ha);
            }
            root.add("history", hist);
            SafeIO.writeString(file(), root.toString());
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde marché impossible", e);
        }
    }

    private static void load() {
        LISTINGS.clear();
        CREDITS.clear();
        HISTORY.clear();
        nextId = 1;
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            nextId = root.get("nextId").getAsInt();
            for (var el : root.getAsJsonArray("listings")) {
                JsonObject o = el.getAsJsonObject();
                Listing l = new Listing();
                l.id = o.get("id").getAsInt();
                l.seller = UUID.fromString(o.get("seller").getAsString());
                l.sellerName = o.get("sellerName").getAsString();
                l.price = o.get("price").getAsInt();
                NbtCompound nbt = StringNbtReader.parse(o.get("item").getAsString());
                var stack = ItemStack.fromNbt(server.getRegistryManager(), nbt);
                if (stack.isEmpty()) continue;
                l.stack = stack.get();
                LISTINGS.add(l);
            }
            JsonObject cr = root.getAsJsonObject("credits");
            for (String k : cr.keySet()) CREDITS.put(UUID.fromString(k), cr.get(k).getAsInt());
            // historique : facultatif (absent des sauvegardes antérieures)
            if (root.has("history")) {
                JsonObject hist = root.getAsJsonObject("history");
                for (String k : hist.keySet()) {
                    List<Purchase> out = new ArrayList<>();
                    for (var el : hist.getAsJsonArray(k)) {
                        JsonObject o = el.getAsJsonObject();
                        var st = ItemStack.fromNbt(server.getRegistryManager(),
                                StringNbtReader.parse(o.get("item").getAsString()));
                        if (st.isEmpty()) continue;
                        Purchase h = new Purchase();
                        h.stack = st.get();
                        h.price = o.get("price").getAsInt();
                        h.seller = o.get("seller").getAsString();
                        out.add(h);
                    }
                    if (!out.isEmpty()) HISTORY.put(UUID.fromString(k), out);
                }
            }
            Harbor.LOGGER.info("Harbor — marché : {} annonce(s).", LISTINGS.size());
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement marché impossible", e);
        }
    }
}
