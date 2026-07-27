package gg.echelon.harbor.game;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.network.LabActionPayload;
import gg.echelon.harbor.network.LabDataPayload;
import gg.echelon.harbor.util.SafeIO;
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

/**
 * LABORATOIRE DE RECHERCHE — améliorations à NIVEAUX (1→5) payées en monnaie
 * de jeu avec un TEMPS de recherche réel, façon Clash of Clans. SYSTÈME
 * DISTINCT de {@link Research} (l'arbre de points de recherche à 5 branches) :
 * ici, un bloc physique sur le raft, une seule recherche active à la fois, et
 * le temps continue HORS LIGNE (timestamp absolu, pas un compteur de ticks).
 *
 * <p>10 pistes : génération de débris, distance de bordure, qualité de butin,
 * vitesse de harpon, chance de double butin, +XP de métiers, soif ralentie,
 * plongée, prix de vente au shop, cooldowns de kits. Les hooks gameplay lisent
 * les getters statiques ({@link #driftRateMul}, {@link #borderBonus},
 * {@link #lootBonus}, {@link #pullSpeedMul}, {@link #doubleLootChance},
 * {@link #jobsXpMul}, {@link #thirstMul}, {@link #safeDepthBonus},
 * {@link #sellMul}, {@link #kitCdMul}) — valeurs neutres si jamais recherché.
 *
 * <p>Persistance JSON dans le dossier du monde (pattern {@link CoinZ} :
 * SafeIO + flush coalescé 1×/min). Toute transaction est validée côté
 * serveur ; le client n'est qu'un affichage.
 *
 * <p><b>Monnaies</b> : les COÛTS de recherche passent par la façade
 * {@link #labSpend}/{@link #labBalance} (aujourd'hui CoinZ, à basculer vers
 * {@code Gold} quand la monnaie de jeu sera posée — une ligne à changer).
 * Le bouton « Terminer maintenant » reste en {@link CoinZ} (monnaie premium,
 * rôle « gemmes »).
 */
public final class Lab {

    // ── les 10 pistes ───────────────────────────────────────────────────
    public static final int TRACKS = 10;
    public static final int T_DRIFT = 0;    // génération de débris/barils
    public static final int T_BORDER = 1;   // distance de bordure
    public static final int T_LOOT = 2;     // qualité de butin
    public static final int T_HARPOON = 3;  // vitesse de harpon
    public static final int T_DOUBLE = 4;   // chance de double butin
    public static final int T_LEARN = 5;    // APPRENTISSAGE : +XP de métiers (Jobs)
    public static final int T_CANTEEN = 6;  // GOURDE MARINE : soif ralentie (Thirst)
    public static final int T_LUNGS = 7;    // POUMONS D'ACIER : plongée (Pressure)
    public static final int T_TRADE = 8;    // NÉGOCE : prix de vente au shop (Shop)
    public static final int T_STEWARD = 9;  // INTENDANCE : cooldowns de kits (Kits)

    public static final int MAX_LEVEL = 5;

    /** coût du niveau n (index 0 = passage au niveau 1), en monnaie de jeu. */
    public static final long[] COSTS = {300, 800, 1_600, 3_000, 5_000};
    /** durée du niveau n, en minutes réelles (5 min → 8 h). */
    public static final long[] DURATIONS_MIN = {5, 20, 60, 180, 480};

