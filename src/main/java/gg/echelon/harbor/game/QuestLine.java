package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.network.QuestLineActionPayload;
import gg.echelon.harbor.network.QuestLinePayload;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.item.Items;
import net.minecraft.network.packet.s2c.play.SubtitleS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleFadeS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleS2CPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.stat.Stats;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.literal;

/**
 * LIGNE DE QUÊTES DU PORT — pilier 2 de la V1 : « 3 quêtes obligatoires dès
 * l'arrivée, la 1re finie en moins de 5 minutes, récompense visible ».
 *
 * <p>DISTINCT des quêtes du jour ({@link Quests}) : ici c'est une ligne FIXE
 * et PERSISTANTE (jamais de reset), pensée comme un tutoriel qui ne dit pas
 * son nom — 3 principales qui enseignent la boucle du raft (repêcher au
 * harpon, agrandir le pont, passer à l'établi) et 3 secondaires optionnelles.
 * L'écran ({@code QuestTreeScreen}) les présente en ARBRE façon FTB.</p>
 *
 * <p>Suivi par DELTA de statistiques, même principe éprouvé que
 * {@link Quests} : à la 1re lecture on amorce ({@code last}), ensuite chaque
 * hausse du compteur crédite la progression — l'historique d'avant la quête
 * ne compte jamais. Les compteurs volatils (débris, session) fonctionnent
 * aussi : une remise à zéro ne fait jamais reculer la progression.</p>
 */
public final class QuestLine {

    private QuestLine() {}

    // ── modèle ─────────────────────────────────────────────────────────

    @FunctionalInterface interface Metric { long value(ServerPlayerEntity pl); }

    /** un nœud de l'arbre. {@code parent} : index de la principale de
     *  rattachement visuel pour les secondaires (-1 = chaîne principale). */
    private record Node(String icon, String name, String desc, int goal,
                        int gold, int xp, int keys, boolean main, int parent, Metric metric) {}

    // ── raccourcis de métriques (lisibilité de la ligne ci-dessous) ────
    private static Metric stat(net.minecraft.util.Identifier id) {
        return pl -> pl.getStatHandler().getStat(Stats.CUSTOM, id);
    }
    private static Metric meters(net.minecraft.util.Identifier id) {
        return pl -> pl.getStatHandler().getStat(Stats.CUSTOM, id) / 100L;
    }
    private static Metric used(net.minecraft.item.Item... items) {
        return pl -> { long n = 0; for (var it : items) n += pl.getStatHandler().getStat(Stats.USED, it); return n; };
    }
    private static Metric mined(net.minecraft.block.Block... blocks) {
        return pl -> { long n = 0; for (var b : blocks) n += pl.getStatHandler().getStat(Stats.MINED, b); return n; };
    }
    private static Metric killed(net.minecraft.entity.EntityType<?>... types) {
        return pl -> { long n = 0; for (var t : types) n += pl.getStatHandler().getStat(Stats.KILLED, t); return n; };
    }

