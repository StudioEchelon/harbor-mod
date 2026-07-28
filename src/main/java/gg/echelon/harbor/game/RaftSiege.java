package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.HarborUndead;
import gg.echelon.harbor.entity.CrewSkeletonEntity;
import gg.echelon.harbor.entity.DriftEntity;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.boss.BossBar;
import net.minecraft.entity.boss.ServerBossBar;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.s2c.play.SubtitleS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleFadeS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleS2CPacket;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Rarity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Heightmap;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.literal;

/**
 * ASSAUT DU RAFT — le siège en <b>vagues numérotées</b> des morts-vivants
 * marins ({@link HarborUndead}). C'est l'événement « arène » d'Harbor : court,
 * intense, télégraphié et récompensé, par opposition à la
 * <b>lune de sang</b> ({@code OceanEvents}) qui est ambiante, nocturne et
 * diffuse sur toute une nuit.
 *
 * <h2>Déroulé</h2>
 * <ol>
 *   <li>Télégraphe de {@value #PREP_TICKS} ticks (8 s) : titre, cloche, bossbar
 *       de décompte — le temps de poser ses défenses.</li>
 *   <li>{@value #WAVES} vagues numérotées, annoncées au titre + son, de
 *       composition et de taille croissantes (cf. {@link #composition(int)}) :
 *       les canonniers arrivent vague 3, la sorcière des récifs vague 4, et la
 *       vague 5 empile les deux.</li>
 *   <li>{@value #BREAK_TICKS} ticks (6 s) de répit entre deux vagues.</li>
 *   <li>Récompense finale <b>proportionnelle au nombre de vagues tenues</b>
 *       (Or, XP de pass, XP vanilla, loot), avec un bonus de série complète.</li>
 * </ol>
 *
 * <h2>Verrou anti-collision avec la lune de sang</h2>
 * Les deux systèmes ne tournent JAMAIS ensemble, et le verrou est
 * <b>bidirectionnel</b> :
 * <ul>
 *   <li>{@link #tryStart} refuse de démarrer si
 *       {@link OceanEvents#bloodMoonActive(UUID)} — que le déclencheur soit la
 *       cloche, la commande ou le métronome ;</li>
 *   <li>le tirage de lune de sang au crépuscule (et {@code /ocean sang}) est
 *       sauté si {@link #isActive(UUID)} — un assaut dure 3-8 min, la nuit
 *       suivante retentera sa chance.</li>
 * </ul>
 * Corollaire : les deux populations de mobs ne se cumulent jamais autour d'un
 * même joueur, donc les caps ne s'additionnent pas.
 *
 * <h2>Anti-lag</h2>
 * <ul>
 *   <li>{@value #MOB_CAP} assiégeants VIVANTS simultanés dans
 *       {@value #CAP_RADIUS} blocs — même valeur que le cap de la lune de sang.
 *       Le reste de la vague attend dans une file et sort au fur et à mesure des
 *       morts ; la plus grosse vague (8) reste donc sous le cap.</li>
 *   <li>tout ce qui porte {@link #SIEGE_TAG} est <b>effacé à la fin</b>
 *       (victoire, échec, abandon), ainsi que les sbires invoqués par les
 *       sorcières du siège (suivies par id).</li>
 *   <li>abandon propre si le joueur se déconnecte, meurt, change de monde ou
 *       s'éloigne de plus de {@value #LEASH} blocs du centre.</li>
 *   <li>un seul assaut par joueur, boucle scrutée 2×/s.</li>
 * </ul>
 *
 * <h2>Déclencheurs</h2>
 * {@code /assaut} (perm {@code harbor.command.oceanevent}) · la
 * <b>cloche d'alarme</b> ({@link #ALARM_BELL}, clic droit, consommée) · le
 * métronome raft d'{@code OceanEvents} (rare, réservé aux vétérans).
 */
public final class RaftSiege {

    private RaftSiege() {}

