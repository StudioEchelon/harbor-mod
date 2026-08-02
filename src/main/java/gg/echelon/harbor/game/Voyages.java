package gg.echelon.harbor.game;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.network.VoyagesActionPayload;
import gg.echelon.harbor.network.VoyagesDataPayload;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityCombatEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.Entity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.stat.Stats;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.literal;
import gg.echelon.harbor.util.SafeIO;

/**
 * REGISTRE DES VOYAGES — cœur de la Phase 2 « L'expédition dirigée ». Donne une
 * RAISON DIRIGÉE de sortir en mer et relie les deux économies :
 *
 * <ul>
 *   <li>3 CONTRATS tirés en rotation (reroll périodique + manuel), chacun lié à
 *       un métier (naufrageur/chasseur/cartographe/pêcheur/éleveur/mineur), à une
 *       ZONE {@link SeaRegions} et à une difficulté ✦-✦✦✦ ;</li>
 *   <li>accepter = payer un PERMIS en {@link CoinZ} (SINK) ; le suivi est 100 %
 *       serveur (compteur d'objectif par joueur, persisté) ;</li>
 *   <li>récompense = CoinZ + XP de {@link BattlePass} (+ clé de crate en ✦✦✦) ;</li>
 *   <li>répétables : les offres se régénèrent, comblant le trou des objectifs
 *       one-shot du {@link Logbook}.</li>
 * </ul>
 *
 * <p>La DÉTECTION réutilise les systèmes existants — capture ({@code HookProjectileEntity}
 * → {@link #onCapture}), pêche (stat vanilla), kills (event de combat), plongée
 * ({@link Pressure} via la profondeur au tick), épave ({@link Wrecks}), carte au
 * trésor ({@code TreasureMapItem} → {@link #onTreasure}). Rien n'est réinventé.
 *
 * <p>Compléter des contrats dans une zone (+ un coût CoinZ) débloque la CARTE de
 * la zone suivante ({@link SeaRegions#UNLOCK_CHAIN}) : la progression moyen terme.
 */
public final class Voyages {

    /** métier ciblé par un contrat. L'ordinal voyage dans le payload → ne pas réordonner. */
    public enum Type { WRECK, BOUNTY, TREASURE, CAPTURE, DIVE, FISH }

    // ── équilibrage ──────────────────────────────────────────────────────
    private static final int OFFER_COUNT = 3;
    private static final int MAX_ACTIVE = 3;
    private static final long REROLL_INTERVAL_MS = 10 * 60_000L;   // rotation auto des offres
    private static final int REROLL_COST = 25;                     // reroll manuel (CoinZ)
    private static final int UNLOCK_CONTRACTS = 3;                 // contrats/zone pour ouvrir la suivante
    private static final int WRECK_RADIUS = 8;                     // proximité épave (blocs)

    /** un contrat (offre ou instance active). {@code progress} n'a de sens que sur un actif. */
    public static final class Contract {
        int id;
        Type type;
        int region;
        String species = "";   // id d'espèce (CAPTURE) ou ""
        int diff;              // 1..3
        int target;            // objectif (DIVE : 1)
        int param;             // DIVE : profondeur requise ; sinon 0
        long rewardCoinz;
        int rewardXp;
        int rewardKeys;
        int permitCost;
        int progress;

        VoyagesDataPayload.C net() {
            return new VoyagesDataPayload.C(id, type.ordinal(), region, species, diff, target, param,
                    rewardCoinz, rewardXp, rewardKeys, permitCost, progress);
        }

        Contract copyForAccept(int newId) {
            Contract c = new Contract();
            c.id = newId; c.type = type; c.region = region; c.species = species; c.diff = diff;
            c.target = target; c.param = param; c.rewardCoinz = rewardCoinz; c.rewardXp = rewardXp;
            c.rewardKeys = rewardKeys; c.permitCost = permitCost; c.progress = 0;
            return c;
        }
    }