    /**
     * LA LIGNE — 12 PRINCIPALES (l'ascension du mousse au loup de mer) puis
     * 18 SECONDAIRES rattachées. Ordre = index = bit du masque « réclamé » :
     * ON N'INSÈRE JAMAIS au milieu, on AJOUTE en fin (sinon les sauvegardes
     * des joueurs pointent sur les mauvaises quêtes).
     *
     * <p>Chaque objectif n'utilise que des compteurs sûrs (stats vanilla +
     * débris) et reste atteignable dans le périmètre V1 : rien ne dépend des
     * donjons, du marché ou des systèmes désactivés.</p>
     */
    private static final List<Node> LINE = List.of(
            // ══ PRINCIPALES — ACTE I : SURVIVRE (minute 0 → 20) ══
            new Node("harbor:raft_hook", "Premier butin",
                    "Repêche 3 débris flottants autour du raft avec ton harpon (dans le coffre de départ).",
                    3, 150, 120, 0, true, -1, pl -> DriftStats.collected(pl.getUuid())),
            new Node("minecraft:oak_planks", "Agrandis le pont",
                    "Pose 12 planches pour étendre ton radeau — chaque planche gagnée sur l'océan compte.",
                    12, 200, 150, 1, true, -1,
                    used(Items.OAK_PLANKS, Items.SPRUCE_PLANKS)),
            new Node("minecraft:crafting_table", "Passe à l'établi",
                    "Utilise 3 fois la table de craft du bord — c'est là que le butin devient équipement.",
                    3, 250, 200, 1, true, -1, stat(Stats.INTERACT_WITH_CRAFTING_TABLE)),
            // ══ ACTE II : S'INSTALLER ══
            new Node("minecraft:fishing_rod", "Garde-manger",
                    "Attrape 5 poissons — la mer nourrit ceux qui savent attendre.",
                    5, 300, 220, 0, true, -1, stat(Stats.FISH_CAUGHT)),
            new Node("minecraft:furnace", "Cuisine du bord",
                    "Lance 5 cuissons au fourneau ou au fumoir — fini le poisson cru.",
                    5, 300, 220, 1, true, -1,
                    pl -> pl.getStatHandler().getStat(Stats.CUSTOM, Stats.INTERACT_WITH_FURNACE)
                            + pl.getStatHandler().getStat(Stats.CUSTOM, Stats.INTERACT_WITH_SMOKER)),
            new Node("minecraft:stone_pickaxe", "Mineur des fonds",
                    "Extrais 10 blocs de pierre du plancher océanique — le raft a besoin d'os.",
                    10, 350, 250, 0, true, -1,
                    mined(net.minecraft.block.Blocks.STONE, net.minecraft.block.Blocks.COBBLESTONE,
                            net.minecraft.block.Blocks.DEEPSLATE, net.minecraft.block.Blocks.ANDESITE,
                            net.minecraft.block.Blocks.DIORITE, net.minecraft.block.Blocks.GRANITE)),
            // ══ ACTE III : S'ARMER ══
            new Node("minecraft:stone_sword", "Armé pour la nuit",
                    "Élimine 10 créatures — après le crépuscule, le large monte à bord.",
                    10, 400, 280, 1, true, -1, stat(Stats.MOB_KILLS)),
            new Node("minecraft:oak_boat", "Cap au large",
                    "Parcours 500 mètres en bateau — le raft est ta base, pas ta prison.",
                    500, 400, 280, 0, true, -1, meters(Stats.BOAT_ONE_CM)),
            new Node("minecraft:gold_nugget", "Première fortune",
                    "Gagne 1 000 pièces d'Or — vote, quêtes, pêche : tout paie.",
                    1000, 500, 320, 1, true, -1, pl -> Gold.balance(pl.getUuid())),
            // ══ ACTE IV : PROSPÉRER ══
            new Node("minecraft:grass_block", "Pied à terre",
                    "Marche 200 mètres — quelque part, il y a de la terre ferme qui t'attend.",
                    200, 500, 320, 0, true, -1, meters(Stats.WALK_ONE_CM)),
            new Node("minecraft:chest", "Maître de cale",
                    "Ouvre 20 coffres ou tonneaux — un capitaine connaît sa cargaison.",
                    20, 600, 400, 1, true, -1,
                    pl -> pl.getStatHandler().getStat(Stats.CUSTOM, Stats.OPEN_CHEST)
                            + pl.getStatHandler().getStat(Stats.CUSTOM, Stats.OPEN_BARREL)),
            new Node("minecraft:recovery_compass", "Loup de mer",
                    "Cumule 2 heures en mer — le port retient le nom de ceux qui restent.",
                    120, 800, 500, 2, true, -1,
                    pl -> pl.getStatHandler().getStat(Stats.CUSTOM, Stats.PLAY_TIME) / 1200L),

            // ══ SECONDAIRES — rattachées à la principale qu'elles prolongent ══
            new Node("minecraft:water_bucket", "Baptême du large",
                    "Nage 100 mètres — l'océan n'est pas un mur, c'est une route.",
                    100, 120, 100, 0, false, 0, meters(Stats.SWIM_ONE_CM)),
            new Node("harbor:harpoon", "Écumeur",
                    "Repêche 10 débris — tout ce qui flotte finit dans ta cale.",
                    10, 200, 150, 0, false, 0, pl -> DriftStats.collected(pl.getUuid())),
            new Node("minecraft:barrel", "Fond de cale",
                    "Ouvre 5 tonneaux — le rangement, c'est la survie.",
                    5, 120, 100, 0, false, 1, stat(Stats.OPEN_BARREL)),
            new Node("minecraft:bread", "Ration du mousse",
                    "Mange 6 pains — le coffre de départ n'est pas décoratif.",
                    6, 120, 100, 0, false, 1, used(Items.BREAD)),
            new Node("minecraft:cod", "Première prise",
                    "Attrape 1 poisson à la canne — le garde-manger du raft, c'est la mer.",
                    1, 150, 120, 0, false, 2, stat(Stats.FISH_CAUGHT)),
            new Node("minecraft:wooden_sword", "Défends le pont",
                    "Élimine 5 créatures — la nuit, le large monte à bord.",
                    5, 180, 150, 1, false, 2, stat(Stats.MOB_KILLS)),
            new Node("minecraft:tropical_fish", "Filets pleins",
                    "Attrape 15 poissons — un vrai pêcheur ne compte plus.",
                    15, 250, 200, 0, false, 3, stat(Stats.FISH_CAUGHT)),
            new Node("minecraft:trident", "Chasse-noyés",
                    "Élimine 5 noyés — ils étaient marins, comme toi. Avant.",
                    5, 250, 200, 1, false, 3, killed(net.minecraft.entity.EntityType.DROWNED)),
            new Node("minecraft:cooked_cod", "Grillades",
                    "Mange 5 poissons cuits — ta première vraie table.",
                    5, 200, 150, 0, false, 4, used(Items.COOKED_COD, Items.COOKED_SALMON)),
            new Node("minecraft:smoker", "Grand fourneau",
                    "Lance 15 cuissons — une cambuse qui tourne, c'est un équipage qui tient.",
                    15, 300, 220, 0, false, 4,
                    pl -> pl.getStatHandler().getStat(Stats.CUSTOM, Stats.INTERACT_WITH_FURNACE)
                            + pl.getStatHandler().getStat(Stats.CUSTOM, Stats.INTERACT_WITH_SMOKER)),
            new Node("minecraft:cobblestone", "Carrier des abysses",
                    "Extrais 30 blocs de pierre — les fondations d'un empire se taillent.",
                    30, 350, 250, 0, false, 5,
                    mined(net.minecraft.block.Blocks.STONE, net.minecraft.block.Blocks.COBBLESTONE,
                            net.minecraft.block.Blocks.DEEPSLATE)),
            new Node("minecraft:raw_iron", "Prospecteur",
                    "Extrais 5 minerais — le fond de l'océan cache mieux que du sable.",
                    5, 400, 280, 1, false, 5,
                    mined(net.minecraft.block.Blocks.COAL_ORE, net.minecraft.block.Blocks.COPPER_ORE,
                            net.minecraft.block.Blocks.IRON_ORE,
                            net.minecraft.block.Blocks.DEEPSLATE_COAL_ORE,
                            net.minecraft.block.Blocks.DEEPSLATE_COPPER_ORE,
                            net.minecraft.block.Blocks.DEEPSLATE_IRON_ORE)),
            new Node("minecraft:stone_axe", "Bras de fer",
                    "Inflige 500 points de dégâts — la mer respecte la poigne.",
                    500, 300, 220, 0, false, 6,
                    pl -> pl.getStatHandler().getStat(Stats.CUSTOM, Stats.DAMAGE_DEALT) / 10L),
            new Node("minecraft:skeleton_skull", "Fléau du large",
                    "Élimine 25 créatures — qu'on se le dise jusqu'aux abysses.",
                    25, 400, 280, 1, false, 6, stat(Stats.MOB_KILLS)),
            new Node("minecraft:oak_boat", "Grand cabotage",
                    "Parcours 2 000 mètres en bateau — la carte n'a pas de bord pour toi.",
                    2000, 400, 280, 0, false, 7, meters(Stats.BOAT_ONE_CM)),
            new Node("minecraft:pufferfish", "Nageur de fond",
                    "Nage 500 mètres — mi-homme, mi-poisson.",
                    500, 300, 220, 0, false, 7, meters(Stats.SWIM_ONE_CM)),
            new Node("minecraft:gold_ingot", "Trésorier",
                    "Amasse 5 000 pièces d'Or — le début d'une réputation.",
                    5000, 800, 450, 1, false, 8, pl -> Gold.balance(pl.getUuid())),
            new Node("minecraft:rabbit_foot", "Pieds marins",
                    "Saute 300 fois — l'équilibre, ça s'entretient.",
                    300, 200, 150, 0, false, 9, stat(Stats.JUMP)),

            // ══ TERRITOIRE (pilier 3) — 10 principales : chaque réclamation
            // AGRANDIT LA BORDURE du raft (cf. BORDER_REWARD + Rafts).
            new Node("minecraft:oak_fence", "Territoire I — Prendre ses marques",
                    "Repêche 25 débris. Le port récompense les travailleurs : +8 blocs de bordure.",
                    25, 300, 200, 0, true, -1, pl -> DriftStats.collected(pl.getUuid())),
            new Node("minecraft:scaffolding", "Territoire II — Chantier flottant",
                    "Pose 64 planches. Ton raft prend de l'ampleur : +8 blocs de bordure.",
                    64, 350, 220, 0, true, -1, used(Items.OAK_PLANKS, Items.SPRUCE_PLANKS)),
            new Node("minecraft:cod_bucket", "Territoire III — Eaux poissonneuses",
                    "Attrape 30 poissons. Tes filets réclament de l'espace : +10 blocs de bordure.",
                    30, 400, 250, 1, true, -1, stat(Stats.FISH_CAUGHT)),
            new Node("minecraft:stone_bricks", "Territoire IV — Carrière noyée",
                    "Extrais 100 blocs de pierre : +10 blocs de bordure.",
                    100, 450, 280, 0, true, -1,
                    mined(net.minecraft.block.Blocks.STONE, net.minecraft.block.Blocks.COBBLESTONE,
                            net.minecraft.block.Blocks.DEEPSLATE)),
            new Node("minecraft:iron_sword", "Territoire V — Zone pacifiée",
                    "Élimine 50 créatures. Des eaux sûres méritent d'être plus vastes : +12 blocs.",
                    50, 500, 320, 1, true, -1, stat(Stats.MOB_KILLS)),
            new Node("minecraft:gold_block", "Territoire VI — Concession dorée",
                    "Gagne 10 000 pièces d'Or. La capitainerie vend du large : +12 blocs.",
                    10000, 600, 360, 1, true, -1, pl -> Gold.balance(pl.getUuid())),
            new Node("minecraft:ender_chest", "Territoire VII — Grande cale",
                    "Ouvre 50 coffres ou tonneaux : +14 blocs de bordure.",
                    50, 650, 380, 1, true, -1,
                    pl -> pl.getStatHandler().getStat(Stats.CUSTOM, Stats.OPEN_CHEST)
                            + pl.getStatHandler().getStat(Stats.CUSTOM, Stats.OPEN_BARREL)),
            new Node("minecraft:mangrove_boat", "Territoire VIII — Grand tour",
                    "Parcours 5 000 mètres en bateau. Qui patrouille ses eaux les possède : +14 blocs.",
                    5000, 700, 400, 1, true, -1, meters(Stats.BOAT_ONE_CM)),
            new Node("harbor:harpoon_gun", "Territoire IX — Roi des épaves",
                    "Repêche 100 débris : +16 blocs de bordure.",
                    100, 800, 450, 2, true, -1, pl -> DriftStats.collected(pl.getUuid())),
            new Node("minecraft:beacon", "Territoire X — Seigneur des flots",
                    "Cumule 10 heures en mer. Ton pavillon se voit de loin : +20 blocs de bordure.",
                    600, 1000, 600, 3, true, -1,
                    pl -> pl.getStatHandler().getStat(Stats.CUSTOM, Stats.PLAY_TIME) / 1200L),

            // ══ TERTIAIRES (parent -2) — petites, pas importantes, mais elles
            // font vivre le raft. Récompenses modestes.
            new Node("minecraft:ladder", "Vigie",
                    "Grimpe 100 mètres — échelles, mât, vigie.",
                    100, 80, 60, 0, false, -2, meters(Stats.CLIMB_ONE_CM)),
            new Node("minecraft:leather_boots", "Discret sur le pont",
                    "Avance accroupi sur 100 mètres — on ne réveille pas l'équipage.",
                    100, 80, 60, 0, false, -2, meters(Stats.CROUCH_ONE_CM)),
            new Node("minecraft:shield", "Insubmersible",
                    "Encaisse 100 points de dégâts — et reste debout.",
                    100, 100, 80, 0, false, -2,
                    pl -> pl.getStatHandler().getStat(Stats.CUSTOM, Stats.DAMAGE_TAKEN) / 10L),
            new Node("minecraft:golden_boots", "Coureur de pont",
                    "Sprinte 1 000 mètres — d'un bout à l'autre du raft.",
                    1000, 100, 80, 0, false, -2, meters(Stats.SPRINT_ONE_CM)),
            new Node("minecraft:red_bed", "Nuits à quai",
                    "Dors 3 fois — même un loup de mer ferme l'œil.",
                    3, 100, 80, 0, false, -2, stat(Stats.SLEEP_IN_BED)),
            new Node("minecraft:bundle", "Partageur",
                    "Jette 20 objets — l'équipage se sert, c'est ça un port.",
                    20, 80, 60, 0, false, -2, stat(Stats.DROP)));