    // ── réglages ──────────────────────────────────────────────────────
    /** tag porté par tout assiégeant — sert au cap ET au nettoyage final. */
    public static final String SIEGE_TAG = "harbor_raft_siege";
    /** nombre de vagues d'une série complète. */
    public static final int WAVES = 5;
    /** assiégeants vivants simultanés dans {@link #CAP_RADIUS} (= cap lune de sang). */
    private static final int MOB_CAP = 10;
    private static final int CAP_RADIUS = 48;
    /** télégraphe avant la vague 1. */
    private static final int PREP_TICKS = 20 * 8;
    /** répit entre deux vagues. */
    private static final int BREAK_TICKS = 20 * 6;
    /** au-delà, la vague est déclarée perdue (le joueur ne suit pas). */
    private static final int WAVE_TIMEOUT = 20 * 100;
    /** distance max au centre avant abandon. */
    private static final int LEASH = 80;
    /** distance à partir de laquelle on prévient qu'on s'éloigne. */
    private static final int LEASH_WARN = 48;
    /** pas de la boucle (2 scrutations/s). */
    private static final int STEP = 10;

    // ── récompenses ───────────────────────────────────────────────────
    private static final int GOLD_PER_WAVE = 30;
    private static final int GOLD_FULL_BONUS = 50;
    private static final int BP_XP_PER_WAVE = 15;
    private static final int BP_XP_FULL_BONUS = 40;
    private static final int VANILLA_XP_PER_WAVE = 20;

    /** la cloche d'alarme : consommée au clic droit, déclenche un assaut. */
    public static Item ALARM_BELL;

    // ── phases ────────────────────────────────────────────────────────
    private static final int PREP = 0, COMBAT = 1, BREAK = 2;

    private static final class Siege {
        UUID player;
        ServerWorld world;
        Vec3d center;
        int phase = PREP;
        int timer = PREP_TICKS;     // décompte de PREP / BREAK
        int wave;                   // vague en cours (0 pendant le télégraphe)
        int waveSize;               // effectif nominal de la vague en cours
        int elapsed;                // ticks écoulés dans la vague en cours
        int cleared;                // vagues intégralement nettoyées
        /** ce qu'il reste à faire apparaître (retenu par le cap). */
        final List<EntityType<?>> queue = new ArrayList<>();
        /** assiégeants vivants suivis. */
        final Set<UUID> mobs = new HashSet<>();
        /** ids des sorcières du siège — leurs sbires sont effacés avec elles. */
        final Set<Integer> witches = new HashSet<>();
        ServerBossBar bar;
    }

    private static final List<Siege> SIEGES = new ArrayList<>();