    // barèmes d'effet, indexés par NIVEAU (0..5) — index 0 = jamais recherché
    public static final float[] DRIFT_MUL = {1.0f, 1.15f, 1.35f, 1.6f, 1.9f, 2.2f};
    public static final int[] BORDER_BONUS = {0, 16, 36, 60, 90, 130};
    public static final float[] LOOT_BONUS = {0f, 0.06f, 0.14f, 0.22f, 0.30f, 0.40f};
    public static final float[] PULL_MUL = {1.0f, 0.92f, 0.84f, 0.76f, 0.68f, 0.60f};
    public static final float[] DOUBLE_CHANCE = {0f, 0.05f, 0.10f, 0.15f, 0.20f, 0.25f};
    /** APPRENTISSAGE — multiplicateur sur TOUS les gains d'XP de métiers. */
    public static final float[] XP_MUL = {1.00f, 1.06f, 1.12f, 1.20f, 1.28f, 1.40f};
    /** GOURDE MARINE — multiplicateur du DRAIN de soif (−8 → −45 %). */
    public static final float[] THIRST_MUL = {1.00f, 0.92f, 0.84f, 0.76f, 0.68f, 0.55f};
    /** POUMONS D'ACIER — blocs de profondeur sûre en plus (Pressure.PLAYER_SAFE).
     *  Au niveau 5, s'y ajoute l'air sous l'eau ~+30 % (rendu d'air, cf. Pressure). */
    public static final int[] LUNGS_DEPTH = {0, 2, 4, 7, 10, 14};
    /** NÉGOCE — multiplicateur des prix de VENTE du shop. ⚠ 45 % × 1,20 = 54 %
     *  < 100 % : la boucle acheter→revendre reste perdante (re-clampé b−1 côté Shop). */
    public static final float[] SELL_MUL = {1.00f, 1.03f, 1.06f, 1.10f, 1.14f, 1.20f};
    /** INTENDANCE — multiplicateur des cooldowns de kits (−5 → −30 %). */
    public static final float[] KIT_CD_MUL = {1.00f, 0.95f, 0.90f, 0.85f, 0.80f, 0.70f};

    /** « Terminer maintenant » : 10 CoinZ (premium) par minute restante, min 50. */
    public static long finishNowCost(long remainingMs) {
        long min = (remainingMs + 59_999) / 60_000;
        return Math.max(50, min * 10);
    }

    // ══ ARMEMENT — upgrades du harpon & harpon-fusil, façon Kingdom Rush ══
    // Achats INSTANTANÉS en Or (pas de timer, contrairement aux recherches
    // ci-dessus) : 2 pistes de 3 rangs par arme + un CHOIX de spécialisation
    // exclusif et définitif quand les 2 pistes sont au rang max.

    public static final int ARM_TRACKS = 4;
    public static final int A_SHARP = 0;   // harpon : AFFÛTAGE (cooldown de harponnage)
    public static final int A_REACH = 1;   // harpon : BRAS DE MER (portée + grappin)
    public static final int A_MAG = 2;     // fusil : CHARGEUR (tirs par salve)
    public static final int A_PROP = 3;    // fusil : PROPULSION (portée + grappin)
    public static final int ARM_MAX = 3;

    /** coût du rang n (index 0 = passage au rang 1), par piste, en Or. */
    public static final long[][] ARM_COSTS = {
            {400, 900, 1_800},     // AFFÛTAGE
            {400, 900, 1_800},     // BRAS DE MER
            {500, 1_100, 2_200},   // CHARGEUR
            {500, 1_100, 2_200}};  // PROPULSION
    public static final long SPEC_COST_HAND = 3_500;
    public static final long SPEC_COST_GUN = 4_500;

    // barèmes d'effet, indexés par RANG (0..3) — index 0 = base de l'item
    // (doit rester aligné sur l'enregistrement dans HarborBlocks).
    public static final int[] HAND_CD = {15, 12, 9, 6};
    public static final double[] HAND_RANGE = {9, 11, 13, 15};
    public static final double[] HAND_GRAB = {6, 8, 10, 12};
    public static final int[] GUN_SALVO = {1, 2, 3, 4};
    public static final double[] GUN_RANGE = {26, 31, 36, 42};
    public static final double[] GUN_GRAB = {24, 28, 33, 38};
    /** cooldown du fusil — ne part qu'à la FIN de la salve. */
    public static final int GUN_CD = 30;
    /** anti-spam entre deux tirs d'une même salve (imperceptible). */
    public static final int SALVO_STEP_CD = 2;
    /** salve entamée puis abandonnée : repart fraîche après 8 s sans tir. */
    public static final long SALVO_IDLE_MS = 8_000;

    // spécialisations : 0 = aucune, 1 = branche A, 2 = branche B.
    public static final int SPEC_NONE = 0;
    /** harpon A = Main du plongeur ; fusil A = Rafale du corsaire. */
    public static final int SPEC_A = 1;
    /** harpon B = Pointe de combat ; fusil B = Harpon lourd. */
    public static final int SPEC_B = 2;

