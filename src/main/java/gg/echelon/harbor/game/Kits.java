package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.game.perms.Perms;
import gg.echelon.harbor.game.perms.PermNodes;
import gg.echelon.harbor.network.KitClaimPayload;
import gg.echelon.harbor.network.KitManagePayload;
import gg.echelon.harbor.network.KitSavePayload;
import gg.echelon.harbor.network.KitsDataPayload;
import gg.echelon.harbor.screen.KitEditOpenData;
import gg.echelon.harbor.screen.KitEditScreenHandler;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.fabric.api.screenhandler.v1.ExtendedScreenHandlerFactory;
import net.fabricmc.fabric.api.screenhandler.v1.ExtendedScreenHandlerType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.inventory.Inventory;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtList;
import net.minecraft.nbt.NbtSizeTracker;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.HoverEvent;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.WorldSavePath;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;
import gg.echelon.harbor.util.SafeIO;

/**
 * KITS Essentials, version marin. Les kits ne sont PLUS codés en dur : ils sont
 * ÉDITABLES en jeu (interface staff) et PERSISTÉS. Chaque kit a un COOLDOWN par
 * joueur, une description, et éventuellement une PERMISSION requise.
 *
 * <p>Deux fichiers dans le dossier du monde :
 * <ul>
 *   <li>{@code harbor_kits.json} — les cooldowns par joueur (format historique
 *       INCHANGÉ : migration douce, rien à convertir) ;</li>
 *   <li>{@code harbor_kitdefs.nbt} — les DÉFINITIONS de kits (items sérialisés
 *       en NBT via le registre, comme les tombes). Semé au premier lancement
 *       avec les trois kits par défaut (marin / vivres / outils), éditable et
 *       supprimable ensuite.</li>
 * </ul>
 *
 * <p>Commandes staff (perm {@link PermNodes#KIT_MANAGE}) : {@code /kit create},
 * {@code /kit edit}, {@code /kit delete}, {@code /kit setcooldown},
 * {@code /kit setdesc}. Joueurs : {@code /kit <nom>} (réclame), {@code /kits}
 * (caisse). Le serveur re-vérifie TOUT à chaque écriture.
 */
public final class Kits {

    /** DÉFINITION d'un kit — sérialisable, éditable en jeu. */
    public static final class KitDef {
        public String name;
        public String desc;
        public long cooldownSec;
        /** permission requise pour réclamer ("" = aucune, ouvert à tous). */
        public String permission;
        public final List<ItemStack> items = new ArrayList<>();

        public KitDef(String name, String desc, long cooldownSec, String permission) {
            this.name = name;
            this.desc = desc;
            this.cooldownSec = cooldownSec;
            this.permission = permission == null ? "" : permission;
        }
    }

    /** bornes de sécurité : pas d'explosion de fichiers/paquets. */
    public static final int MAX_KITS = 64;
    /** taille de la grille de l'éditeur (9×3). */
    public static final int MAX_ITEMS = KitEditScreenHandler.COLS * KitEditScreenHandler.ROWS;

    /** définitions de kits (id minuscule → def). */
    private static final Map<String, KitDef> DEFS = new LinkedHashMap<>();
    /** derniers usages : joueur → (kit → epoch ms). */
    private static final Map<UUID, Map<String, Long>> USED = new java.util.HashMap<>();

    /** type de ScreenHandler de l'éditeur (câblage client dans HarborChestsClient). */
    public static ExtendedScreenHandlerType<KitEditScreenHandler, KitEditOpenData> KIT_EDIT_HANDLER;

    private static MinecraftServer server;

    private Kits() {}

    /** Ids des kits disponibles, pour l'autocomplétion. */
    public static java.util.List<String> getKitNames() {
        return new java.util.ArrayList<>(DEFS.keySet());
    }