    /** bordure gagnée par quête (index LINE → blocs) — lue par Rafts. */
    private static final Map<Integer, Integer> BORDER_REWARD = Map.of(
            30, 8, 31, 8, 32, 10, 33, 10, 34, 12, 35, 12, 36, 14, 37, 14, 38, 16, 39, 20);

    /** somme des bonus de bordure des quêtes Territoire réclamées. */
    public static int borderBonus(UUID id) {
        Entry e = DATA.get(id);
        if (e == null) return 0;
        int total = 0;
        for (var en : BORDER_REWARD.entrySet()) {
            if ((e.claimed & (1L << en.getKey())) != 0) total += en.getValue();
        }
        return total;
    }

    // ── état par joueur ────────────────────────────────────────────────
    private static final class Entry {
        final long[] prog = new long[LINE.size()];
        final long[] last = new long[LINE.size()];
        long claimed;              // bitmask (46 quêtes → LONG obligatoire, int déborde à 32)
        boolean introShown;        // titre « 3 quêtes t'attendent » déjà joué
        Entry() { java.util.Arrays.fill(last, -1L); }
    }

    private static final Map<UUID, Entry> DATA = new HashMap<>();
    /** joueurs dont le titre d'accueil est en compte à rebours (ticks). */
    private static final Map<UUID, Integer> INTRO_IN = new HashMap<>();
    private static MinecraftServer server;
    private static volatile boolean dirty;