    // ── état par joueur ─────────────────────────────────────────────────
    private static final class Entry {
        final int[] lv = new int[TRACKS];
        int track = -1;      // recherche en cours (-1 = aucune)
        long end;            // epoch ms de fin
        // armement (achats instantanés, persistés)
        final int[] arm = new int[ARM_TRACKS];
        int specHand = SPEC_NONE;
        int specGun = SPEC_NONE;
        /** JETONS DE LABORATOIRE crédités (item lab_token) : chaque jeton paie
         *  UNE amélioration (recherche OU rang d'armement) à la place de l'Or,
         *  et rend la recherche INSTANTANÉE. Clé JSON optionnelle {@code tk}. */
        int tokens;
    }

    /** état de SALVE du fusil, transient (jamais persisté) : {tirs faits, epoch ms
     *  d'expiration de la fenêtre}. */
    private static final Map<UUID, long[]> SALVO = new HashMap<>();

    private static final Map<UUID, Entry> DATA = new HashMap<>();
    private static MinecraftServer server;
    private static volatile boolean dirty;

    private Lab() {}

    // ── FAÇADE MONNAIE DE JEU — basculée sur l'OR : le labo est du contenu de
    // progression, il se paie donc en monnaie gagnée en jouant. Seul le bouton
    // « Terminer maintenant » reste en CoinZ premium (rôle des gemmes CoC).
    private static long labBalance(UUID id) { return Gold.balance(id); }
    private static boolean labSpend(UUID id, long n) { return Gold.trySpend(id, n); }
    private static void labFlush() { Gold.flushNow(); }

    // ── API de lecture pour les hooks gameplay (défauts neutres) ────────
    public static float driftRateMul(UUID owner) { return DRIFT_MUL[level(owner, T_DRIFT)]; }
    public static int borderBonus(UUID owner) { return BORDER_BONUS[level(owner, T_BORDER)]; }
    public static float lootBonus(UUID owner) { return LOOT_BONUS[level(owner, T_LOOT)]; }
    public static float pullSpeedMul(UUID owner) { return PULL_MUL[level(owner, T_HARPOON)]; }
    public static float doubleLootChance(UUID owner) { return DOUBLE_CHANCE[level(owner, T_DOUBLE)]; }
    /** APPRENTISSAGE — hook : Jobs.addXp (multiplie chaque gain d'XP). */
    public static float jobsXpMul(UUID owner) { return XP_MUL[level(owner, T_LEARN)]; }
    /** GOURDE MARINE — hook : Thirst (multiplie le drain de la jauge). */
    public static float thirstMul(UUID owner) { return THIRST_MUL[level(owner, T_CANTEEN)]; }
    /** POUMONS D'ACIER — hook : Pressure (blocs de profondeur sûre en plus). */
    public static int safeDepthBonus(UUID owner) { return LUNGS_DEPTH[level(owner, T_LUNGS)]; }
    /** NÉGOCE — hook : Shop (multiplie le prix de vente, encaissement ET affichage). */
    public static float sellMul(UUID owner) { return SELL_MUL[level(owner, T_TRADE)]; }
    /** INTENDANCE — hook : Kits.readyIn (multiplie le cooldown effectif). */
    public static float kitCdMul(UUID owner) { return KIT_CD_MUL[level(owner, T_STEWARD)]; }

    // ── API ARMEMENT pour les hooks gameplay (défauts neutres = base item).
    //    SERVEUR uniquement (DATA vit côté serveur) — le client passe par le
    //    cache LabClientState alimenté par LabDataPayload.
    public static int armRank(UUID owner, int track) {
        if (owner == null || track < 0 || track >= ARM_TRACKS) return 0;
        Entry e = DATA.get(owner);
        return e == null ? 0 : e.arm[track];
    }

    public static int handSpec(UUID owner) {
        Entry e = owner == null ? null : DATA.get(owner);
        return e == null ? SPEC_NONE : e.specHand;
    }

    public static int gunSpec(UUID owner) {
        Entry e = owner == null ? null : DATA.get(owner);
        return e == null ? SPEC_NONE : e.specGun;
    }

    // ── JETONS DE LABORATOIRE (item lab_token) ──────────────────────────

    /** jetons crédités (0 par défaut). SERVEUR uniquement. */
    public static int tokens(UUID owner) {
        Entry e = owner == null ? null : DATA.get(owner);
        return e == null ? 0 : e.tokens;
    }