    /** contenu par défaut (premier lancement, si aucune définition sur disque). */
    private static void seedDefaults() {
        DEFS.clear();
        KitDef marin = new KitDef("marin", "De quoi survivre au large", 24 * 3600, "");
        marin.items.add(new ItemStack(Items.OAK_PLANKS, 32));
        marin.items.add(new ItemStack(Items.COOKED_COD, 8));
        marin.items.add(new ItemStack(Items.WOODEN_SWORD));
        marin.items.add(new ItemStack(Items.WOODEN_AXE));
        marin.items.add(new ItemStack(Items.FISHING_ROD));
        marin.items.add(new ItemStack(Items.TORCH, 16));
        DEFS.put(marin.name, marin);

        KitDef vivres = new KitDef("vivres", "Un panier de nourriture", 3600, "");
        vivres.items.add(new ItemStack(Items.BREAD, 16));
        vivres.items.add(new ItemStack(Items.COOKED_SALMON, 8));
        vivres.items.add(new ItemStack(Items.POTATO, 8));
        DEFS.put(vivres.name, vivres);

        KitDef outils = new KitDef("outils", "Outils en fer", 12 * 3600, "");
        outils.items.add(new ItemStack(Items.IRON_PICKAXE));
        outils.items.add(new ItemStack(Items.IRON_AXE));
        outils.items.add(new ItemStack(Items.IRON_SHOVEL));
        outils.items.add(new ItemStack(Items.SHEARS));
        DEFS.put(outils.name, outils);

        seedPremiumKits();
    }

    /**
     * KITS PREMIUM (grades boutique vip / vip_plus — cf. PremiumShop). Créés
     * s'ils MANQUENT, y compris sur un monde existant (le seed normal ne tourne
     * qu'au premier lancement). Contenu volontairement correct sans être pété —
     * le staff ajuste ensuite via l'éditeur ({@code /kit edit vip}). Renvoie
     * true si quelque chose a été créé.
     */
    private static boolean seedPremiumKits() {
        boolean changed = false;
        if (!DEFS.containsKey("founder") && DEFS.size() < MAX_KITS) {
            // FOUNDER : kit SYMBOLIQUE (soutien mensuel, pas un avantage) —
            // du pain, un peu d'xp et des fusées pour parader. Zéro combat.
            KitDef founder = new KitDef("founder", "Le clin d'œil du Founder", 24 * 3600, "harbor.kit.founder");
            founder.items.add(new ItemStack(Items.BREAD, 8));
            founder.items.add(new ItemStack(Items.EXPERIENCE_BOTTLE, 4));
            founder.items.add(new ItemStack(Items.FIREWORK_ROCKET, 3));
            DEFS.put(founder.name, founder);
            changed = true;
        }
        if (!DEFS.containsKey("vip") && DEFS.size() < MAX_KITS) {
            KitDef vip = new KitDef("vip", "Le coup de pouce du VIP", 24 * 3600, "harbor.kit.vip");
            vip.items.add(new ItemStack(Items.IRON_SWORD));
            vip.items.add(new ItemStack(Items.IRON_PICKAXE));
            vip.items.add(new ItemStack(Items.COOKED_BEEF, 16));
            vip.items.add(new ItemStack(Items.GOLDEN_APPLE, 2));
            vip.items.add(new ItemStack(Items.EXPERIENCE_BOTTLE, 8));
            vip.items.add(new ItemStack(Items.IRON_INGOT, 16));
            DEFS.put(vip.name, vip);
            changed = true;
        }
        if (!DEFS.containsKey("vip_plus") && DEFS.size() < MAX_KITS) {
            KitDef vp = new KitDef("vip_plus", "Le grand large du VIP+", 24 * 3600, "harbor.kit.vip_plus");
            vp.items.add(new ItemStack(Items.DIAMOND_SWORD));
            vp.items.add(new ItemStack(Items.DIAMOND_PICKAXE));
            vp.items.add(new ItemStack(Items.COOKED_BEEF, 32));
            vp.items.add(new ItemStack(Items.GOLDEN_APPLE, 4));
            vp.items.add(new ItemStack(Items.EXPERIENCE_BOTTLE, 16));
            vp.items.add(new ItemStack(Items.DIAMOND, 8));
            vp.items.add(new ItemStack(Items.ENDER_PEARL, 4));
            DEFS.put(vp.name, vp);
            changed = true;
        }
        return changed;
    }