    /** « ⚓ 3 quêtes t'attendent » — joué UNE fois, à la 1re arrivée à bord. */
    private static void intro(ServerPlayerEntity pl) {
        Entry e = get(pl.getUuid());
        if (e.introShown) return;
        e.introShown = true;
        dirty = true;
        pl.networkHandler.sendPacket(new TitleFadeS2CPacket(10, 70, 15));
        pl.networkHandler.sendPacket(new TitleS2CPacket(
                Text.literal("⚓ 3 quêtes t'attendent").styled(s -> s.withColor(0x5AE68C).withBold(true))));
        pl.networkHandler.sendPacket(new SubtitleS2CPacket(
                Text.literal("/quetes — ta première prime est à 5 minutes").styled(s -> s.withColor(0xE8F5EC))));
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.BLOCK_NOTE_BLOCK_CHIME.value(), SoundCategory.PLAYERS, 0.8f, 1.1f);
    }

    // ═══════════════════════════════════════════════════════════════════

    public static void init() {
        PayloadTypeRegistry.playS2C().register(QuestLinePayload.ID, QuestLinePayload.CODEC);
        PayloadTypeRegistry.playC2S().register(QuestLineActionPayload.ID, QuestLineActionPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(QuestLineActionPayload.ID, (payload, ctx) ->
                ctx.player().server.execute(() -> handle(ctx.player(), payload)));

        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());

        // ARRIVÉE SUR LE RADEAU : amorce des compteurs, puis annonce unique —
        // le TP au raft est forcé à la connexion (Rafts), donc 3 s après le
        // JOIN le joueur est à bord et le titre tombe au bon moment.
        ServerPlayConnectionEvents.JOIN.register((handler, sender, srv) -> {
            ServerPlayerEntity pl = handler.player;
            Entry e = get(pl.getUuid());
            prime(pl, e);
            // 3 s de délai (compte à rebours dans le tick ci-dessous) : le TP
            // vers le raft vient d'avoir lieu, le titre tombe une fois à bord.
            if (!e.introShown) INTRO_IN.put(pl.getUuid(), 60);
        });

        // suivi : 1 lecture/s par joueur, flush périodique (jamais par frame)
        Perf.tick("questline", srv -> {
            int t = srv.getTicks();
            if (!INTRO_IN.isEmpty()) {
                INTRO_IN.replaceAll((id, left) -> left - 1);
                INTRO_IN.entrySet().removeIf(en -> {
                    if (en.getValue() > 0) return false;
                    ServerPlayerEntity pl = srv.getPlayerManager().getPlayer(en.getKey());
                    if (pl != null) intro(pl);
                    return true;
                });
            }
            if (t % 20 == 0) {
                for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) track(pl);
            }
            if (dirty && t % 1200 == 0) { dirty = false; save(); }
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            // /quetes = L'ARBRE (l'entrée principale du pilier 2).
            // Les quêtes du jour restent sur /daily (cf. Quests).
            for (String name : new String[]{"quetes", "quests"}) {
                dispatcher.register(literal(name).executes(c -> {
                    ServerPlayerEntity pl = c.getSource().getPlayer();
                    if (pl != null) send(pl, true);
                    return 1;
                }));
            }
        });
    }

    // ── suivi ──────────────────────────────────────────────────────────

    private static Entry get(UUID id) { return DATA.computeIfAbsent(id, k -> new Entry()); }

    private static long read(Node n, ServerPlayerEntity pl) {
        try { return n.metric().value(pl); } catch (Exception ex) { return 0L; }
    }

    /** 1re lecture = base : l'historique d'avant la quête ne compte pas. */
    private static void prime(ServerPlayerEntity pl, Entry e) {
        for (int i = 0; i < LINE.size(); i++) {
            if (e.last[i] < 0) e.last[i] = read(LINE.get(i), pl);
        }
    }

    private static void track(ServerPlayerEntity pl) {
        Entry e = get(pl.getUuid());
        for (int i = 0; i < LINE.size(); i++) {
            Node n = LINE.get(i);
            if ((e.claimed & (1L << i)) != 0) continue;
            long now = read(n, pl);
            if (e.last[i] < 0) { e.last[i] = now; continue; }
            long delta = now - e.last[i];
            e.last[i] = now;
            if (delta <= 0) continue;
            long before = e.prog[i];
            e.prog[i] = Math.min(n.goal(), before + delta);
            dirty = true;
            if (before < n.goal() && e.prog[i] >= n.goal()) {
                Notify.info(pl, Text.literal("⚓ ").setStyle(Chat.style(0x5AE68C))
                        .append(Text.literal("Quête terminée — ").setStyle(Chat.style(0xE8F5EC)))
                        .append(Text.literal(n.name()).setStyle(Chat.style(0xFFD060)))
                        .append(Text.literal("  §7/quetes pour réclamer")));
                pl.getServerWorld().playSound(null, pl.getBlockPos(),
                        SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP, SoundCategory.PLAYERS, 0.7f, 1.4f);
            }
        }
    }

    // ── réseau ─────────────────────────────────────────────────────────

    private static void handle(ServerPlayerEntity pl, QuestLineActionPayload p) {
        if (p.op() == QuestLineActionPayload.OP_REFRESH) { track(pl); send(pl, false); return; }
        if (p.op() != QuestLineActionPayload.OP_CLAIM) return;
        int i = p.index();
        if (i < 0 || i >= LINE.size()) return;
        Entry e = get(pl.getUuid());
        Node n = LINE.get(i);
        if ((e.claimed & (1L << i)) != 0 || e.prog[i] < n.goal()) { send(pl, false); return; }
        e.claimed |= (1L << i);
        dirty = true;
        if (n.gold() > 0) Gold.add(pl.getUuid(), n.gold());
        if (n.xp() > 0) BattlePass.addXp(pl, n.xp(), "quête " + n.name());
        if (n.keys() > 0) Crates.giveKey(pl, n.keys());
        Integer border = BORDER_REWARD.get(i);
        if (border != null) {
            Notify.info(pl, Text.literal("🧱 ").setStyle(Chat.style(0x5AE68C))
                    .append(Text.literal("Ton territoire s'agrandit de " + border + " blocs !")
                            .setStyle(Chat.style(0xFFD060))));
            Rafts.refreshBorder(pl);   // effet IMMÉDIAT — le pilier 3 se VOIT
        }
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.ENTITY_PLAYER_LEVELUP, SoundCategory.PLAYERS, 0.5f, 1.6f);
        send(pl, false);
    }

    private static void send(ServerPlayerEntity pl, boolean open) {
        Entry e = get(pl.getUuid());
        prime(pl, e);
        List<QuestLinePayload.Row> rows = new ArrayList<>(LINE.size());
        for (int i = 0; i < LINE.size(); i++) {
            Node n = LINE.get(i);
            rows.add(new QuestLinePayload.Row(n.icon(), n.name(), n.desc(),
                    e.prog[i], n.goal(), n.gold(), n.xp(), n.keys(), n.main(), n.parent(),
                    BORDER_REWARD.getOrDefault(i, 0)));
        }
        ServerPlayNetworking.send(pl, new QuestLinePayload(rows, e.claimed, open));
    }

    // ── persistance (harbor_questline.json, dossier du monde) ──────────

    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_questline.json");
    }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        for (Map.Entry<UUID, Entry> en : DATA.entrySet()) {
            Entry e = en.getValue();
            JsonObject o = new JsonObject();
            o.addProperty("claimed", e.claimed);
            o.addProperty("intro", e.introShown);
            StringBuilder sb = new StringBuilder();
            for (long p : e.prog) sb.append(p).append(',');
            o.addProperty("prog", sb.toString());
            root.add(en.getKey().toString(), o);
        }
        try {
            Files.writeString(file(), root.toString());
        } catch (Exception ex) {
            Harbor.LOGGER.warn("QuestLine — sauvegarde impossible : {}", ex.toString());
        }
    }

    private static void load() {
        DATA.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f)).getAsJsonObject();
            for (String key : root.keySet()) {
                try {
                    JsonObject o = root.getAsJsonObject(key);
                    Entry e = new Entry();
                    e.claimed = o.get("claimed").getAsLong();
                    e.introShown = o.has("intro") && o.get("intro").getAsBoolean();
                    String[] parts = o.get("prog").getAsString().split(",");
                    for (int i = 0; i < Math.min(parts.length, e.prog.length); i++) {
                        if (!parts[i].isEmpty()) e.prog[i] = Long.parseLong(parts[i]);
                    }
                    DATA.put(UUID.fromString(key), e);
                } catch (Exception ignored) { /* entrée corrompue : on passe */ }
            }
        } catch (Exception ex) {
            Harbor.LOGGER.warn("QuestLine — chargement impossible : {}", ex.toString());
        }
    }
}