    /** état persistant par joueur. */
    private static final class Entry {
        int unlocked = 1 << SeaRegions.LAGON;   // le LAGON est toujours ouvert
        int[] completed = new int[SeaRegions.COUNT];
        List<Contract> active = new ArrayList<>();
    }

    private static final Map<UUID, Entry> DATA = new HashMap<>();
    private static final Contract[] OFFERS = new Contract[OFFER_COUNT];
    private static final Map<UUID, Integer> LAST_FISH = new HashMap<>();     // stat FISH_CAUGHT (delta)
    private static final Map<UUID, Set<Long>> SEEN_WRECKS = new HashMap<>(); // anti double-comptage épave
    private static MinecraftServer server;
    private static int nextId = 1;
    private static long lastRerollMs;
    private static boolean dirty;

    private Voyages() {}

    public static void init() {
        PayloadTypeRegistry.playS2C().register(VoyagesDataPayload.ID, VoyagesDataPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(VoyagesActionPayload.ID, VoyagesActionPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(VoyagesActionPayload.ID, (payload, ctx) ->
                ctx.server().execute(() -> handle(ctx.player(), payload.op(), payload.a())));

        ServerLifecycleEvents.SERVER_STARTED.register(s -> {
            server = s; load(); rerollAll(); lastRerollMs = System.currentTimeMillis();
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> { if (dirty) save(); });

        // BOUNTY : kills de mobs hostiles/marins — event, pas de scan
        ServerEntityCombatEvents.AFTER_KILLED_OTHER_ENTITY.register((world, entity, killed) -> {
            if (entity instanceof ServerPlayerEntity pl) onKill(pl, killed);
        });

        // suivi passif : 1 passe/s par joueur (DIVE + FISH + WRECK) + rotation des offres
        Perf.tick("voyages", srv -> {
            if (srv.getTicks() % 20 == 0) {
                for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) tickPlayer(pl);
            }
            if (srv.getTicks() % 100 == 0
                    && System.currentTimeMillis() - lastRerollMs > REROLL_INTERVAL_MS) {
                rerollAll();
                lastRerollMs = System.currentTimeMillis();
                for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) send(pl, (byte) 0, false);
            }
            if (dirty && srv.getTicks() % 6000 == 0) { save(); dirty = false; }
        });

        ServerPlayConnectionEvents.JOIN.register((handler, sender, srv) -> {
            ServerPlayerEntity pl = handler.player;
            LAST_FISH.put(pl.getUuid(), fishStat(pl));   // seed le delta de pêche
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, srv) -> {
            LAST_FISH.remove(handler.player.getUuid());
            SEEN_WRECKS.remove(handler.player.getUuid());
        });

        // /voyages et /carte DÉSACTIVÉES : écrans retirés de la navigation, pas prêts
        // pour un lancement (panneau "en cours" à hauteur fixe, entre autres). La
        // logique de fond (grantZone, resetProgress, onTreasure, onCapture, hudActive)
        // reste active — seuls ces deux points d'entrée écran sont coupés. Retirer ce
        // commentaire et réenregistrer pour les rouvrir.
        // CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
        //     dispatcher.register(literal("voyages").executes(ctx -> {
        //         ServerPlayerEntity pl = ctx.getSource().getPlayer();
        //         if (pl == null) return 0;
        //         send(pl, (byte) 0, true);
        //         return 1;
        //     }));
        //     dispatcher.register(literal("carte").executes(ctx -> {
        //         ServerPlayerEntity pl = ctx.getSource().getPlayer();
        //         if (pl == null) return 0;
        //         send(pl, (byte) 1, true);
        //         return 1;
        //     }));
        // });
    }

    private static Entry get(UUID id) { return DATA.computeIfAbsent(id, k -> new Entry()); }

    private static boolean isUnlocked(Entry e, int region) { return (e.unlocked & (1 << region)) != 0; }

    /** débloque la carte d'une zone pour un joueur (CARTE DE ZONE de la recherche,
     *  {@link Research} Phase 5). Idempotent. */
    public static void grantZone(UUID id, int region) {
        if (id == null || region < 0 || region >= SeaRegions.COUNT) return;
        Entry e = get(id);
        e.unlocked |= 1 << region;
        dirty = true;   // le gate % 6000 du tick écrit ; le save() immédiat l'annulait
    }

    /** remet la progression de voyages à zéro (Grand Départ, {@link Prestige}) :
     *  seul le LAGON reste ouvert, compteurs et contrats actifs effacés. */
    public static void resetProgress(UUID id) {
        if (id == null) return;
        DATA.put(id, new Entry());
        dirty = true;
    }

    /** nombre de contrats actifs d'un joueur (scoreboard HUD). */
    public static int activeCount(UUID id) {
        if (id == null) return 0;
        Entry e = DATA.get(id);
        return e == null ? 0 : e.active.size();
    }

    /** résumé du 1er contrat actif pour le scoreboard HUD :
     *  {@code {typeOrdinal, progress, target, region}} ou {@code null} si aucun. */
    public static int[] hudActive(UUID id) {
        if (id == null) return null;
        Entry e = DATA.get(id);
        if (e == null || e.active.isEmpty()) return null;
        Contract c = e.active.get(0);
        return new int[]{c.type.ordinal(), c.progress, c.target, c.region};
    }

    /** rang d'une région dans la chaîne de progression (0 = LAGON … 4 = ABYSSES). */
    private static int chainRank(int region) {
        for (int i = 0; i < SeaRegions.UNLOCK_CHAIN.length; i++)
            if (SeaRegions.UNLOCK_CHAIN[i] == region) return i;
        return 0;
    }

    // ── génération des offres ──────────────────────────────────────────
    private static void rerollAll() {
        for (int i = 0; i < OFFER_COUNT; i++) OFFERS[i] = generate();
        dirty = true;
    }

    private static Contract generate() {
        java.util.Random rnd = new java.util.Random();
        // région biaisée vers les zones basses (triangulaire) : accessible tôt
        int rank = Math.min(rnd.nextInt(SeaRegions.UNLOCK_CHAIN.length),
                rnd.nextInt(SeaRegions.UNLOCK_CHAIN.length));
        int region = SeaRegions.UNLOCK_CHAIN[rank];

        Contract c = new Contract();
        c.id = nextId++;
        c.region = region;
        c.diff = 1 + rnd.nextInt(3);            // 1..3
        c.type = Type.values()[rnd.nextInt(Type.values().length)];
        int bias = chainRank(region);           // 0..4

        switch (c.type) {
            case WRECK -> c.target = c.diff;
            case BOUNTY -> c.target = 3 * c.diff;
            case TREASURE -> c.target = 1 + c.diff / 2;
            case CAPTURE -> {
                c.target = 2 + c.diff;
                List<Species> rare = Species.rareSet(region);
                Species pick = !rare.isEmpty() ? rare.get(rnd.nextInt(rare.size())) : commonFor(region, rnd);
                c.species = pick != null ? pick.id() : "";
            }
            // profondeur bornée à 35 : la colonne d'eau utile ne fait plus que
            // ~40 blocs (fond plat à 343, surface 384) — au-delà, contrat impossible.
            case DIVE -> { c.target = 1; c.param = Math.min(35, 15 + bias * 4 + c.diff * 5); }
            case FISH -> c.target = 3 + 2 * c.diff;
        }

        c.rewardCoinz = (long) (35 + bias * 22) * c.diff;
        c.rewardXp = 60 * c.diff;
        c.rewardKeys = c.diff >= 3 ? 1 : 0;
        c.permitCost = Math.max(5, (int) (c.rewardCoinz / 5));
        return c;
    }

    /** une espèce commune plausible pour une région (CAPTURE des zones sans rare). */
    private static Species commonFor(int region, java.util.Random rnd) {
        Species[] pool = {Species.COD, Species.SALMON, Species.TROPICAL_FISH, Species.LANTERNFISH};
        return pool[rnd.nextInt(pool.length)];
    }

    // ── actions réseau ─────────────────────────────────────────────────
    private static void handle(ServerPlayerEntity pl, byte op, int a) {
        if (pl == null) return;
        switch (op) {
            case 0 -> { send(pl, (byte) 0, true); return; }
            case 1 -> accept(pl, a);
            case 2 -> reroll(pl);
            case 3 -> abandon(pl, a);
            case 4 -> unlockNext(pl);
            default -> { return; }
        }
        send(pl, (byte) 0, false);
    }

    private static void accept(ServerPlayerEntity pl, int offerId) {
        Contract offer = null;
        for (Contract c : OFFERS) if (c != null && c.id == offerId) { offer = c; break; }
        if (offer == null) { deny(pl, "harbor.voyage.msg.gone"); return; }
        Entry e = get(pl.getUuid());
        if (!isUnlocked(e, offer.region)) { deny(pl, "harbor.voyage.msg.locked"); return; }
        if (e.active.size() >= MAX_ACTIVE) { deny(pl, "harbor.voyage.msg.full"); return; }
        // PHASE 3 : les contrats ✦✦✦ exigent d'être introduit auprès de la faction
        if (offer.diff >= 3 && Reputation.tier(pl.getUuid(), Reputation.ofContract(offer.type)) < 1) {
            deny(pl, "harbor.voyage.msg.need_rep"); return;
        }
        if (!Gold.trySpend(pl.getUuid(), offer.permitCost)) { deny(pl, "harbor.voyage.msg.no_coinz"); return; }
        e.active.add(offer.copyForAccept(nextId++));
        dirty = true;
        Notify.info(pl, Text.translatable("harbor.voyage.msg.accepted",
                Text.translatable(SeaRegions.nameKey(offer.region))).setStyle(Chat.style(0x5AE68C)));
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                gg.echelon.harbor.HarborSounds.UI_REWARD, SoundCategory.PLAYERS, 0.7f, 1.1f);
    }

