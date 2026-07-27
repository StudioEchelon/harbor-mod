package gg.echelon.harbor.game;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.network.ResearchActionPayload;
import gg.echelon.harbor.network.ResearchDataPayload;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityCombatEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.Entity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.item.AxeItem;
import net.minecraft.item.FishingRodItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.item.PickaxeItem;
import net.minecraft.registry.Registries;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.stat.Stats;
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
 * ARBRE DE RECHERCHE — cœur de la PHASE 5 « Endgame &amp; Prestige ». Donne le
 * HAUT de la courbe : on gagne des POINTS DE RECHERCHE (PR) en jouant
 * (miner/couper/pêcher/capturer/chasser/donjon/event) puis on les investit dans
 * 5 branches-MÉTIER — MINEUR · BÛCHERON · PÊCHEUR · CHASSEUR · NAUFRAGEUR —
 * chacune une LIGNE de nœuds débloquables (coût PR + parfois CoinZ / émeraude /
 * echelonium + parfois gate de {@link Reputation}).
 *
 * <p>Les nœuds donnent des PERKS RÉELS, branchés sur l'existant :
 * <ul>
 *   <li>{@link #extraSafeDepth} → {@link Pressure} (plonger plus profond = accès
 *       aux ABYSSES → chaîne endgame vers le zircon) ;</li>
 *   <li>{@link #cargoBonus} → {@link HullTiers} (paliers de coque) ;</li>
 *   <li>{@link #sellBonus} → {@link Cargo}/{@link Market} (ventes) ;</li>
 *   <li>ZONE_CARD → {@link Voyages#grantZone} (cartes de zone Phase 2) ;</li>
 *   <li>effets passifs de métier (Hâte/Chance/Force) appliqués au tick.</li>
 * </ul>
 *
 * <p>La table {@link #BRANCHES} est DATA-DRIVEN (déclarative, lue AUSSI par
 * l'écran client — même JVM, aucune métadonnée sur le réseau). Autorité 100 %
 * serveur. Persistance JSON dossier monde (pattern {@link Voyages}).
 */
public final class Research {

    // ══ MODÈLE DE DONNÉES ═══════════════════════════════════════════════════

    /** effet d'un nœud. La valeur {@code value} a un sens propre à chaque perk. */
    public enum Perk {
        NONE, MINE_HASTE, WOOD_HASTE, FISH_LUCK, HUNT_STRENGTH, SCAV_LUCK,
        SAFE_DEPTH, CARGO_CAP, SELL_BONUS, ZONE_CARD,
        AUTO_FEED, PLORT_COLLECT, VIVIER_TIER, PRODUCTION, ZIRCON_FORGE
    }

    /** un nœud de recherche (immuable, déclaratif). {@code id} sert de clé i18n. */
    public record Node(String id, int branch, int prCost, long coinz, int emerald, int echelonium,
                       int repGate, int repTier, Perk perk, int value) {
        public String nameKey() { return "harbor.research.node." + id; }
        public String descKey() { return "harbor.research.node." + id + ".desc"; }
    }

    /** une branche-métier (colonne de l'écran). */
    public record Branch(String id, String icon, int color) {}

    public static final int BRANCH_COUNT = 5;
    private static final int MINEUR = 0, BUCHERON = 1, PECHEUR = 2, CHASSEUR = 3, NAUFRAGEUR = 4;

    public static final Branch[] BRANCH_META = {
            new Branch("mineur", "⛏", 0xFFE0645A),
            new Branch("bucheron", "🪓", 0xFF7CC8A0),
            new Branch("pecheur", "🎣", 0xFF54C8E6),
            new Branch("chasseur", "⚔", 0xFFF2B33D),
            new Branch("naufrageur", "🧭", 0xFFB2A2E8),
    };

    private static final int NO_REP = -1;
    private static final int W = Reputation.Faction.WRECKERS.ordinal();
    private static final int B = Reputation.Faction.BOUNTY.ordinal();

    /** la TABLE : chaque branche = une ligne de nœuds (gauche → droite). */
    public static final Node[][] BRANCHES = {
            // ── MINEUR : hâte, ventes, cap de la chaîne endgame (zircon) ──
            {
                    new Node("mineur_1", MINEUR, 20, 0, 0, 0, NO_REP, 0, Perk.MINE_HASTE, 1),
                    new Node("mineur_2", MINEUR, 40, 500, 0, 0, NO_REP, 0, Perk.SELL_BONUS, 5),
                    new Node("mineur_3", MINEUR, 80, 0, 2, 0, NO_REP, 0, Perk.MINE_HASTE, 2),
                    new Node("mineur_4", MINEUR, 140, 3000, 0, 0, W, 1, Perk.CARGO_CAP, 1),
                    new Node("mineur_5", MINEUR, 300, 0, 6, 8, W, 2, Perk.ZIRCON_FORGE, 1),
            },
            // ── BÛCHERON : hâte bois, production ranch, cargo ──
            {
                    new Node("bucheron_1", BUCHERON, 20, 0, 0, 0, NO_REP, 0, Perk.WOOD_HASTE, 1),
                    new Node("bucheron_2", BUCHERON, 40, 0, 0, 0, NO_REP, 0, Perk.PRODUCTION, 15),
                    new Node("bucheron_4", BUCHERON, 150, 0, 3, 0, NO_REP, 0, Perk.AUTO_FEED, 1),
                    new Node("bucheron_5", BUCHERON, 260, 4000, 0, 0, W, 1, Perk.CARGO_CAP, 1),
            },
            // ── PÊCHEUR : chance de pêche, ranch, plongée abyssale ──
            {
                    new Node("pecheur_1", PECHEUR, 20, 0, 0, 0, NO_REP, 0, Perk.FISH_LUCK, 1),
                    new Node("pecheur_2", PECHEUR, 45, 0, 0, 0, NO_REP, 0, Perk.PLORT_COLLECT, 1),
                    new Node("pecheur_3", PECHEUR, 90, 0, 2, 0, NO_REP, 0, Perk.SAFE_DEPTH, 20),
                    new Node("pecheur_4", PECHEUR, 160, 2000, 0, 0, NO_REP, 0, Perk.VIVIER_TIER, 1),
                    new Node("pecheur_5", PECHEUR, 280, 0, 5, 0, B, 2, Perk.SAFE_DEPTH, 40),
            },
            // ── CHASSEUR : force, butin, ventes, cargo ──
            {
                    new Node("chasseur_1", CHASSEUR, 20, 0, 0, 0, NO_REP, 0, Perk.HUNT_STRENGTH, 1),
                    new Node("chasseur_2", CHASSEUR, 45, 0, 0, 0, NO_REP, 0, Perk.SCAV_LUCK, 1),
                    new Node("chasseur_3", CHASSEUR, 100, 0, 2, 0, NO_REP, 0, Perk.HUNT_STRENGTH, 2),
                    new Node("chasseur_4", CHASSEUR, 150, 2500, 0, 0, NO_REP, 0, Perk.SELL_BONUS, 8),
                    new Node("chasseur_5", CHASSEUR, 260, 0, 4, 0, B, 2, Perk.CARGO_CAP, 1),
            },
            // ── NAUFRAGEUR : cartes de zone (relie Voyages) ──
            {
                    new Node("naufrageur_1", NAUFRAGEUR, 30, 0, 0, 0, NO_REP, 0, Perk.ZONE_CARD, SeaRegions.JADE),
                    new Node("naufrageur_2", NAUFRAGEUR, 60, 1000, 0, 0, NO_REP, 0, Perk.ZONE_CARD, SeaRegions.BRUME),
                    new Node("naufrageur_3", NAUFRAGEUR, 120, 0, 2, 0, NO_REP, 0, Perk.ZONE_CARD, SeaRegions.GLACES),
                    new Node("naufrageur_4", NAUFRAGEUR, 220, 0, 4, 0, W, 2, Perk.ZONE_CARD, SeaRegions.ABYSSES),
            },
    };

    /** source d'un gain de PR (barème). */
    public enum Source {
        MINE(1), WOOD(1), FISH(1), CAPTURE(2), HUNT(1), DUNGEON(15), WORLD_EVENT(25), PLAN(50);
        public final int pr;
        Source(int pr) { this.pr = pr; }
    }

    // ══ ÉTAT ════════════════════════════════════════════════════════════════

    private static final class Entry {
        int pr;
        int[] unlocked = new int[BRANCH_COUNT];   // nb de nœuds débloqués par branche
    }

    private static final Map<UUID, Entry> DATA = new HashMap<>();
    private static final Map<UUID, Integer> LAST_FISH = new HashMap<>();   // delta stat pêche
    private static MinecraftServer server;
    private static boolean dirty;

    private Research() {}

    // ══ INIT ════════════════════════════════════════════════════════════════

    public static void init() {
        PayloadTypeRegistry.playS2C().register(ResearchDataPayload.ID, ResearchDataPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(ResearchActionPayload.ID, ResearchActionPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(ResearchActionPayload.ID, (payload, ctx) ->
                ctx.server().execute(() -> handle(ctx.player(), payload.op(), payload.a())));

        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> { if (dirty) save(); });

        // MINEUR / BÛCHERON : PR au minage d'un minerai / à l'abattage d'un rondin.
        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, be) -> {
            if (!(player instanceof ServerPlayerEntity spl)) return;
            var block = state.getBlock();
            var id = Registries.BLOCK.getId(block);
            if (id.getPath().contains("ore")) award(spl, Source.MINE, 1);
            else if (state.isIn(BlockTags.LOGS) && world.getRandom().nextInt(4) == 0) award(spl, Source.WOOD, 1);
        });

        // CHASSEUR : PR (probabiliste, anti-spam) sur les kills hostiles/marins.
        ServerEntityCombatEvents.AFTER_KILLED_OTHER_ENTITY.register((world, entity, killed) -> {
            if (entity instanceof ServerPlayerEntity spl && isHuntable(killed)) {
                if (world.getRandom().nextInt(3) == 0) award(spl, Source.HUNT, 1);
                // Charognard de recherche : chance de butin bonus.
                if (scavLuck(spl.getUuid()) > 0 && world.getRandom().nextFloat() < 0.12f * scavLuck(spl.getUuid())) {
                    if (world instanceof ServerWorld sw) {
                        sw.spawnEntity(new net.minecraft.entity.ItemEntity(sw, killed.getX(), killed.getY() + 0.3,
                                killed.getZ(), new ItemStack(world.getRandom().nextBoolean()
                                ? Items.PRISMARINE_SHARD : Items.EMERALD, 1)));
                    }
                }
            }
        });

        // tick : PÊCHE (delta de stat) + effets passifs de métier + save
        Perf.tick("recherche", srv -> {
            if (srv.getTicks() % 20 == 0) {
                for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) tickPlayer(pl);
            }
            if (dirty && srv.getTicks() % 6000 == 0) { save(); dirty = false; }
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("recherche").executes(ctx -> {
                    ServerPlayerEntity pl = ctx.getSource().getPlayer();
                    if (pl != null) send(pl, true);
                    return 1;
                })));
    }

    private static Entry get(UUID id) { return DATA.computeIfAbsent(id, k -> new Entry()); }

    // ══ GAIN DE PR ══════════════════════════════════════════════════════════

    /** crédite des PR pour une action de jeu (throttlé en actionbar). */
    public static void award(ServerPlayerEntity pl, Source src, int mult) {
        if (pl == null || mult <= 0) return;
        int gain = src.pr * mult;
        Entry e = get(pl.getUuid());
        e.pr += gain;
        dirty = true;
        pl.sendMessage(Text.translatable("harbor.research.pr_gain", gain, e.pr)
                .setStyle(Chat.style(0x8FD8FF)), true);
    }

    /** redéploie un item « Plan » en PR (appelé par {@link gg.echelon.harbor.item.PlanItem}). */
    public static void redeemPlan(ServerPlayerEntity pl) {
        if (pl == null) return;
        Entry e = get(pl.getUuid());
        e.pr += Source.PLAN.pr;
        dirty = true;
        pl.sendMessage(Text.translatable("harbor.research.plan_redeem", Source.PLAN.pr, e.pr)
                .setStyle(Chat.style(0x5AE68C)), false);
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP, SoundCategory.PLAYERS, 0.8f, 1.4f);
    }

    // ══ ACTIONS RÉSEAU ════════════════════════════════════════════════════════

    private static void handle(ServerPlayerEntity pl, byte op, int branch) {
        if (pl == null) return;
        if (op == 1) unlockNext(pl, branch);
        send(pl, op == 1);   // rafraîchit ; garde l'écran ouvert
    }

    private static void unlockNext(ServerPlayerEntity pl, int branch) {
        if (branch < 0 || branch >= BRANCH_COUNT) return;
        Entry e = get(pl.getUuid());
        Node[] line = BRANCHES[branch];
        int idx = e.unlocked[branch];
        if (idx >= line.length) { deny(pl, "harbor.research.msg.branch_done"); return; }
        Node n = line[idx];

        if (e.pr < n.prCost()) { deny(pl, "harbor.research.msg.no_pr"); return; }
        if (n.repGate() != NO_REP
                && Reputation.tier(pl.getUuid(), Reputation.Faction.values()[n.repGate()]) < n.repTier()) {
            deny(pl, "harbor.research.msg.need_rep"); return;
        }
        if (n.emerald() > 0 && countItem(pl, Items.EMERALD) < n.emerald()) { deny(pl, "harbor.research.msg.no_emerald"); return; }
        if (n.echelonium() > 0 && countItem(pl, HarborBlocks.ECHELONIUM) < n.echelonium()) { deny(pl, "harbor.research.msg.no_echelonium"); return; }
        // CoinZ en dernier parmi les débits (dépense atomique) : si KO, rien n'a bougé.
        if (n.coinz() > 0 && !CoinZ.trySpend(pl.getUuid(), n.coinz())) { deny(pl, "harbor.research.msg.no_coinz"); return; }

        // débits (les vérifs sont passées : aucun échec partiel possible)
        e.pr -= n.prCost();
        if (n.emerald() > 0) removeItem(pl, Items.EMERALD, n.emerald());
        if (n.echelonium() > 0) removeItem(pl, HarborBlocks.ECHELONIUM, n.echelonium());
        e.unlocked[branch] = idx + 1;
        dirty = true;
        applyPerk(pl, n);

        // les accomplissements accélèrent le RANG (Phase 5, deliverable 3)
        Ranks.addAchievement(pl, Ranks.ACH_RESEARCH);

        pl.sendMessage(Text.translatable("harbor.research.msg.unlocked",
                Text.translatable(n.nameKey())).setStyle(Chat.style(0x5AE68C)), false);
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.PLAYERS, 0.8f, 1.2f);
        pl.getServerWorld().spawnParticles(net.minecraft.particle.ParticleTypes.ENCHANT,
                pl.getX(), pl.getY() + 1.2, pl.getZ(), 30, 0.5, 0.6, 0.5, 0.4);
    }

    /** side-effect immédiat de certains perks (ex : ZONE_CARD ouvre la zone Voyages). */
    private static void applyPerk(ServerPlayerEntity pl, Node n) {
        if (n.perk() == Perk.ZONE_CARD) Voyages.grantZone(pl.getUuid(), n.value());
    }

    private static void deny(ServerPlayerEntity pl, String key) {
        pl.sendMessage(Text.translatable(key).setStyle(Chat.style(0xD64538)), true);
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.BLOCK_NOTE_BLOCK_BASS.value(), SoundCategory.PLAYERS, 0.6f, 0.7f);
    }

    // ══ REQUÊTES DE PERK (lues par les autres systèmes) ═══════════════════════

    public static int pr(UUID id) { return id == null ? 0 : get(id).pr; }

    /** crédite des PR (bourse). Persiste en différé. */
    public static void addPr(UUID id, int n) {
        if (id == null || n <= 0) return;
        get(id).pr += n;
        dirty = true;
    }

    /** dépense atomique de PR (bourse) : ne débite que si le solde suffit. */
    public static boolean spendPr(UUID id, int n) {
        if (id == null || n <= 0) return false;
        Entry e = get(id);
        if (e.pr < n) return false;
        e.pr -= n;
        dirty = true;
        return true;
    }
    public static int unlockedCount(UUID id, int branch) {
        return id == null || branch < 0 || branch >= BRANCH_COUNT ? 0 : get(id).unlocked[branch];
    }

    public static int totalUnlocked(UUID id) {
        if (id == null) return 0;
        int t = 0;
        for (int v : get(id).unlocked) t += v;
        return t;
    }

    /** un nœud précis est-il débloqué ? (index absolu dans sa branche). */
    private static boolean hasNode(UUID id, int branch, int index) {
        return unlockedCount(id, branch) > index;
    }

    /** somme des valeurs des nœuds débloqués d'un perk donné. */
    private static int sumPerk(UUID id, Perk perk) {
        if (id == null) return 0;
        int[] u = get(id).unlocked;
        int total = 0;
        for (int b = 0; b < BRANCH_COUNT; b++)
            for (int i = 0; i < u[b]; i++)
                if (BRANCHES[b][i].perk() == perk) total += BRANCHES[b][i].value();
        return total;
    }

    private static int maxPerk(UUID id, Perk perk) {
        if (id == null) return 0;
        int[] u = get(id).unlocked;
        int max = 0;
        for (int b = 0; b < BRANCH_COUNT; b++)
            for (int i = 0; i < u[b]; i++)
                if (BRANCHES[b][i].perk() == perk) max = Math.max(max, BRANCHES[b][i].value());
        return max;
    }

    private static boolean hasPerk(UUID id, Perk perk) {
        if (id == null) return false;
        int[] u = get(id).unlocked;
        for (int b = 0; b < BRANCH_COUNT; b++)
            for (int i = 0; i < u[b]; i++)
                if (BRANCHES[b][i].perk() == perk) return true;
        return false;
    }

    /** +m de profondeur sûre (Pressure). */
    public static int extraSafeDepth(UUID id) { return sumPerk(id, Perk.SAFE_DEPTH); }
    /** +cargos transportables (HullTiers). */
    public static int cargoBonus(UUID id) { return sumPerk(id, Perk.CARGO_CAP); }
    /** multiplicateur de vente (Cargo/Market). */
    public static float sellBonus(UUID id) { return 1f + sumPerk(id, Perk.SELL_BONUS) / 100f; }
    /** multiplicateur de production de plort (ranch). */
    public static double productionMult(UUID id) { return 1.0 + sumPerk(id, Perk.PRODUCTION) / 100.0; }

    public static boolean autoFeed(UUID id) { return hasPerk(id, Perk.AUTO_FEED); }
    public static boolean plortCollect(UUID id) { return hasPerk(id, Perk.PLORT_COLLECT); }
    public static int vivierTier(UUID id) { return maxPerk(id, Perk.VIVIER_TIER); }
    public static boolean hasZirconForge(UUID id) { return hasPerk(id, Perk.ZIRCON_FORGE); }
    private static int scavLuck(UUID id) { return maxPerk(id, Perk.SCAV_LUCK); }

    // ══ TICK : pêche (PR) + effets passifs de métier ══════════════════════════

    private static void tickPlayer(ServerPlayerEntity pl) {
        // PÊCHE : PR par prise (delta de stat vanilla, comme Voyages)
        int fish = pl.getStatHandler().getStat(Stats.CUSTOM.getOrCreateStat(Stats.FISH_CAUGHT));
        int last = LAST_FISH.getOrDefault(pl.getUuid(), fish);
        if (fish > last) award(pl, Source.FISH, fish - last);
        LAST_FISH.put(pl.getUuid(), fish);

        if (pl.isSpectator()) return;
        UUID id = pl.getUuid();
        ItemStack hand = pl.getMainHandStack();

        int mine = maxPerk(id, Perk.MINE_HASTE);
        if (mine > 0 && hand.getItem() instanceof PickaxeItem)
            effect(pl, StatusEffects.HASTE, mine - 1);

        int wood = maxPerk(id, Perk.WOOD_HASTE);
        if (wood > 0 && hand.getItem() instanceof AxeItem)
            effect(pl, StatusEffects.HASTE, wood - 1);

        int luck = maxPerk(id, Perk.FISH_LUCK);
        if (luck > 0 && hand.getItem() instanceof FishingRodItem)
            effect(pl, StatusEffects.LUCK, luck - 1);

        int hunt = maxPerk(id, Perk.HUNT_STRENGTH);
        if (hunt > 0 && pl.getWorld() instanceof ServerWorld sw
                && !sw.getEntitiesByClass(HostileEntity.class, pl.getBoundingBox().expand(12), h -> true).isEmpty())
            effect(pl, StatusEffects.STRENGTH, hunt - 1);
    }

    private static void effect(ServerPlayerEntity pl, net.minecraft.registry.entry.RegistryEntry<
            net.minecraft.entity.effect.StatusEffect> eff, int amp) {
        pl.addStatusEffect(new StatusEffectInstance(eff, 60, Math.max(0, amp), true, false, false));
    }

    private static boolean isHuntable(Entity e) {
        return e instanceof HostileEntity
                || e instanceof gg.echelon.harbor.entity.SharkEntity
                || e instanceof gg.echelon.harbor.entity.KrakenEntity
                || e instanceof gg.echelon.harbor.entity.MuncherFishEntity;
    }

    // ══ INVENTAIRE (émeraude / echelonium) ════════════════════════════════════

    private static int countItem(ServerPlayerEntity pl, Item item) {
        int n = 0;
        var inv = pl.getInventory();
        for (int i = 0; i < inv.size(); i++) {
            ItemStack st = inv.getStack(i);
            if (st.getItem() == item) n += st.getCount();
        }
        return n;
    }

    private static void removeItem(ServerPlayerEntity pl, Item item, int count) {
        int left = count;
        var inv = pl.getInventory();
        for (int i = 0; i < inv.size() && left > 0; i++) {
            ItemStack st = inv.getStack(i);
            if (st.getItem() == item) {
                int take = Math.min(left, st.getCount());
                st.decrement(take);
                left -= take;
            }
        }
    }

    // ══ PRESTIGE : reset de progression (garde CoinZ/items/monde) ═════════════

    /** remet à zéro PR + nœuds d'un joueur (appelé par {@link Prestige}). */
    public static void resetProgress(UUID id) {
        DATA.remove(id);
        dirty = true;   // le gate % 6000 du tick écrit ; le save() immédiat l'annulait
    }

    // ══ RÉSEAU ════════════════════════════════════════════════════════════════

    public static void open(ServerPlayerEntity pl) { send(pl, true); }

    private static void send(ServerPlayerEntity pl, boolean open) {
        Entry e = get(pl.getUuid());
        int total = totalUnlocked(pl.getUuid());
        ServerPlayNetworking.send(pl, new ResearchDataPayload(open, e.pr, CoinZ.balance(pl.getUuid()),
                e.unlocked.clone(), Prestige.stars(pl.getUuid()), Prestige.eligible(pl),
                total, Prestige.NEED_NODES, Reputation.bestTier(pl.getUuid()), Prestige.NEED_REP));
    }

    // ══ PERSISTANCE JSON ══════════════════════════════════════════════════════

    private static Path file() { return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_research.json"); }

    private static void save() {
        if (server == null) return;
        try {
            JsonObject root = new JsonObject();
            JsonObject players = new JsonObject();
            for (var en : DATA.entrySet()) {
                Entry e = en.getValue();
                boolean any = e.pr > 0;
                for (int v : e.unlocked) if (v > 0) any = true;
                if (!any) continue;
                JsonObject o = new JsonObject();
                o.addProperty("pr", e.pr);
                JsonArray u = new JsonArray();
                for (int v : e.unlocked) u.add(v);
                o.add("u", u);
                players.add(en.getKey().toString(), o);
            }
            root.add("players", players);
            SafeIO.writeString(file(), root.toString());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Sauvegarde recherche impossible", ex);
        }
    }

    private static void load() {
        DATA.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            if (!root.has("players")) return;
            for (var en : root.getAsJsonObject("players").entrySet()) {
                // une entrée corrompue ou pointant sur des nœuds retirés ne doit
                // JAMAIS faire tomber le chargement des autres joueurs.
                try {
                    JsonObject o = en.getValue().getAsJsonObject();
                    Entry e = new Entry();
                    e.pr = o.has("pr") ? o.get("pr").getAsInt() : 0;
                    if (o.has("u")) {
                        JsonArray u = o.getAsJsonArray("u");
                        for (int i = 0; i < Math.min(u.size(), BRANCH_COUNT); i++) {
                            int saved = u.get(i).getAsInt();
                            int kept = Math.max(0, Math.min(saved, BRANCHES[i].length));
                            if (kept != saved) {
                                Harbor.LOGGER.warn("Harbor — recherche : {} avait {} nœud(s) en branche {}, "
                                                + "la table n'en compte plus que {} (nœud retiré du catalogue) → ramené à {}.",
                                        en.getKey(), saved, BRANCH_META[i].id(), BRANCHES[i].length, kept);
                            }
                            e.unlocked[i] = kept;
                        }
                    }
                    DATA.put(UUID.fromString(en.getKey()), e);
                } catch (Exception bad) {
                    Harbor.LOGGER.warn("Harbor — recherche : entrée illisible ignorée ({}) : {}",
                            en.getKey(), bad.toString());
                }
            }
            Harbor.LOGGER.info("Harbor — recherche : {} joueur(s).", DATA.size());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Chargement recherche impossible", ex);
        }
    }
}