    /**
     * crédite {@code n} jeton(s) — appelé par le clic droit sur l'item, qui est
     * DÉJÀ consommé : on persiste immédiatement (item détruit = crédit écrit,
     * même règle de durabilité que {@link #armBuy}). Renvoie le nouveau solde.
     */
    public static int creditTokens(ServerPlayerEntity pl, int n) {
        Entry e = DATA.computeIfAbsent(pl.getUuid(), k -> new Entry());
        e.tokens = Math.min(999, e.tokens + Math.max(0, n));
        dirty = false;
        save();
        sendData(pl, false);   // rafraîchit l'écran labo s'il est ouvert
        return e.tokens;
    }

    /** cooldown de harponnage du harpon à main (15 → 6 ticks). */
    public static int handCooldown(UUID owner) { return HAND_CD[armRank(owner, A_SHARP)]; }
    /** portée de harponnage du harpon à main (9 → 15). */
    public static double handRange(UUID owner) { return HAND_RANGE[armRank(owner, A_REACH)]; }
    /** portée de récupération (grappin) du harpon à main (6 → 12). */
    public static double handGrab(UUID owner) { return HAND_GRAB[armRank(owner, A_REACH)]; }
    /** portée de harponnage du fusil (26 → 42). */
    public static double gunRange(UUID owner) { return GUN_RANGE[armRank(owner, A_PROP)]; }
    /** portée de récupération (grappin) du fusil (24 → 38). */
    public static double gunGrab(UUID owner) { return GUN_GRAB[armRank(owner, A_PROP)]; }

    /** tirs par salve du fusil (1 → 4 ; +1 avec « Rafale du corsaire »). */
    public static int gunSalvo(UUID owner) {
        return GUN_SALVO[armRank(owner, A_MAG)] + (gunSpec(owner) == SPEC_A ? 1 : 0);
    }

    /** cooldown de FIN de salve (30 ticks ; 18 avec « Rafale du corsaire »). */
    public static int gunCooldown(UUID owner) {
        return gunSpec(owner) == SPEC_A ? Math.round(GUN_CD * 0.6f) : GUN_CD;
    }

    /**
     * SÉMANTIQUE DE SALVE du CHARGEUR — enregistre une prise au fusil et
     * renvoie le cooldown (ticks) à poser sur l'item :
     * <ul>
     *   <li>tir intermédiaire de salve → {@link #SALVO_STEP_CD} (2 ticks,
     *       anti-spam imperceptible : « sans cooldown » perçu) ;</li>
     *   <li>dernier tir de salve → cooldown PLEIN ({@link #gunCooldown}),
     *       compteur remis à zéro, fenêtre = fin du cooldown (le joueur ne
     *       peut de toute façon pas tirer avant) → la salve suivante repart
     *       pleine dès que le cooldown finit ;</li>
     *   <li>salve entamée puis abandonnée &gt; {@link #SALVO_IDLE_MS} →
     *       compteur expiré, salve fraîche.</li>
     * </ul>
     */
    public static int gunRegisterShot(UUID owner) {
        int size = gunSalvo(owner);
        long now = System.currentTimeMillis();
        long[] st = SALVO.computeIfAbsent(owner, k -> new long[2]);
        if (now > st[1]) st[0] = 0;                 // fenêtre expirée : salve fraîche
        st[0]++;
        if (st[0] >= size) {                        // dernier tir : cooldown plein
            int cd = gunCooldown(owner);
            st[0] = 0;
            st[1] = now + cd * 50L;
            return cd;
        }
        st[1] = now + SALVO_IDLE_MS;
        return SALVO_STEP_CD;
    }

    /** niveau actuel d'une piste (0..5). Règle au passage une recherche finie. */
    public static int level(UUID owner, int track) {
        if (owner == null || track < 0 || track >= TRACKS) return 0;
        Entry e = DATA.get(owner);
        if (e == null) return 0;
        settle(owner, e, null);
        return e.lv[track];
    }