    // ══════════════════════════════════════════════════════════════════
    //  init
    // ══════════════════════════════════════════════════════════════════
    public static void init() {
        ALARM_BELL = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "alarm_bell"),
                new gg.echelon.harbor.item.AlarmBellItem(new Item.Settings()
                        .maxCount(4).rarity(Rarity.RARE)
                        .component(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true)));

        // onglet créatif Harbor (pattern HarborUndead : on n'édite pas HarborBlocks)
        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"))).register(e -> e.add(ALARM_BELL));

        ServerTickEvents.END_SERVER_TICK.register(srv -> Perf.time("ocean/siege", () -> tick(srv)));

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("assaut")
                        .requires(gg.echelon.harbor.game.perms.Perms.req(
                                gg.echelon.harbor.game.perms.PermNodes.OCEANEVENT))
                        .executes(ctx -> {
                            ServerPlayerEntity pl = ctx.getSource().getPlayer();
                            return pl != null && tryStart(pl, "commande") ? 1 : 0;
                        })
                        .then(literal("stop").executes(ctx -> {
                            ServerPlayerEntity pl = ctx.getSource().getPlayer();
                            if (pl == null) return 0;
                            Siege s = byPlayer(pl.getUuid());
                            if (s == null) {
                                pl.sendMessage(Text.literal("§7Aucun assaut en cours."), false);
                                return 0;
                            }
                            finish(s, pl, false, "§7⚓ Assaut interrompu.");
                            SIEGES.remove(s);
                            return 1;
                        }))));
    }

    // ══════════════════════════════════════════════════════════════════
    //  API publique (cloche, commande, métronome, verrou lune de sang)
    // ══════════════════════════════════════════════════════════════════

    /** un assaut est-il en cours pour ce joueur ? (verrou lu par la lune de sang) */
    public static boolean isActive(UUID player) {
        return byPlayer(player) != null;
    }

    /**
     * Tente de lancer un assaut. Refuse (avec message) si un assaut tourne déjà,
     * si la LUNE DE SANG est levée sur ce joueur, ou si le joueur n'est pas en mer.
     *
     * @param origin trace lisible du déclencheur (« cloche », « commande », « mer »)
     * @return vrai si l'assaut a démarré
     */
    public static boolean tryStart(ServerPlayerEntity pl, String origin) {
        if (pl == null || !pl.isAlive()) return false;
        if (isActive(pl.getUuid())) {
            pl.sendMessage(Text.literal("§c⚔ Un assaut fait déjà rage — termine-le d'abord."), true);
            return false;
        }
        // VERROU : jamais en même temps que la lune de sang (pression diffuse
        // nocturne) — les deux populations de mobs ne se cumulent pas.
        if (OceanEvents.bloodMoonActive(pl.getUuid())) {
            pl.sendMessage(Text.literal("§4🌒 §cLa lune de sang règne déjà sur ces eaux — "
                    + "attends l'aube pour sonner l'alarme."), true);
            return false;
        }
        if (!atSea(pl)) {
            pl.sendMessage(Text.literal("§c⚓ Il faut être en mer, sur ton raft, pour être assiégé."), true);
            return false;
        }
        start(pl, origin);
        return true;
    }

    // ══════════════════════════════════════════════════════════════════
    //  démarrage
    // ══════════════════════════════════════════════════════════════════
    private static void start(ServerPlayerEntity pl, String origin) {
        ServerWorld w = pl.getServerWorld();
        Siege s = new Siege();
        s.player = pl.getUuid();
        s.world = w;
        s.center = new Vec3d(pl.getX(), pl.getY(), pl.getZ());
        s.bar = new ServerBossBar(Text.literal("§c⚔ Assaut du raft"),
                BossBar.Color.RED, BossBar.Style.NOTCHED_10);
        s.bar.addPlayer(pl);
        SIEGES.add(s);

        pl.networkHandler.sendPacket(new TitleFadeS2CPacket(8, 55, 12));
        pl.networkHandler.sendPacket(new TitleS2CPacket(Text.literal("§c⚔ ASSAUT DU RAFT ⚔")));
        pl.networkHandler.sendPacket(new SubtitleS2CPacket(
                Text.literal("§7" + WAVES + " vagues — tiens ta coque…")));
        pl.sendMessage(Text.literal("§c⚔ ASSAUT DU RAFT §f— §7" + WAVES
                + " vagues d'assaillants montent à l'abordage. Tiens jusqu'au bout : "
                + "la prime grimpe à chaque vague. §8(" + origin + ")"), false);
        w.playSound(null, pl.getBlockPos(), SoundEvents.EVENT_RAID_HORN.value(),
                SoundCategory.AMBIENT, 1.4f, 0.85f);
        w.playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_BELL_RESONATE,
                SoundCategory.AMBIENT, 1.2f, 0.7f);
    }

    // ══════════════════════════════════════════════════════════════════
    //  boucle
    // ══════════════════════════════════════════════════════════════════
    private static void tick(MinecraftServer srv) {
        if (SIEGES.isEmpty()) return;
        if (srv.getOverworld().getTime() % STEP != 0) return;

        for (Iterator<Siege> it = SIEGES.iterator(); it.hasNext(); ) {
            Siege s = it.next();
            ServerPlayerEntity pl = srv.getPlayerManager().getPlayer(s.player);

            // ── abandons propres ──────────────────────────────────────
            if (pl == null || pl.getServerWorld() != s.world) {   // déconnecté / changé de monde
                cleanup(s);
                it.remove();
                continue;
            }
            if (!pl.isAlive()) {
                finish(s, pl, false, "§c☠ Tu es tombé — les assaillants refluent.");
                it.remove();
                continue;
            }
            double d2 = pl.squaredDistanceTo(s.center.x, pl.getY(), s.center.z);
            if (d2 > (double) LEASH * LEASH) {
                finish(s, pl, false, "§c⚓ Tu as quitté la zone — l'assaut se disperse.");
                it.remove();
                continue;
            }
            if (d2 > (double) LEASH_WARN * LEASH_WARN) {
                pl.sendMessage(Text.literal("§e⚠ Reviens vers ton raft ou l'assaut se dispersera !"), true);
            }

            boolean done = switch (s.phase) {
                case PREP -> tickPrep(s, pl);
                case COMBAT -> tickCombat(s, pl);
                default -> tickBreak(s, pl);
            };
            if (done) it.remove();
        }
    }

    /** télégraphe : décompte + cloche, puis vague 1. */
    private static boolean tickPrep(Siege s, ServerPlayerEntity pl) {
        s.timer -= STEP;
        int left = Math.max(0, (s.timer + 19) / 20);
        s.bar.setColor(BossBar.Color.BLUE);
        s.bar.setName(Text.literal("§b⚓ Vague 1 dans " + left + " s — prépare-toi"));
        s.bar.setPercent(clamp01(1f - (float) s.timer / PREP_TICKS));
        if (s.timer % 20 == 0) {
            s.world.playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_BELL_USE,
                    SoundCategory.AMBIENT, 1f, 0.6f);
        }
        if (s.timer <= 0) beginWave(s, pl, 1);
        return false;
    }

    /** répit entre deux vagues. */
    private static boolean tickBreak(Siege s, ServerPlayerEntity pl) {
        s.timer -= STEP;
        int left = Math.max(0, (s.timer + 19) / 20);
        s.bar.setColor(BossBar.Color.GREEN);
        s.bar.setName(Text.literal("§a✔ Vague " + s.cleared + "/" + WAVES
                + " tenue — vague " + (s.cleared + 1) + " dans " + left + " s"));
        s.bar.setPercent(clamp01(1f - (float) s.timer / BREAK_TICKS));
        if (s.timer <= 0) beginWave(s, pl, s.cleared + 1);
        return false;
    }

    /** cœur du siège : file de spawn plafonnée, suivi des vivants, fin de vague. */
    private static boolean tickCombat(Siege s, ServerPlayerEntity pl) {
        ServerWorld w = s.world;
        s.elapsed += STEP;

        // 1) purge des morts / disparus
        s.mobs.removeIf(u -> {
            Entity e = w.getEntity(u);
            return e == null || !e.isAlive();
        });

        // 2) sortie de file, sous CAP DUR (mêmes 10 vivants dans 48 blocs que la
        //    lune de sang) — 2 apparitions max par scrutation pour lisser la charge
        int alive = aliveNear(s, pl);
        int budget = 2;
        while (!s.queue.isEmpty() && alive < MOB_CAP && budget-- > 0) {
            EntityType<?> type = s.queue.get(0);
            if (!spawnOne(s, pl, type)) break;      // pas de place valide ce tick : on retente plus tard
            s.queue.remove(0);
            alive++;
        }

        // 3) vague nettoyée ?
        if (s.queue.isEmpty() && s.mobs.isEmpty()) {
            s.cleared++;
            if (s.cleared >= WAVES) {
                finish(s, pl, true, null);
                return true;
            }
            s.phase = BREAK;
            s.timer = BREAK_TICKS;
            w.playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME,
                    SoundCategory.AMBIENT, 1f, 1.2f);
            pl.sendMessage(Text.literal("§a✔ Vague " + s.cleared + "/" + WAVES
                    + " repoussée §7— la suivante arrive."), false);
            return false;
        }

        // 4) vague trop longue : le joueur ne suit pas, on arrête là
        if (s.elapsed >= WAVE_TIMEOUT) {
            finish(s, pl, false, "§c⌛ La vague " + s.wave + " t'a submergé — l'assaut s'achève.");
            return true;
        }

        // 5) bossbar : compteur d'ennemis restants
        int remaining = s.queue.size() + s.mobs.size();
        s.bar.setColor(BossBar.Color.RED);
        s.bar.setName(Text.literal("§c⚔ Vague " + s.wave + "/" + WAVES
                + " §8· §f" + remaining + " ennemi" + (remaining > 1 ? "s" : "") + " restant"
                + (remaining > 1 ? "s" : "")));
        s.bar.setPercent(clamp01(s.waveSize == 0 ? 0f : (float) remaining / s.waveSize));
        return false;
    }

    // ══════════════════════════════════════════════════════════════════
    //  vagues
    // ══════════════════════════════════════════════════════════════════
    /**
     * Composition d'une vague — difficulté croissante en NOMBRE et en NATURE :
     * <pre>
     *  1 · 3 mobs — 2 corsaires noyés, 1 squelette d'équipage        (mêlée pure)
     *  2 · 4 mobs — 2 corsaires, 1 squelette, 1 marcheur de glace    (il marche sur l'eau)
     *  3 · 5 mobs — 2 corsaires, 1 squelette, 1 CANONNIER, 1 marcheur (tir en cloche)
     *  4 · 6 mobs — 2 corsaires, 2 squelettes, 1 canonnier, 1 SORCIÈRE (invocations)
     *  5 · 8 mobs — 2 corsaires, 2 squelettes, 2 canonniers, 1 sorcière, 1 marcheur
     * </pre>
     * Total série complète : <b>26 assaillants</b>. La plus grosse vague (8)
     * reste sous le cap de {@value #MOB_CAP} vivants.
     */
    private static List<EntityType<?>> composition(int wave) {
        List<EntityType<?>> l = new ArrayList<>();
        switch (wave) {
            case 1 -> {
                l.add(HarborUndead.CORSAIR_DROWNED);
                l.add(HarborUndead.CREW_SKELETON);
                l.add(HarborUndead.CORSAIR_DROWNED);
            }
            case 2 -> {
                l.add(HarborUndead.CORSAIR_DROWNED);
                l.add(HarborUndead.CREW_SKELETON);
                l.add(HarborUndead.CORSAIR_DROWNED);
                l.add(HarborUndead.ICE_WALKER);
            }
            case 3 -> {
                l.add(HarborUndead.CORSAIR_DROWNED);
                l.add(HarborUndead.CREW_SKELETON);
                l.add(HarborUndead.CANNONEER_SKELETON);
                l.add(HarborUndead.CORSAIR_DROWNED);
                l.add(HarborUndead.ICE_WALKER);
            }
            case 4 -> {
                l.add(HarborUndead.CORSAIR_DROWNED);
                l.add(HarborUndead.CREW_SKELETON);
                l.add(HarborUndead.CANNONEER_SKELETON);
                l.add(HarborUndead.REEF_WITCH);
                l.add(HarborUndead.CORSAIR_DROWNED);
                l.add(HarborUndead.CREW_SKELETON);
            }
            default -> {
                l.add(HarborUndead.CORSAIR_DROWNED);
                l.add(HarborUndead.CREW_SKELETON);
                l.add(HarborUndead.CANNONEER_SKELETON);
                l.add(HarborUndead.REEF_WITCH);
                l.add(HarborUndead.CORSAIR_DROWNED);
                l.add(HarborUndead.CANNONEER_SKELETON);
                l.add(HarborUndead.CREW_SKELETON);
                l.add(HarborUndead.ICE_WALKER);
            }
        }
        return l;
    }

    /** intitulé de la menace nouvelle d'une vague (sous-titre). */
    private static String flavor(int wave) {
        return switch (wave) {
            case 1 -> "§7Ils montent à l'abordage.";
            case 2 -> "§7Quelque chose marche sur l'eau…";
            case 3 -> "§7Un canonnier a pris position — bouge !";
            case 4 -> "§5Une sorcière des récifs lève ses sbires.";
            default -> "§4La dernière vague. Tout y passe.";
        };
    }

    private static void beginWave(Siege s, ServerPlayerEntity pl, int wave) {
        s.phase = COMBAT;
        s.wave = wave;
        s.elapsed = 0;
        s.queue.clear();
        s.queue.addAll(composition(wave));
        s.waveSize = s.queue.size();

        pl.networkHandler.sendPacket(new TitleFadeS2CPacket(5, 35, 10));
        pl.networkHandler.sendPacket(new TitleS2CPacket(
                Text.literal("§c⚔ VAGUE " + wave + " §8/ §7" + WAVES)));
        pl.networkHandler.sendPacket(new SubtitleS2CPacket(Text.literal(flavor(wave))));
        ServerWorld w = s.world;
        w.playSound(null, pl.getBlockPos(), SoundEvents.EVENT_RAID_HORN.value(),
                SoundCategory.AMBIENT, 1.1f, 0.75f + wave * 0.05f);
        if (wave >= 4) {
            w.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_RAVAGER_ROAR,
                    SoundCategory.AMBIENT, 0.9f, 0.6f);
        }
    }

    // ══════════════════════════════════════════════════════════════════
    //  spawn
    // ══════════════════════════════════════════════════════════════════
    /** assiégeants vivants (tagués) dans {@value #CAP_RADIUS} blocs — le cap dur. */
    private static int aliveNear(Siege s, ServerPlayerEntity pl) {
        return s.world.getEntitiesByClass(MobEntity.class, pl.getBoundingBox().expand(CAP_RADIUS),
                e -> e.isAlive() && e.getCommandTags().contains(SIEGE_TAG)).size();
    }

    /**
     * Pose UN assiégeant en anneau 14-24 blocs autour du joueur, rabattu dans la
     * bordure du monde-radeau ({@link DriftEntity#clampToReach}) comme le font
     * les débris et la lune de sang. Les corsaires arrivent entre deux eaux, le
     * reste à la surface (mêmes règles que le spawner naturel).
     */
    private static boolean spawnOne(Siege s, ServerPlayerEntity pl, EntityType<?> type) {
        ServerWorld w = s.world;
        boolean underwater = type == HarborUndead.CORSAIR_DROWNED;
        for (int tries = 0; tries < 6; tries++) {
            double ang = w.random.nextDouble() * Math.PI * 2;
            double dist = 14 + w.random.nextDouble() * 10;
            double x = pl.getX() + Math.cos(ang) * dist;
            double z = pl.getZ() + Math.sin(ang) * dist;
            Vec3d in = DriftEntity.clampToReach(w, pl.getX(), pl.getZ(), x, z, 4);
            if (in == null) continue;
            x = in.x; z = in.z;
            if (!w.isChunkLoaded(((int) x) >> 4, ((int) z) >> 4)) continue;
            int top = w.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, (int) x, (int) z);
            double y;
            if (underwater) {
                int depth = 2 + w.random.nextInt(4);
                BlockPos p = new BlockPos((int) x, top - depth, (int) z);
                if (!w.getFluidState(p).isIn(FluidTags.WATER)) continue;
                y = top - depth;
            } else {
                BlockPos p = new BlockPos((int) x, top - 1, (int) z);
                if (!w.getFluidState(p).isIn(FluidTags.WATER)
                        && !w.getBlockState(p).isSolidBlock(w, p)) continue;
                y = top;
            }
            Entity e = HarborUndead.spawnUndead(w, type, x, y, z);
            if (e == null) continue;
            e.addCommandTag(SIEGE_TAG);
            if (e instanceof MobEntity mob) {
                mob.setPersistent();           // ne despawn pas au milieu d'une vague
                mob.setTarget(pl);
            }
            if (type == HarborUndead.REEF_WITCH) s.witches.add(e.getId());
            s.mobs.add(e.getUuid());
            w.spawnParticles(ParticleTypes.SPLASH, x, top + 0.4, z, 14, 0.5, 0.3, 0.5, 0.1);
            w.spawnParticles(ParticleTypes.SOUL_FIRE_FLAME, x, top + 0.8, z, 6, 0.3, 0.4, 0.3, 0.01);
            return true;
        }
        return false;
    }

    // ══════════════════════════════════════════════════════════════════
    //  fin + récompenses
    // ══════════════════════════════════════════════════════════════════
    /**
     * Clôt l'assaut. La prime est <b>proportionnelle aux vagues tenues</b> :
     * {@value #GOLD_PER_WAVE} ⛃ + {@value #BP_XP_PER_WAVE} XP de pass +
     * {@value #VANILLA_XP_PER_WAVE} XP vanilla par vague, plus un coffre de loot
     * par vague. Série complète ({@value #WAVES}/{@value #WAVES}) : bonus de
     * {@value #GOLD_FULL_BONUS} ⛃ et {@value #BP_XP_FULL_BONUS} XP de pass, un
     * os rituel maudit garanti, et 35 % de chance de récupérer une cloche.
     */
    private static void finish(Siege s, ServerPlayerEntity pl, boolean success, String failMsg) {
        cleanup(s);
        if (pl == null) return;

        int gold = s.cleared * GOLD_PER_WAVE + (success ? GOLD_FULL_BONUS : 0);
        int bpXp = s.cleared * BP_XP_PER_WAVE + (success ? BP_XP_FULL_BONUS : 0);
        if (gold > 0) Gold.add(pl.getUuid(), gold);
        if (bpXp > 0) BattlePass.addXp(pl, bpXp, "assaut du raft");
        if (s.cleared > 0) pl.addExperience(s.cleared * VANILLA_XP_PER_WAVE);

        ServerWorld w = s.world;
        if (success) {
            pl.networkHandler.sendPacket(new TitleFadeS2CPacket(8, 60, 15));
            pl.networkHandler.sendPacket(new TitleS2CPacket(Text.literal("§6⚔ RAFT TENU ⚔")));
            pl.networkHandler.sendPacket(new SubtitleS2CPacket(
                    Text.literal("§e" + WAVES + " vagues repoussées")));
            w.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_PLAYER_LEVELUP,
                    SoundCategory.PLAYERS, 0.9f, 1.2f);
            w.playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME,
                    SoundCategory.AMBIENT, 1f, 0.9f);
            pl.sendMessage(Text.literal("§6⚔ ASSAUT REPOUSSÉ §f— §a" + s.cleared + "/" + WAVES
                    + " vagues §7· §6+" + gold + " " + Gold.SYMBOL + " §7· §b+" + bpXp
                    + " XP de pass§7."), false);
        } else {
            if (failMsg != null) pl.sendMessage(Text.literal(failMsg), false);
            w.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_ELDER_GUARDIAN_CURSE,
                    SoundCategory.AMBIENT, 0.9f, 0.7f);
            if (s.cleared > 0) {
                pl.sendMessage(Text.literal("§7Tu as tout de même tenu §f" + s.cleared + "/" + WAVES
                        + " §7vagues §7· §6+" + gold + " " + Gold.SYMBOL + " §7· §b+" + bpXp
                        + " XP de pass§7."), false);
            } else {
                pl.sendMessage(Text.literal("§8Pas une seule vague tenue — aucune prime."), false);
            }
        }
        dropLoot(w, pl, s.cleared, success);
    }

    /** un lot de butin par vague tenue, + les exclusivités de série complète. */
    private static void dropLoot(ServerWorld w, ServerPlayerEntity pl, int cleared, boolean success) {
        List<ItemStack> loot = new ArrayList<>();
        for (int i = 0; i < cleared; i++) {
            float r = w.random.nextFloat();
            loot.add(r < 0.30f ? new ItemStack(Items.EMERALD, 1 + w.random.nextInt(3))
                    : r < 0.55f ? new ItemStack(Items.GOLD_INGOT, 1 + w.random.nextInt(2))
                    : r < 0.75f ? new ItemStack(Items.PRISMARINE_CRYSTALS, 1 + w.random.nextInt(2))
                    : r < 0.92f ? new ItemStack(Items.GUNPOWDER, 3 + w.random.nextInt(4))
                    : new ItemStack(Items.NAUTILUS_SHELL, 1));
        }
        if (success) {
            if (HarborUndead.RITUAL_BONE != null) loot.add(new ItemStack(HarborUndead.RITUAL_BONE, 1));
            if (ALARM_BELL != null && w.random.nextFloat() < 0.35f) {
                loot.add(new ItemStack(ALARM_BELL, 1));
                pl.sendMessage(Text.literal("§e🔔 §7Une §fcloche d'alarme§7 intacte gît sur le pont."), false);
            }
        }
        for (ItemStack st : loot) {
            if (!pl.giveItemStack(st)) {
                w.spawnEntity(new ItemEntity(w, pl.getX(), pl.getY() + 0.4, pl.getZ(), st));
            }
        }
        if (!loot.isEmpty()) {
            w.spawnParticles(ParticleTypes.HAPPY_VILLAGER, pl.getX(), pl.getY() + 1.0, pl.getZ(),
                    18, 0.6, 0.6, 0.6, 0.02);
        }
    }

    /**
     * ANTI-LAG : efface tout ce que l'assaut a posé — les assiégeants tagués ET
     * les sbires invoqués par les sorcières du siège (qui, eux, n'ont pas le tag).
     * Appelé sur victoire, échec, abandon et déconnexion.
     */
    private static void cleanup(Siege s) {
        ServerWorld w = s.world;
        Box box = new Box(s.center.x - 96, s.center.y - 64, s.center.z - 96,
                s.center.x + 96, s.center.y + 64, s.center.z + 96);
        for (MobEntity m : w.getEntitiesByClass(MobEntity.class, box,
                e -> e.getCommandTags().contains(SIEGE_TAG))) {
            w.spawnParticles(ParticleTypes.SOUL, m.getX(), m.getY() + 0.8, m.getZ(),
                    10, 0.3, 0.5, 0.3, 0.02);
            m.discard();
        }
        if (!s.witches.isEmpty()) {
            for (CrewSkeletonEntity m : w.getEntitiesByClass(CrewSkeletonEntity.class, box,
                    e -> s.witches.contains(e.summonedBy()))) {
                m.discard();
            }
        }
        s.mobs.clear();
        s.witches.clear();
        s.queue.clear();
        if (s.bar != null) {
            s.bar.clearPlayers();
            s.bar.setVisible(false);
        }
    }

    // ── utilitaires ───────────────────────────────────────────────────
    private static Siege byPlayer(UUID player) {
        for (Siege s : SIEGES) if (s.player.equals(player)) return s;
        return null;
    }

    /** monde-radeau, ou surface d'eau sous les pieds (même critère qu'OceanEvents). */
    private static boolean atSea(ServerPlayerEntity pl) {
        ServerWorld w = pl.getServerWorld();
        var id = w.getRegistryKey().getValue();
        if (id.getNamespace().equals("harbor") && id.getPath().startsWith("raft/")) return true;
        BlockPos p = pl.getBlockPos();
        int top = w.getTopY(Heightmap.Type.MOTION_BLOCKING, p.getX(), p.getZ());
        return w.getFluidState(new BlockPos(p.getX(), top - 1, p.getZ())).isIn(FluidTags.WATER);
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : v > 1f ? 1f : v;
    }
}