    private static void reroll(ServerPlayerEntity pl) {
        if (!Gold.trySpend(pl.getUuid(), REROLL_COST)) { deny(pl, "harbor.voyage.msg.no_coinz"); return; }
        rerollAll();
        lastRerollMs = System.currentTimeMillis();
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, SoundCategory.PLAYERS, 0.7f, 1.2f);
    }

    private static void abandon(ServerPlayerEntity pl, int id) {
        Entry e = get(pl.getUuid());
        if (e.active.removeIf(c -> c.id == id)) {
            dirty = true;
            pl.getServerWorld().playSound(null, pl.getBlockPos(),
                    SoundEvents.UI_BUTTON_CLICK.value(), SoundCategory.PLAYERS, 0.5f, 0.9f);
        }
    }

    private static void unlockNext(ServerPlayerEntity pl) {
        Entry e = get(pl.getUuid());
        int next = -1, prev = SeaRegions.LAGON;
        for (int i = 0; i < SeaRegions.UNLOCK_CHAIN.length; i++) {
            int r = SeaRegions.UNLOCK_CHAIN[i];
            if (!isUnlocked(e, r)) { next = r; prev = i > 0 ? SeaRegions.UNLOCK_CHAIN[i - 1] : r; break; }
        }
        if (next < 0) { deny(pl, "harbor.voyage.msg.all_unlocked"); return; }
        if (e.completed[prev] < UNLOCK_CONTRACTS) {
            Notify.action(pl, Text.translatable("harbor.voyage.msg.need_contracts",
                    UNLOCK_CONTRACTS - e.completed[prev],
                    Text.translatable(SeaRegions.nameKey(prev))).setStyle(Chat.style(0xF2B33D)));
            return;
        }
        int cost = 200 + chainRank(next) * 150;
        if (!Gold.trySpend(pl.getUuid(), cost)) { deny(pl, "harbor.voyage.msg.no_coinz"); return; }
        e.unlocked |= 1 << next;
        dirty = true;
        Notify.info(pl, Text.translatable("harbor.voyage.msg.unlocked",
                Text.translatable(SeaRegions.nameKey(next))).setStyle(Chat.style(0x5AE68C)));
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.ENTITY_PLAYER_LEVELUP, SoundCategory.PLAYERS, 0.8f, 1.3f);
    }

    // ── DÉTECTION (branchée sur les systèmes existants) ─────────────────
    /** capture d'un critter (HookProjectileEntity) : fait avancer les contrats CAPTURE. */
    public static void onCapture(ServerPlayerEntity pl, Species species, int region) {
        if (pl == null || species == null) return;
        // snapshot : bump→complete peut retirer de la liste (pas de CME)
        for (Contract c : new ArrayList<>(get(pl.getUuid()).active)) {
            if (c.type == Type.CAPTURE && c.region == region && species.id().equals(c.species)) {
                bump(pl, c, 1);
            }
        }
    }

    /** kill d'un mob hostile/marin : fait avancer les contrats BOUNTY de la zone. */
    public static void onKill(ServerPlayerEntity pl, Entity killed) {
        if (pl == null || !isBountyMob(killed)) return;
        int region = SeaRegions.regionId(pl.getX(), pl.getZ());
        for (Contract c : new ArrayList<>(get(pl.getUuid()).active)) {
            if (c.type == Type.BOUNTY && c.region == region) bump(pl, c, 1);
        }
    }

    /** trésor déterré (TreasureMapItem) : fait avancer les contrats TREASURE de la zone. */
    public static void onTreasure(ServerPlayerEntity pl, int x, int z) {
        if (pl == null) return;
        int region = SeaRegions.regionId(x, z);
        for (Contract c : new ArrayList<>(get(pl.getUuid()).active)) {
            if (c.type == Type.TREASURE && c.region == region) bump(pl, c, 1);
        }
    }

    private static boolean isBountyMob(Entity e) {
        return e instanceof net.minecraft.entity.mob.HostileEntity
                || e instanceof gg.echelon.harbor.entity.SharkEntity
                || e instanceof gg.echelon.harbor.entity.KrakenEntity;
    }

    private static void tickPlayer(ServerPlayerEntity pl) {
        // compteur de pêche TOUJOURS tenu à jour, même sans contrat — sinon
        // accepter un contrat FISH créditerait d'un coup toutes les prises
        // faites depuis la connexion (saut de delta).
        int fish = fishStat(pl);
        int lastFish = LAST_FISH.getOrDefault(pl.getUuid(), fish);
        LAST_FISH.put(pl.getUuid(), fish);

        Entry e = DATA.get(pl.getUuid());
        if (e == null || e.active.isEmpty()) return;
        if (!(pl.getServerWorld() instanceof ServerWorld sw) || !Rafts.isSeaWorld(sw)) return;
        int region = SeaRegions.regionId(pl.getX(), pl.getZ());
        // snapshot : bump→complete peut retirer de la liste (pas de CME)
        List<Contract> snap = new ArrayList<>(e.active);

        // DIVE : atteindre une profondeur dans la bonne zone
        if (pl.isSubmergedInWater()) {
            // getSeaLevel() vaut -63 sur les générateurs plats Harbor (bug vanilla) :
            // profondeur toujours négative → les contrats DIVE ne tombaient jamais.
            int depth = (int) (Rafts.seaSurfaceY(sw) - pl.getEyeY());
            for (Contract c : snap) {
                if (c.type == Type.DIVE && c.region == region && depth >= c.param && c.progress < c.target) {
                    bump(pl, c, c.target);
                }
            }
        }

        // FISH : prises à la canne (delta de stat vanilla) dans la bonne zone
        if (fish > lastFish) {
            int delta = fish - lastFish;
            for (Contract c : snap) {
                if (c.type == Type.FISH && c.region == region) bump(pl, c, delta);
            }
        }

        // WRECK : proximité d'une épave (Wrecks déterministe) — comptée une fois.
        //   Les épaves ne sont bâties QUE dans la dimension océan → on y gate la
        //   détection, sinon on compterait des cellules « fantômes » ailleurs.
        boolean wantWreck = sw.getRegistryKey().equals(Rafts.OCEAN);
        if (wantWreck) {
            wantWreck = false;
            for (Contract c : snap) if (c.type == Type.WRECK && c.region == region) { wantWreck = true; break; }
        }
        if (wantWreck && pl.isSubmergedInWater()) {
            BlockPos w = Wrecks.nearest(sw, pl.getBlockPos(), WRECK_RADIUS + 4);
            if (w != null && Math.hypot(w.getX() - pl.getX(), w.getZ() - pl.getZ()) <= WRECK_RADIUS) {
                Set<Long> seen = SEEN_WRECKS.computeIfAbsent(pl.getUuid(), k -> new HashSet<>());
                long key = ((long) w.getX() << 32) ^ (w.getZ() & 0xFFFFFFFFL);
                if (seen.add(key)) {
                    for (Contract c : snap) if (c.type == Type.WRECK && c.region == region) bump(pl, c, 1);
                }
            }
        }
    }

    private static int fishStat(ServerPlayerEntity pl) {
        return pl.getStatHandler().getStat(Stats.CUSTOM.getOrCreateStat(Stats.FISH_CAUGHT));
    }

    /** fait progresser un contrat ; le boucle en cas d'accomplissement. */
    private static void bump(ServerPlayerEntity pl, Contract c, int n) {
        if (c.progress >= c.target) return;
        c.progress = Math.min(c.target, c.progress + n);
        dirty = true;
        if (c.progress >= c.target) complete(pl, c);
        else {
            Notify.info(pl, Text.translatable("harbor.voyage.msg.progress",
                    Text.translatable("harbor.voyage.type." + c.type.name().toLowerCase()),
                    c.progress, c.target).setStyle(Chat.style(0x8FD8FF)));
        }
    }

    private static void complete(ServerPlayerEntity pl, Contract c) {
        Entry e = get(pl.getUuid());
        e.active.removeIf(x -> x.id == c.id);
        e.completed[c.region] = e.completed[c.region] + 1;
        dirty = true;

        Gold.add(pl.getUuid(), c.rewardCoinz);
        BattlePass.addXp(pl, c.rewardXp, "contrat " + c.type.name().toLowerCase());
        if (c.rewardKeys > 0) Crates.giveKey(pl, c.rewardKeys);
        // PHASE 3 : la faction du contrat rempli gagne de la RÉPUTATION (cérémonie incluse)
        Reputation.add(pl, Reputation.ofContract(c.type), 25 + 15 * c.diff);

        MutableText out = Text.translatable("harbor.voyage.msg.done").setStyle(Chat.style(0x5AE68C))
                .append(Text.literal("  +" + Gold.format(c.rewardCoinz) + " Or").setStyle(Chat.style(0xFFD060)));
        if (c.rewardKeys > 0) out.append(Text.literal("  +" + c.rewardKeys + " 🗝").setStyle(Chat.style(0xF2B33D)));
        pl.sendMessage(out, false);
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.ENTITY_PLAYER_LEVELUP, SoundCategory.PLAYERS, 0.8f, 1.4f);
        send(pl, (byte) 0, false);
    }

    private static void deny(ServerPlayerEntity pl, String key) {
        pl.sendMessage(Text.translatable(key).setStyle(Chat.style(0xD64538)), true);
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.BLOCK_NOTE_BLOCK_BASS.value(), SoundCategory.PLAYERS, 0.6f, 0.7f);
    }

    // ── réseau ──────────────────────────────────────────────────────────
    private static void send(ServerPlayerEntity pl, byte screen, boolean open) {
        Entry e = get(pl.getUuid());
        List<VoyagesDataPayload.C> offers = new ArrayList<>(OFFER_COUNT);
        for (Contract c : OFFERS) if (c != null) offers.add(c.net());
        List<VoyagesDataPayload.C> active = new ArrayList<>(e.active.size());
        for (Contract c : e.active) active.add(c.net());
        int secs = (int) Math.max(0, (REROLL_INTERVAL_MS - (System.currentTimeMillis() - lastRerollMs)) / 1000);
        ServerPlayNetworking.send(pl, new VoyagesDataPayload(screen, open, Gold.balance(pl.getUuid()),
                e.unlocked, offers, active, e.completed.clone(), secs));
    }

    // ── persistance JSON dossier monde ──────────────────────────────────
    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_voyages.json");
    }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        JsonObject players = new JsonObject();
        for (var en : DATA.entrySet()) {
            Entry e = en.getValue();
            JsonObject o = new JsonObject();
            o.addProperty("unlocked", e.unlocked);
            JsonArray comp = new JsonArray();
            for (int v : e.completed) comp.add(v);
            o.add("completed", comp);
            JsonArray act = new JsonArray();
            for (Contract c : e.active) act.add(contractJson(c));
            o.add("active", act);
            players.add(en.getKey().toString(), o);
        }
        root.add("players", players);
        try {
            SafeIO.writeString(file(), root.toString());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Sauvegarde voyages impossible", ex);
        }
    }

    private static JsonObject contractJson(Contract c) {
        JsonObject o = new JsonObject();
        o.addProperty("id", c.id);
        o.addProperty("type", c.type.ordinal());
        o.addProperty("region", c.region);
        o.addProperty("species", c.species);
        o.addProperty("diff", c.diff);
        o.addProperty("target", c.target);
        o.addProperty("param", c.param);
        o.addProperty("rc", c.rewardCoinz);
        o.addProperty("rx", c.rewardXp);
        o.addProperty("rk", c.rewardKeys);
        o.addProperty("pc", c.permitCost);
        o.addProperty("progress", c.progress);
        return o;
    }

    private static Contract contractFrom(JsonObject o) {
        Contract c = new Contract();
        c.id = o.get("id").getAsInt();
        c.type = Type.values()[o.get("type").getAsInt()];
        c.region = o.get("region").getAsInt();
        c.species = o.has("species") ? o.get("species").getAsString() : "";
        c.diff = o.get("diff").getAsInt();
        c.target = o.get("target").getAsInt();
        c.param = o.has("param") ? o.get("param").getAsInt() : 0;
        c.rewardCoinz = o.get("rc").getAsLong();
        c.rewardXp = o.get("rx").getAsInt();
        c.rewardKeys = o.has("rk") ? o.get("rk").getAsInt() : 0;
        c.permitCost = o.has("pc") ? o.get("pc").getAsInt() : 0;
        c.progress = o.get("progress").getAsInt();
        return c;
    }

    private static void load() {
        DATA.clear();
        nextId = 1;
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            if (!root.has("players")) return;
            int maxId = 0;
            for (var en : root.getAsJsonObject("players").entrySet()) {
                JsonObject o = en.getValue().getAsJsonObject();
                Entry e = new Entry();
                e.unlocked = o.has("unlocked") ? o.get("unlocked").getAsInt() : (1 << SeaRegions.LAGON);
                e.unlocked |= 1 << SeaRegions.LAGON;
                if (o.has("completed")) {
                    JsonArray comp = o.getAsJsonArray("completed");
                    for (int i = 0; i < Math.min(comp.size(), e.completed.length); i++)
                        e.completed[i] = comp.get(i).getAsInt();
                }
                if (o.has("active")) {
                    for (var el : o.getAsJsonArray("active")) {
                        Contract c = contractFrom(el.getAsJsonObject());
                        e.active.add(c);
                        maxId = Math.max(maxId, c.id);
                    }
                }
                DATA.put(UUID.fromString(en.getKey()), e);
            }
            nextId = maxId + 1;
            Harbor.LOGGER.info("Harbor — voyages : {} joueur(s).", DATA.size());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Chargement voyages impossible", ex);
        }
    }
}