    /**
     * applique une recherche TERMINÉE (fin ≤ maintenant). {@code plOrNull} :
     * joueur en ligne à féliciter, sinon règlement silencieux (hors ligne).
     */
    private static void settle(UUID owner, Entry e, ServerPlayerEntity plOrNull) {
        if (e.track < 0 || System.currentTimeMillis() < e.end) return;
        int t = e.track;
        e.lv[t] = Math.min(MAX_LEVEL, e.lv[t] + 1);
        e.track = -1;
        e.end = 0;
        dirty = true;
        if (plOrNull != null) {
            plOrNull.sendMessage(Text.literal("§b🧪 §fRECHERCHE TERMINÉE §7— §b"
                    + trackName(t) + " §7passe au §fniveau " + e.lv[t] + "§7."), false);
            plOrNull.getServerWorld().playSound(null, plOrNull.getBlockPos(),
                    SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.PLAYERS, 0.7f, 1.3f);
            sendData(plOrNull, false);   // rafraîchit l'écran s'il est ouvert
        }
    }

    private static String trackName(int t) {
        return switch (t) {
            case T_DRIFT -> "Génération de barils";
            case T_BORDER -> "Distance de bordure";
            case T_LOOT -> "Qualité de butin";
            case T_HARPOON -> "Vitesse de harpon";
            case T_DOUBLE -> "Double butin";
            case T_LEARN -> "Apprentissage";
            case T_CANTEEN -> "Gourde marine";
            case T_LUNGS -> "Poumons d'acier";
            case T_TRADE -> "Négoce";
            default -> "Intendance";
        };
    }