    public static void init() {
        // ── type de ScreenHandler de l'éditeur ────────────────────────
        KIT_EDIT_HANDLER = Registry.register(Registries.SCREEN_HANDLER,
                Identifier.of(Harbor.MOD_ID, "kit_edit"),
                new ExtendedScreenHandlerType<>(KitEditScreenHandler::new,
                        KitEditOpenData.PACKET_CODEC));

        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> { save(); saveDefs(); });

        // réseau UI « caisse de ravitaillement »
        PayloadTypeRegistry.playS2C().register(KitsDataPayload.ID, KitsDataPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(KitClaimPayload.ID, KitClaimPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(KitSavePayload.ID, KitSavePayload.CODEC);
        PayloadTypeRegistry.playC2S().register(KitManagePayload.ID, KitManagePayload.CODEC);

        ServerPlayNetworking.registerGlobalReceiver(KitClaimPayload.ID, (payload, ctx) ->
                ctx.player().server.execute(() -> {
                    ServerPlayerEntity pl = ctx.player();
                    // le serveur re-vérifie tout (kit existant + cooldown) — jamais confiance au client
                    boolean bypass = Perms.has(pl, PermNodes.KIT_BYPASS);
                    claim(pl, payload.name(), bypass);
                    sendData(pl);   // rafraîchit les anneaux de cooldown de la caisse
                }));

        // gestion : ouvrir l'éditeur / supprimer (staff)
        ServerPlayNetworking.registerGlobalReceiver(KitManagePayload.ID, (payload, ctx) ->
                ctx.player().server.execute(() -> {
                    ServerPlayerEntity pl = ctx.player();
                    if (!Perms.has(pl, PermNodes.KIT_MANAGE)) {
                        pl.sendMessage(Text.translatable("message.harbor.kit_no_perm"), true);
                        return;
                    }
                    switch (payload.op()) {
                        case 1 -> openEditor(pl, payload.name());
                        case 2 -> {
                            if (deleteKit(payload.name())) {
                                pl.sendMessage(Text.translatable("message.harbor.kit_deleted", payload.name()), true);
                            }
                            sendData(pl);
                        }
                        default -> {}
                    }
                }));

        // enregistrement de l'éditeur : lit les items du tampon du ScreenHandler
        ServerPlayNetworking.registerGlobalReceiver(KitSavePayload.ID, (payload, ctx) ->
                ctx.player().server.execute(() -> handleSave(ctx.player(), payload)));

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            // /kits et /kit (sans argument) ouvrent la caisse ; /kit <nom> réclame en direct
            dispatcher.register(literal("kits").executes(ctx -> open(ctx.getSource().getPlayer())));

            var kit = literal("kit")
                    .executes(ctx -> open(ctx.getSource().getPlayer()));

            // ── sous-commandes staff (gate harbor.kit.manage) ─────────
            kit.then(literal("create").requires(Perms.req(PermNodes.KIT_MANAGE))
                    .then(argument("nom", StringArgumentType.word())
                            .executes(ctx -> cmdCreate(ctx.getSource().getPlayer(),
                                    StringArgumentType.getString(ctx, "nom")))));
            kit.then(literal("edit").requires(Perms.req(PermNodes.KIT_MANAGE))
                    .then(argument("nom", StringArgumentType.word()).suggests(Suggest.KITS)
                            .executes(ctx -> cmdEdit(ctx.getSource().getPlayer(),
                                    StringArgumentType.getString(ctx, "nom")))));
            kit.then(literal("delete").requires(Perms.req(PermNodes.KIT_MANAGE))
                    .then(argument("nom", StringArgumentType.word()).suggests(Suggest.KITS)
                            .executes(ctx -> cmdDelete(ctx.getSource().getPlayer(),
                                    StringArgumentType.getString(ctx, "nom")))));
            kit.then(literal("setcooldown").requires(Perms.req(PermNodes.KIT_MANAGE))
                    .then(argument("nom", StringArgumentType.word()).suggests(Suggest.KITS)
                            .then(argument("secondes", IntegerArgumentType.integer(0))
                                    .executes(ctx -> cmdSetCooldown(ctx.getSource().getPlayer(),
                                            StringArgumentType.getString(ctx, "nom"),
                                            IntegerArgumentType.getInteger(ctx, "secondes"))))));
            kit.then(literal("setdesc").requires(Perms.req(PermNodes.KIT_MANAGE))
                    .then(argument("nom", StringArgumentType.word()).suggests(Suggest.KITS)
                            .then(argument("texte", StringArgumentType.greedyString())
                                    .executes(ctx -> cmdSetDesc(ctx.getSource().getPlayer(),
                                            StringArgumentType.getString(ctx, "nom"),
                                            StringArgumentType.getString(ctx, "texte"))))));

            // ── /kit <nom> : réclamer (joueur) ────────────────────────
            kit.then(argument("nom", StringArgumentType.word())
                    .suggests(Suggest.KITS)
                    .executes(ctx -> claim(ctx.getSource().getPlayer(),
                            StringArgumentType.getString(ctx, "nom"),
                            Perms.has(ctx.getSource().getPlayer(), PermNodes.KIT_BYPASS))));

            dispatcher.register(kit);
        });
    }

    // ── commandes staff ────────────────────────────────────────────────
    private static int cmdCreate(ServerPlayerEntity pl, String name) {
        if (pl == null) return 0;
        name = name.toLowerCase();
        if (DEFS.containsKey(name)) {
            Notify.action(pl, Text.translatable("message.harbor.kit_exists", name));
            openEditor(pl, name);
            return 1;
        }
        if (DEFS.size() >= MAX_KITS) {
            Notify.action(pl, Text.translatable("message.harbor.kit_limit", MAX_KITS));
            return 0;
        }
        DEFS.put(name, new KitDef(name, "", 3600, ""));
        saveDefs();
        openEditor(pl, name);
        return 1;
    }

    private static int cmdEdit(ServerPlayerEntity pl, String name) {
        if (pl == null) return 0;
        if (!DEFS.containsKey(name.toLowerCase())) {
            Notify.action(pl, Text.translatable("message.harbor.kit_unknown", name));
            return 0;
        }
        openEditor(pl, name.toLowerCase());
        return 1;
    }

    private static int cmdDelete(ServerPlayerEntity pl, String name) {
        if (pl == null) return 0;
        if (deleteKit(name)) {
            Notify.action(pl, Text.translatable("message.harbor.kit_deleted", name.toLowerCase()));
            return 1;
        }
        Notify.action(pl, Text.translatable("message.harbor.kit_unknown", name));
        return 0;
    }

    private static int cmdSetCooldown(ServerPlayerEntity pl, String name, int sec) {
        KitDef d = DEFS.get(name.toLowerCase());
        if (d == null) { Notify.action(pl, Text.translatable("message.harbor.kit_unknown", name)); return 0; }
        d.cooldownSec = sec;
        saveDefs();
        Notify.action(pl, Text.translatable("message.harbor.kit_saved", d.name));
        return 1;
    }

    private static int cmdSetDesc(ServerPlayerEntity pl, String name, String text) {
        KitDef d = DEFS.get(name.toLowerCase());
        if (d == null) { Notify.action(pl, Text.translatable("message.harbor.kit_unknown", name)); return 0; }
        d.desc = text;
        saveDefs();
        Notify.action(pl, Text.translatable("message.harbor.kit_saved", d.name));
        return 1;
    }

    private static boolean deleteKit(String name) {
        return DEFS.remove(name.toLowerCase()) != null && saveDefsReturn();
    }

    private static boolean saveDefsReturn() { saveDefs(); return true; }

    // ── éditeur GUI ─────────────────────────────────────────────────────
    /** ouvre l'éditeur du kit {@code name} (création à la volée si absent). */
    private static void openEditor(ServerPlayerEntity pl, String name) {
        if (pl == null) return;
        String id = name.toLowerCase();
        KitDef d = DEFS.get(id);
        // kit inconnu → def vierge (non enregistrée tant que le staff ne clique pas ENREGISTRER)
        final KitDef def = d != null ? d : new KitDef(id, "", 3600, "");

        // tampon pré-rempli avec une COPIE des items existants
        SimpleInventory buffer = new SimpleInventory(MAX_ITEMS);
        for (int i = 0; i < Math.min(def.items.size(), MAX_ITEMS); i++) {
            buffer.setStack(i, def.items.get(i).copy());
        }

        pl.openHandledScreen(new ExtendedScreenHandlerFactory<KitEditOpenData>() {
            @Override
            public KitEditOpenData getScreenOpeningData(ServerPlayerEntity player) {
                return new KitEditOpenData(def.name, def.desc, def.cooldownSec,
                        !def.permission.isEmpty());
            }

            @Override
            public Text getDisplayName() {
                return Text.translatable("harbor.ui.kitedit.title", def.name);
            }

            @Override
            public ScreenHandler createMenu(int syncId, PlayerInventory inv, PlayerEntity player) {
                return new KitEditScreenHandler(syncId, inv, buffer);
            }
        });
    }

    /** ENREGISTREMENT depuis l'éditeur : lit le tampon du ScreenHandler ouvert. */
    private static void handleSave(ServerPlayerEntity pl, KitSavePayload p) {
        if (pl == null) return;
        // re-vérification serveur (jamais confiance au client)
        if (!Perms.has(pl, PermNodes.KIT_MANAGE)) {
            pl.sendMessage(Text.translatable("message.harbor.kit_no_perm"), true);
            return;
        }
        if (!(pl.currentScreenHandler instanceof KitEditScreenHandler h)) return;

        String name = sanitize(p.name());
        if (name.isEmpty()) { pl.sendMessage(Text.translatable("message.harbor.kit_bad_name"), true); return; }

        boolean isNew = !DEFS.containsKey(name);
        if (isNew && DEFS.size() >= MAX_KITS) {
            pl.sendMessage(Text.translatable("message.harbor.kit_limit", MAX_KITS), true);
            return;
        }

        long cd = Math.max(0, p.cooldownSec());
        String perm = p.requirePerm() ? "harbor.kit." + name : "";
        KitDef def = new KitDef(name, p.desc() == null ? "" : p.desc(), cd, perm);

        // items = tampon du handler (source de vérité), stacks non vides recopiés
        Inventory buf = h.getBuffer();
        for (int i = 0; i < buf.size() && def.items.size() < MAX_ITEMS; i++) {
            ItemStack st = buf.getStack(i);
            if (!st.isEmpty()) def.items.add(st.copy());
        }

        DEFS.put(name, def);
        saveDefs();
        pl.sendMessage(Text.translatable("message.harbor.kit_saved", name), true);
        pl.playSoundToPlayer(SoundEvents.ENTITY_ITEM_PICKUP, SoundCategory.PLAYERS, 0.7f, 1.4f);
        // fermeture : onClosed du handler rend le tampon au staff (aucune perte)
        pl.closeHandledScreen();
    }

    /** nom de kit propre : minuscule, alphanumérique + tirets/underscores. */
    private static String sanitize(String s) {
        if (s == null) return "";
        return s.trim().toLowerCase().replaceAll("[^a-z0-9_\\-]", "");
    }

    /** ouvre la caisse de ravitaillement côté client (payload S2C). */
    private static int open(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        sendData(pl);
        return 1;
    }

    /** envoie l'état des kits (aperçu + cooldown restant par joueur). */
    private static void sendData(ServerPlayerEntity pl) {
        if (pl == null) return;
        long now = System.currentTimeMillis();
        List<KitsDataPayload.Entry> entries = new ArrayList<>();
        boolean bypass = Perms.has(pl, PermNodes.KIT_BYPASS);
        for (KitDef k : DEFS.values()) {
            long ready = bypass ? 0 : readyIn(pl.getUuid(), k, now);
            // permission du kit : indépendante du cooldown ET du bypass — c'est
            // exactement la règle re-vérifiée dans claim(), donc l'UI ne ment pas.
            boolean locked = !k.permission.isEmpty() && !Perms.has(pl, k.permission);
            entries.add(new KitsDataPayload.Entry(k.name, k.desc, k.cooldownSec, ready,
                    locked, List.copyOf(k.items)));
        }
        boolean canManage = Perms.has(pl, PermNodes.KIT_MANAGE);
        ServerPlayNetworking.send(pl, new KitsDataPayload(entries, canManage));
    }

    private static int claim(ServerPlayerEntity pl, String name, boolean bypass) {
        if (pl == null) return 0;
        name = name.toLowerCase();
        KitDef k = DEFS.get(name);
        if (k == null) {
            Notify.action(pl, Text.literal("§cKit « " + name + " » inconnu — §f/kits§c."));
            return 0;
        }
        // permission éventuelle du kit (indépendante du cooldown / du bypass)
        if (!k.permission.isEmpty() && !Perms.has(pl, k.permission)) {
            Notify.action(pl, Text.translatable("message.harbor.kit_locked", name));
            return 0;
        }
        long now = System.currentTimeMillis();
        long ready = bypass ? 0 : readyIn(pl.getUuid(), k, now);
        if (ready > 0) {
            Notify.action(pl, Text.literal("§cKit « " + name + " » de nouveau disponible dans " + human(ready) + "."));
            return 0;
        }
        for (ItemStack s : k.items) pl.giveItemStack(s.copy());
        if (!bypass) USED.computeIfAbsent(pl.getUuid(), x -> new java.util.HashMap<>()).put(name, now);
        save();
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.ENTITY_ITEM_PICKUP, SoundCategory.PLAYERS, 0.7f, 1.2f);
        Notify.info(pl, Text.literal("🎁 ").setStyle(Chat.style(0x5AE68C))
                .append(Text.literal("Kit « " + name + " » reçu !").setStyle(Chat.style(0xE8F5EC))));
        Notices.toast(pl, "🎁", "toast.harbor.kit", name, Notices.GREEN);
        Achievements.onKitClaimed(pl);
        return 1;
    }

    /** millisecondes restantes avant dispo, 0 si prêt. */
    private static long readyIn(UUID id, KitDef k, long now) {
        Map<String, Long> mine = USED.get(id);
        Long last = mine == null ? null : mine.get(k.name);
        if (last == null) return 0;
        long elapsed = now - last;
        // INTENDANCE (Lab.T_STEWARD) : cooldown effectif réduit de 5 → 30 %.
        // Point UNIQUE : claim() (validation) et sendData() (readyMs affiché)
        // passent tous deux par ici — le client reçoit le temps déjà réduit.
        long cd = (long) (k.cooldownSec * 1000L * Lab.kitCdMul(id));
        return elapsed >= cd ? 0 : cd - elapsed;
    }

    private static String human(long ms) {
        long s = ms / 1000;
        if (s < 60) return s + " s";
        if (s < 3600) return (s / 60) + " min";
        if (s < 86400) return (s / 3600) + " h";
        return (s / 86400) + " j";
    }

    // ── persistance des COOLDOWNS (harbor_kits.json — format historique) ─
    private static Path file() { return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_kits.json"); }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        for (var e : USED.entrySet()) {
            if (e.getValue().isEmpty()) continue;
            JsonObject o = new JsonObject();
            for (var ke : e.getValue().entrySet()) o.addProperty(ke.getKey(), ke.getValue());
            root.add(e.getKey().toString(), o);
        }
        try {
            SafeIO.writeString(file(), root.toString());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Sauvegarde kits impossible", ex);
        }
    }

    /** charge cooldowns (JSON) + définitions (NBT). */
    private static void load() {
        USED.clear();
        try {
            Path f = file();
            if (Files.exists(f)) {
                JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
                for (var e : root.entrySet()) {
                    Map<String, Long> mine = new java.util.HashMap<>();
                    JsonObject o = e.getValue().getAsJsonObject();
                    for (String k : o.keySet()) mine.put(k, o.get(k).getAsLong());
                    USED.put(UUID.fromString(e.getKey()), mine);
                }
            }
        } catch (Exception ex) {
            Harbor.LOGGER.error("Chargement kits impossible", ex);
        }
        loadDefs();
    }

    // ── persistance des DÉFINITIONS (harbor_kitdefs.nbt) ────────────────
    private static Path defsFile() { return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_kitdefs.nbt"); }

    private static void saveDefs() {
        if (server == null) return;
        RegistryWrapper.WrapperLookup lookup = server.getRegistryManager();
        NbtList list = new NbtList();
        for (KitDef d : DEFS.values()) {
            NbtCompound o = new NbtCompound();
            o.putString("name", d.name);
            o.putString("desc", d.desc);
            o.putLong("cooldown", d.cooldownSec);
            o.putString("perm", d.permission);
            NbtList items = new NbtList();
            for (ItemStack st : d.items) if (!st.isEmpty()) items.add(st.encode(lookup));
            o.put("items", items);
            list.add(o);
        }
        NbtCompound root = new NbtCompound();
        root.put("kits", list);
        try {
            SafeIO.write(defsFile(), out -> NbtIo.writeCompressed(root, out));
        } catch (Exception ex) {
            Harbor.LOGGER.error("Sauvegarde définitions de kits impossible", ex);
        }
    }

    private static void loadDefs() {
        DEFS.clear();
        try {
            Path f = defsFile();
            if (!Files.exists(f)) { seedDefaults(); saveDefs(); return; }   // premier lancement → seed
            RegistryWrapper.WrapperLookup lookup = server.getRegistryManager();
            NbtCompound root = NbtIo.readCompressed(f, NbtSizeTracker.ofUnlimitedBytes());
            NbtList list = root.getList("kits", NbtCompound.COMPOUND_TYPE);
            for (int i = 0; i < list.size(); i++) {
                NbtCompound o = list.getCompound(i);
                KitDef d = new KitDef(o.getString("name"), o.getString("desc"),
                        o.getLong("cooldown"), o.getString("perm"));
                NbtList items = o.getList("items", NbtCompound.COMPOUND_TYPE);
                for (int j = 0; j < items.size() && d.items.size() < MAX_ITEMS; j++) {
                    ItemStack.fromNbt(lookup, items.getCompound(j)).ifPresent(d.items::add);
                }
                if (!d.name.isEmpty()) DEFS.put(d.name.toLowerCase(), d);
            }
            if (DEFS.isEmpty()) { seedDefaults(); saveDefs(); }
            // kits premium vip/vip_plus : ajoutés aussi sur un monde existant
            else if (seedPremiumKits()) saveDefs();
            Harbor.LOGGER.info("Harbor — {} kits chargés.", DEFS.size());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Chargement définitions de kits impossible", ex);
            if (DEFS.isEmpty()) seedDefaults();
        }
    }
}