    // ── init ────────────────────────────────────────────────────────────
    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> { if (dirty) { dirty = false; save(); } });

        PayloadTypeRegistry.playS2C().register(LabDataPayload.ID, LabDataPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(LabActionPayload.ID, LabActionPayload.CODEC);

        ServerPlayNetworking.registerGlobalReceiver(LabActionPayload.ID, (payload, ctx) ->
                ctx.player().server.execute(() -> handle(ctx.player(), payload)));

        // ARMEMENT : le client doit connaître ses upgrades dès la connexion
        // (le sélecteur WaypointFx lit la portée de grappin AMÉLIORÉE en local).
        // open=false : simple push de données, n'ouvre jamais l'écran.
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.JOIN.register(
                (handler, sender, srv) -> sendData(handler.player, false));

        // FUITE : l'état de salve est transient — purgé au départ du joueur
        // (sinon la map grossit d'une entrée par joueur passé, à vie du process).
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT.register(
                (handler, srv) -> SALVO.remove(handler.player.getUuid()));

        // fin de recherche : check throttlé (1×/s) pour les joueurs en ligne ;
        // flush coalescé de la persistance (1×/min), pattern CoinZ.
        Perf.tick("labo", srv -> {
            if (srv.getTicks() % 1200 == 0 && dirty) { dirty = false; save(); }
            if (srv.getTicks() % 20 != 0) return;
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                Entry e = DATA.get(pl.getUuid());
                if (e != null && e.track >= 0) settle(pl.getUuid(), e, pl);
                // la bordure se réapplique via le scan périodique de Rafts (100 t)
            }
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("labo").executes(ctx -> {
                    ServerPlayerEntity pl = ctx.getSource().getPlayer();
                    if (pl != null) open(pl);
                    return 1;
                })));
    }

    /** ouvre l'écran du laboratoire côté client (payload S2C, pattern Kits). */
    public static void open(ServerPlayerEntity pl) {
        if (pl == null) return;
        sendData(pl, true);
    }

    private static void sendData(ServerPlayerEntity pl, boolean open) {
        Entry e = DATA.get(pl.getUuid());
        int[] lv = new int[TRACKS];
        int track = -1;
        long remaining = 0;
        if (e != null) {
            settle(pl.getUuid(), e, null);
            System.arraycopy(e.lv, 0, lv, 0, TRACKS);
            if (e.track >= 0) {
                track = e.track;
                remaining = Math.max(0, e.end - System.currentTimeMillis());
            }
        }
        int[] arm = new int[ARM_TRACKS];
        int specHand = SPEC_NONE, specGun = SPEC_NONE;
        int tokens = 0;
        if (e != null) {
            System.arraycopy(e.arm, 0, arm, 0, ARM_TRACKS);
            specHand = e.specHand;
            specGun = e.specGun;
            tokens = e.tokens;
        }
        ServerPlayNetworking.send(pl, new LabDataPayload(lv, track, remaining,
                labBalance(pl.getUuid()), CoinZ.balance(pl.getUuid()), open,
                arm, specHand, specGun, tokens));
    }

    // ── actions client (TOUT est revérifié ici) ─────────────────────────
    private static void handle(ServerPlayerEntity pl, LabActionPayload p) {
        if (pl == null) return;
        switch (p.op()) {
            case LabActionPayload.OP_START -> start(pl, p.track());
            case LabActionPayload.OP_FINISH_NOW -> finishNow(pl);
            case LabActionPayload.OP_REFRESH -> sendData(pl, false);
            case LabActionPayload.OP_ARM_BUY -> armBuy(pl, p.track());
            case LabActionPayload.OP_ARM_SPEC -> armSpec(pl, p.track());
            default -> {}
        }
    }

    // ── ARMEMENT : achats instantanés (tout est revérifié côté serveur) ──

    private static String armTrackName(int t) {
        return switch (t) {
            case A_SHARP -> "Affûtage";
            case A_REACH -> "Bras de mer";
            case A_MAG -> "Chargeur";
            default -> "Propulsion";
        };
    }

    /** achète le rang suivant d'une piste d'armement — INSTANTANÉ, en Or. */
    private static void armBuy(ServerPlayerEntity pl, int track) {
        if (track < 0 || track >= ARM_TRACKS) return;
        Entry e = DATA.computeIfAbsent(pl.getUuid(), k -> new Entry());
        int r = e.arm[track];
        if (r >= ARM_MAX) {
            deny(pl, "Cette piste est déjà au rang maximum.");
            sendData(pl, false);
            return;
        }
        // JETON : un crédit lab_token paie le rang à la place de l'Or (validé ici)
        boolean token = e.tokens > 0;
        long cost = ARM_COSTS[track][r];
        if (token) {
            e.tokens--;
        } else if (!labSpend(pl.getUuid(), cost)) {   // débit ATOMIQUE côté serveur
            deny(pl, "Solde insuffisant (" + CoinZ.format(cost) + " " + Gold.SYMBOL + " requis).");
            sendData(pl, false);
            return;
        }
        e.arm[track] = r + 1;
        // DURABILITÉ : l'Or est flushé immédiatement → le rang acheté doit l'être
        // aussi, sinon un crash dans la minute rejoue « payé mais pas livré ».
        labFlush();
        dirty = false;
        save();
        // sons d'achat : enclume légère + pling (satisfaction Kingdom Rush)
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.BLOCK_ANVIL_USE, SoundCategory.PLAYERS, 0.35f, 1.6f);
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), SoundCategory.PLAYERS, 0.7f, 1.4f);
        pl.sendMessage(Text.literal("§b⚒ §fAMÉLIORATION §7— §b" + armTrackName(track)
                + " §7passe au §frang " + e.arm[track] + "§7."
                + (token ? " §d(jeton consommé)" : "")), true);
        sendData(pl, false);
    }

    /**
     * choisit une SPÉCIALISATION — {@code code} : 0 = harpon/Main du plongeur,
     * 1 = harpon/Pointe de combat, 2 = fusil/Rafale du corsaire,
     * 3 = fusil/Harpon lourd. Exclusif et DÉFINITIF : exige les 2 pistes de
     * l'arme au rang max et aucune spé déjà choisie pour cette arme.
     */
    private static void armSpec(ServerPlayerEntity pl, int code) {
        if (code < 0 || code > 3) return;
        boolean gun = code >= 2;
        int choice = (code % 2 == 0) ? SPEC_A : SPEC_B;
        Entry e = DATA.computeIfAbsent(pl.getUuid(), k -> new Entry());
        if ((gun ? e.specGun : e.specHand) != SPEC_NONE) {
            deny(pl, "Spécialisation déjà choisie — le choix est définitif.");
            sendData(pl, false);
            return;
        }
        int t1 = gun ? A_MAG : A_SHARP, t2 = gun ? A_PROP : A_REACH;
        if (e.arm[t1] < ARM_MAX || e.arm[t2] < ARM_MAX) {
            deny(pl, "Les deux pistes de l'arme doivent être au rang " + ARM_MAX + ".");
            sendData(pl, false);
            return;
        }
        long cost = gun ? SPEC_COST_GUN : SPEC_COST_HAND;
        if (!labSpend(pl.getUuid(), cost)) {
            deny(pl, "Solde insuffisant (" + CoinZ.format(cost) + " " + Gold.SYMBOL + " requis).");
            sendData(pl, false);
            return;
        }
        if (gun) e.specGun = choice; else e.specHand = choice;
        // DURABILITÉ : même règle que armBuy — achat payé = achat écrit.
        labFlush();
        dirty = false;
        save();
        String name = switch (code) {
            case 0 -> "Main du plongeur";
            case 1 -> "Pointe de combat";
            case 2 -> "Rafale du corsaire";
            default -> "Harpon lourd";
        };
        // son de spé : totem (moment fort, choix définitif)
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.ITEM_TOTEM_USE, SoundCategory.PLAYERS, 0.55f, 1.25f);
        pl.sendMessage(Text.literal("§b⚔ §fSPÉCIALISATION §7— §b" + name
                + " §7débloquée. §8(définitif)"), false);
        sendData(pl, false);
    }

    private static void start(ServerPlayerEntity pl, int track) {
        if (track < 0 || track >= TRACKS) return;
        Entry e = DATA.computeIfAbsent(pl.getUuid(), k -> new Entry());
        settle(pl.getUuid(), e, null);
        if (e.track >= 0) {
            deny(pl, "Une recherche est déjà en cours.");
            sendData(pl, false);
            return;
        }
        int lv = e.lv[track];
        if (lv >= MAX_LEVEL) {
            deny(pl, "Cette amélioration est déjà au niveau maximum.");
            sendData(pl, false);
            return;
        }
        // JETON : gratuit ET instantané — c'est le « débloquage gratuit » du
        // lab_token. Validé serveur (le client n'affiche qu'un libellé).
        if (e.tokens > 0) {
            e.tokens--;
            e.lv[track] = Math.min(MAX_LEVEL, lv + 1);
            dirty = false;
            save();   // jeton consommé = niveau écrit (règle de durabilité armBuy)
            pl.sendMessage(Text.literal("§d⚗ §fJETON CONSOMMÉ §7— §b" + trackName(track)
                    + " §7passe au §fniveau " + e.lv[track] + " §dinstantanément§7."), false);
            pl.getServerWorld().playSound(null, pl.getBlockPos(),
                    SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.PLAYERS, 0.7f, 1.4f);
            sendData(pl, false);
            return;
        }
        long cost = COSTS[lv];
        if (!labSpend(pl.getUuid(), cost)) {   // débit ATOMIQUE côté serveur
            deny(pl, "Solde insuffisant (" + CoinZ.format(cost) + " requis).");
            sendData(pl, false);
            return;
        }
        e.track = track;
        e.end = System.currentTimeMillis() + DURATIONS_MIN[lv] * 60_000L;
        // DURABILITÉ : l'Or est flushé immédiatement → la recherche lancée doit
        // l'être aussi (crash dans la minute = payé mais rien en cours sinon).
        labFlush();
        dirty = false;
        save();
        pl.sendMessage(Text.literal("§b🧪 §fRecherche lancée : §b" + trackName(track)
                + " §7niveau §f" + (lv + 1) + "§7."), true);
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.BLOCK_BREWING_STAND_BREW, SoundCategory.PLAYERS, 0.8f, 1.2f);
        sendData(pl, false);
    }

    private static void finishNow(ServerPlayerEntity pl) {
        Entry e = DATA.get(pl.getUuid());
        if (e == null) return;
        settle(pl.getUuid(), e, null);
        if (e.track < 0) { sendData(pl, false); return; }
        long remaining = Math.max(0, e.end - System.currentTimeMillis());
        long cost = finishNowCost(remaining);
        // PREMIUM assumé : le « finir maintenant » se paie en CoinZ, façon gemmes.
        if (!CoinZ.trySpend(pl.getUuid(), cost)) {
            deny(pl, "Solde CoinZ insuffisant (" + CoinZ.format(cost) + " " + CoinZ.SYMBOL + " requis).");
            sendData(pl, false);
            return;
        }
        CoinZ.flushNow();
        e.end = System.currentTimeMillis();   // finie à l'instant
        settle(pl.getUuid(), e, pl);          // level-up + message + refresh
        // DURABILITÉ : les CoinZ sont flushés → le niveau obtenu aussi.
        dirty = false;
        save();
    }

    private static void deny(ServerPlayerEntity pl, String msg) {
        pl.sendMessage(Text.literal("§c🧪 " + msg), true);
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.BLOCK_NOTE_BLOCK_BASS.value(), SoundCategory.PLAYERS, 0.5f, 0.7f);
    }

    // ── persistance JSON dossier monde (pattern CoinZ/Votes) ────────────
    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_lab.json");
    }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        for (var en : DATA.entrySet()) {
            Entry e = en.getValue();
            JsonObject o = new JsonObject();
            // "lv" est un TABLEAU à taille libre : un ancien fichier à 5 entrées
            // se charge tel quel (nouvelles pistes à 0), un fichier à 10 entrées
            // lu par un ancien build s'arrête à ses TRACKS. Aucune clé nouvelle.
            JsonArray lv = new JsonArray();
            for (int v : e.lv) lv.add(v);
            o.add("lv", lv);
            if (e.track >= 0) {
                o.addProperty("track", e.track);
                o.addProperty("end", e.end);
            }
            // ARMEMENT — clés OPTIONNELLES : un harbor_lab.json d'avant l'armement
            // se charge tel quel (défauts 0), et un fichier neuf lu par un ancien
            // build ignore simplement ces clés. Pas de bump de format nécessaire.
            JsonArray arm = new JsonArray();
            for (int v : e.arm) arm.add(v);
            o.add("arm", arm);
            if (e.specHand != SPEC_NONE) o.addProperty("sh", e.specHand);
            if (e.specGun != SPEC_NONE) o.addProperty("sg", e.specGun);
            // JETONS — clé OPTIONNELLE (pattern sh/sg) : ancien fichier = 0,
            // fichier neuf lu par un ancien build = clé ignorée. Compat totale.
            if (e.tokens > 0) o.addProperty("tk", e.tokens);
            root.add(en.getKey().toString(), o);
        }
        try {
            SafeIO.writeString(file(), root.toString());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Sauvegarde laboratoire impossible", ex);
        }
    }

    private static void load() {
        DATA.clear();
        SALVO.clear();   // état de salve transient, jamais persisté
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (var en : root.entrySet()) {
                try {
                    JsonObject o = en.getValue().getAsJsonObject();
                    Entry e = new Entry();
                    JsonArray lv = o.getAsJsonArray("lv");
                    for (int i = 0; i < TRACKS && i < lv.size(); i++) {
                        e.lv[i] = Math.max(0, Math.min(MAX_LEVEL, lv.get(i).getAsInt()));
                    }
                    if (o.has("track")) {
                        e.track = o.get("track").getAsInt();
                        e.end = o.get("end").getAsLong();
                        if (e.track < 0 || e.track >= TRACKS) { e.track = -1; e.end = 0; }
                    }
                    // ARMEMENT (clés absentes sur un ancien fichier : défauts 0)
                    if (o.has("arm")) {
                        JsonArray arm = o.getAsJsonArray("arm");
                        for (int i = 0; i < ARM_TRACKS && i < arm.size(); i++) {
                            e.arm[i] = Math.max(0, Math.min(ARM_MAX, arm.get(i).getAsInt()));
                        }
                    }
                    if (o.has("sh")) e.specHand = Math.max(0, Math.min(2, o.get("sh").getAsInt()));
                    if (o.has("sg")) e.specGun = Math.max(0, Math.min(2, o.get("sg").getAsInt()));
                    if (o.has("tk")) e.tokens = Math.max(0, Math.min(999, o.get("tk").getAsInt()));
                    DATA.put(UUID.fromString(en.getKey()), e);
                    // recherche finie pendant l'arrêt du serveur : réglée au chargement
                    settle(UUID.fromString(en.getKey()), e, null);
                } catch (Exception ex) {
                    Harbor.LOGGER.warn("Harbor — entrée labo illisible ignorée ({})", en.getKey());
                }
            }
            Harbor.LOGGER.info("Harbor — laboratoire : {} joueur(s) chargé(s).", DATA.size());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Chargement laboratoire impossible", ex);
        }
    }
}
