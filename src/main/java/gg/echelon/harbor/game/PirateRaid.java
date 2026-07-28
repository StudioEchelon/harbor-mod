package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.HarborUndead;
import gg.echelon.harbor.entity.CrewSkeletonEntity;
import gg.echelon.harbor.entity.UndeadBossEntity;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.boss.BossBar;
import net.minecraft.entity.boss.ServerBossBar;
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
 * RAID PIRATE — le troisième et dernier grand événement de mer d'Harbor, et le
 * plus long. Un <b>vrai navire en blocs</b> ({@link PirateShip}) paraît dans la
 * brume à 25-35 blocs du radeau, <b>15 assaillants</b> en descendent par petits
 * groupes, et un <b>capitaine</b> mini-boss ferme la marche. Le navire
 * disparaît intégralement à la fin, dans tous les cas de figure.
 *
 * <h2>Déroulé</h2>
 * <ol>
 *   <li><b>Approche</b> ({@value #APPROACH_TICKS} ticks) : le navire est posé,
 *       corne de brume, brouillard, titre — le temps de sortir l'arc.</li>
 *   <li><b>Abordage</b> : {@value #GROUPS} groupes de 3-4 espacés de
 *       {@value #GROUP_DELAY} ticks, {@value #ASSAILANTS} assaillants en tout,
 *       <b>tous posés sur le pont</b> puis lâchés par-dessus la lisse vers le
 *       radeau. Les canonniers, eux, restent à bord et tirent en cloche.</li>
 *   <li><b>Capitaine</b> : quand la horde est épuisée, un mini-boss
 *       ({@link HarborUndead#spawnBoss}) paraît sur la dunette, avec sa propre
 *       bossbar. Le tuer gagne le raid.</li>
 *   <li><b>Naufrage</b> : le navire s'efface niveau par niveau en brume, puis
 *       toutes ses positions retrouvent leur état d'origine.</li>
 * </ol>
 *
 * <h2>Verrous anti-collision (jamais trois événements à la fois)</h2>
 * <ul>
 *   <li>{@link #tryStart} refuse si un raid tourne déjà, si
 *       {@link RaftSiege#isActive} (assaut en vagues), ou si
 *       {@link OceanEvents#bloodMoonActive} (lune de sang) ;</li>
 *   <li>réciproquement {@code OceanEvents} saute le tirage de lune de sang ET
 *       le tirage d'assaut tant que {@link #isActive} ;</li>
 *   <li>garde-fou : si un assaut démarre malgré tout par une voie qui ne passe
 *       pas par le métronome (cloche d'alarme, {@code /assaut}), le raid se
 *       clôt de lui-même avec sa prime partielle plutôt que d'additionner deux
 *       populations de mobs autour du même joueur.</li>
 * </ul>
 *
 * <h2>Anti-lag</h2>
 * {@value #MOB_CAP} assaillants vivants dans {@value #CAP_RADIUS} blocs — même
 * plafond que l'assaut du raft et que la lune de sang — le reste patiente dans
 * une file ; un seul raid par joueur ; boucle scrutée 2×/s ; nettoyage TOTAL
 * (mobs tagués {@value #RAID_TAG}, sbires de sorcière, et les ~550 blocs du
 * navire) à la victoire, à l'échec, à l'abandon, à la mort, à la déconnexion et
 * à l'arrêt du serveur.
 *
 * <h2>Déclencheurs</h2>
 * {@code /raid} (perm {@code harbor.command.oceanevent}) · le
 * <b>pavillon noir</b> ({@link #BLACK_FLAG}, clic droit, consommé) · le
 * métronome raft d'{@code OceanEvents} (1 % au palier intermédiaire, 3 % chez
 * les vétérans — deux fois plus rare que l'assaut en vagues).
 */
public final class PirateRaid {

    private PirateRaid() {}

    // ── réglages ──────────────────────────────────────────────────────
    /** tag porté par tout assaillant du raid — plafond ET nettoyage. */
    public static final String RAID_TAG = "harbor_pirate_raid";
    /** effectif total débarqué (hors capitaine). */
    public static final int ASSAILANTS = 15;
    /** nombre de vagues de débarquement. */
    private static final int GROUPS = 4;
    /** assaillants vivants simultanés dans {@link #CAP_RADIUS} (= cap assaut/lune de sang). */
    private static final int MOB_CAP = 10;
    private static final int CAP_RADIUS = 48;
    /** apparition du navire + brume avant le premier groupe. */
    private static final int APPROACH_TICKS = 20 * 10;
    /** délai entre deux groupes de débarquement. */
    private static final int GROUP_DELAY = 20 * 12;
    /** durée max d'un raid avant abandon forcé (8 min). */
    private static final int RAID_TIMEOUT = 20 * 60 * 8;
    /** distance max au radeau avant abandon. */
    private static final int LEASH = 96;
    private static final int LEASH_WARN = 70;
    /** pas de la boucle (2 scrutations/s). */
    private static final int STEP = 10;
    /** délai de grâce avant de considérer un capitaine évaporé comme abattu. */
    private static final int CAPTAIN_GRACE = 60;

    // ── récompenses (calibrées AU-DESSUS de l'assaut en vagues) ────────
    /** assaut complet = 200 ⛃ / 115 XP de pass ; le raid est plus long et plus dur. */
    private static final int GOLD_WIN = 350;
    private static final int BP_XP_WIN = 160;
    private static final int VANILLA_XP_WIN = 200;
    private static final int GOLD_PER_KILL = 12;
    private static final int BP_XP_PER_KILL = 5;

    /** le pavillon noir : consommé au clic droit, appelle un navire pirate. */
    public static Item BLACK_FLAG;

    // ── phases ────────────────────────────────────────────────────────
    private static final int APPROACH = 0, BOARDING = 1, CAPTAIN = 2, SINKING = 3;

    private static final class Raid {
        UUID player;
        ServerWorld world;
        Vec3d center;
        PirateShip.Ship ship;
        int phase = APPROACH;
        int timer = APPROACH_TICKS;
        int elapsed;
        /** prochain groupe à débarquer (1..GROUPS). */
        int nextGroup = 1;
        int groupTimer;
        /** assaillants déjà posés sur le pont. */
        int landed;
        int killed;
        /** ce qui attend son tour de pont (plafond de mobs vivants). */
        final List<EntityType<?>> ready = new ArrayList<>();
        /** assaillants vivants suivis. */
        final Set<UUID> mobs = new HashSet<>();
        /** canonniers : consignés à bord. */
        final Set<UUID> gunners = new HashSet<>();
        /** ids des sorcières — leurs sbires partent avec elles. */
        final Set<Integer> witches = new HashSet<>();
        UUID captain;
        int captainAge = -1;
        boolean captainDead;
        ServerBossBar bar;
    }

    private static final List<Raid> RAIDS = new ArrayList<>();

    // ══════════════════════════════════════════════════════════════════
    //  init
    // ══════════════════════════════════════════════════════════════════
    public static void init() {
        PirateShip.init();

        BLACK_FLAG = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "black_flag"),
                new gg.echelon.harbor.item.BlackFlagItem(new Item.Settings()
                        .maxCount(4).rarity(Rarity.EPIC)
                        .component(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true)));

        // onglet créatif Harbor (pattern HarborUndead / RaftSiege : on n'édite
        // pas le builder de HarborBlocks)
        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"))).register(e -> e.add(BLACK_FLAG));

        // décompte des morts : la seule source de vérité pour « le capitaine est
        // tombé » (une entité effacée ≠ une entité tuée).
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (!entity.getCommandTags().contains(RAID_TAG)) return;
            for (Raid r : RAIDS) {
                if (r.mobs.remove(entity.getUuid())) r.killed++;
                r.gunners.remove(entity.getUuid());
                if (entity.getUuid().equals(r.captain)) r.captainDead = true;
            }
        });

        ServerTickEvents.END_SERVER_TICK.register(srv -> Perf.time("ocean/raid", () -> tick(srv)));

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("raid")
                        .requires(gg.echelon.harbor.game.perms.Perms.req(
                                gg.echelon.harbor.game.perms.PermNodes.OCEANEVENT))
                        .executes(ctx -> {
                            ServerPlayerEntity pl = ctx.getSource().getPlayer();
                            return pl != null && tryStart(pl, "commande") ? 1 : 0;
                        })
                        .then(literal("stop").executes(ctx -> {
                            ServerPlayerEntity pl = ctx.getSource().getPlayer();
                            if (pl == null) return 0;
                            Raid r = byPlayer(pl.getUuid());
                            if (r == null) {
                                pl.sendMessage(Text.literal("§7Aucun raid pirate en cours."), false);
                                return 0;
                            }
                            finish(r, pl, false, "§7⚓ Raid interrompu — le navire s'évapore.");
                            return 1;
                        }))));
    }

    // ══════════════════════════════════════════════════════════════════
    //  API publique (verrous, pavillon, commande, métronome)
    // ══════════════════════════════════════════════════════════════════

    /** un raid pirate est-il en cours pour ce joueur ? (verrou lu par OceanEvents) */
    public static boolean isActive(UUID player) {
        return byPlayer(player) != null;
    }

    /**
     * Tente de lancer un raid. Refuse (avec message) si un raid tourne déjà, si
     * un assaut du raft fait rage, si la lune de sang est levée, si le joueur
     * n'est pas en mer, ou si aucune eau libre n'a pu accueillir le navire.
     *
     * @param origin trace lisible du déclencheur (« pavillon », « commande », « la mer »)
     */
    public static boolean tryStart(ServerPlayerEntity pl, String origin) {
        if (pl == null || !pl.isAlive()) return false;
        if (isActive(pl.getUuid())) {
            pl.sendMessage(Text.literal("§c☠ Un navire pirate te canarde déjà — finis-en d'abord."), true);
            return false;
        }
        if (RaftSiege.isActive(pl.getUuid())) {
            pl.sendMessage(Text.literal("§c⚔ Un assaut du raft est en cours — "
                    + "les pirates attendront leur tour."), true);
            return false;
        }
        if (OceanEvents.bloodMoonActive(pl.getUuid())) {
            pl.sendMessage(Text.literal("§4🌒 §cLa lune de sang règne sur ces eaux — "
                    + "aucun capitaine ne lèvera l'ancre cette nuit."), true);
            return false;
        }
        if (!atSea(pl)) {
            pl.sendMessage(Text.literal("§c⚓ Il faut être en mer, sur ton radeau, pour être abordé."), true);
            return false;
        }
        ServerWorld w = pl.getServerWorld();
        PirateShip.Ship ship = PirateShip.raise(w, pl.getX(), pl.getZ());
        if (ship == null) {
            pl.sendMessage(Text.literal("§c⚓ Pas assez d'eau libre autour de toi pour "
                    + "qu'un navire mouille — éloigne-toi des îles."), true);
            return false;
        }
        start(pl, w, ship, origin);
        return true;
    }

    // ══════════════════════════════════════════════════════════════════
    //  démarrage
    // ══════════════════════════════════════════════════════════════════
    private static void start(ServerPlayerEntity pl, ServerWorld w, PirateShip.Ship ship, String origin) {
        Raid r = new Raid();
        r.player = pl.getUuid();
        r.world = w;
        r.center = new Vec3d(pl.getX(), pl.getY(), pl.getZ());
        r.ship = ship;
        r.bar = new ServerBossBar(Text.literal("§8☠ Raid pirate"),
                BossBar.Color.BLUE, BossBar.Style.NOTCHED_10);
        r.bar.addPlayer(pl);
        RAIDS.add(r);

        pl.networkHandler.sendPacket(new TitleFadeS2CPacket(10, 60, 15));
        pl.networkHandler.sendPacket(new TitleS2CPacket(Text.literal("§8☠ §fVOILE À L'HORIZON §8☠")));
        pl.networkHandler.sendPacket(new SubtitleS2CPacket(
                Text.literal("§7Un navire pirate sort de la brume…")));
        pl.sendMessage(Text.literal("§8☠ §cRAID PIRATE §f— §7un navire mouille à "
                + (int) Math.sqrt(pl.squaredDistanceTo(ship.deckCenter().getX() + 0.5,
                        pl.getY(), ship.deckCenter().getZ() + 0.5))
                + " blocs. §f" + ASSAILANTS + " §7hommes vont descendre, et leur capitaine avec. "
                + "§8(" + origin + " · " + ship.blockCount() + " blocs posés)"), false);
        w.playSound(null, pl.getBlockPos(), SoundEvents.EVENT_RAID_HORN.value(),
                SoundCategory.AMBIENT, 1.6f, 0.55f);
        w.playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_BELL_RESONATE,
                SoundCategory.AMBIENT, 1.3f, 0.55f);
    }

    // ══════════════════════════════════════════════════════════════════
    //  boucle
    // ══════════════════════════════════════════════════════════════════
    private static void tick(MinecraftServer srv) {
        if (RAIDS.isEmpty()) return;
        if (srv.getOverworld().getTime() % STEP != 0) return;

        for (Iterator<Raid> it = RAIDS.iterator(); it.hasNext(); ) {
            Raid r = it.next();

            // le naufrage se joue même sans joueur : le navire DOIT partir
            if (r.phase == SINKING) {
                if (PirateShip.tickSink(r.ship, STEP)) it.remove();
                continue;
            }

            ServerPlayerEntity pl = srv.getPlayerManager().getPlayer(r.player);

            // ── abandons propres : on ne laisse RIEN derrière ─────────
            if (pl == null || pl.getServerWorld() != r.world) {   // déconnecté / changé de monde
                cleanupMobs(r);
                PirateShip.restoreAll(r.ship);                     // pas de naufrage à voir : on efface
                closeBar(r);
                it.remove();
                continue;
            }
            if (!pl.isAlive()) {
                finish(r, pl, false, "§c☠ Tu es tombé — les pirates rembarquent et lèvent l'ancre.");
                continue;
            }
            // garde-fou : un assaut du raft lancé par la cloche/​la commande pendant
            // le raid ferait cohabiter deux populations de mobs. On cède la mer.
            if (RaftSiege.isActive(r.player)) {
                finish(r, pl, false, "§7⚓ L'assaut du raft prend le dessus — le navire pirate se retire.");
                continue;
            }
            double d2 = pl.squaredDistanceTo(r.center.x, pl.getY(), r.center.z);
            if (d2 > (double) LEASH * LEASH) {
                finish(r, pl, false, "§c⚓ Tu as quitté la zone — le navire vire de bord.");
                continue;
            }
            if (d2 > (double) LEASH_WARN * LEASH_WARN) {
                pl.sendMessage(Text.literal("§e⚠ Reviens vers ton radeau ou le navire lèvera l'ancre !"), true);
            }
            r.elapsed += STEP;
            if (r.elapsed >= RAID_TIMEOUT) {
                finish(r, pl, false, "§c⌛ Le raid s'éternise — le navire disparaît dans la brume.");
                continue;
            }

            switch (r.phase) {
                case APPROACH -> tickApproach(r, pl);
                case BOARDING -> tickBoarding(r, pl);
                default -> tickCaptain(r, pl);
            }
        }
    }

    /** brume et corne de brume : le navire est déjà là, on laisse le joueur le voir. */
    private static void tickApproach(Raid r, ServerPlayerEntity pl) {
        r.timer -= STEP;
        int left = Math.max(0, (r.timer + 19) / 20);
        r.bar.setColor(BossBar.Color.BLUE);
        r.bar.setName(Text.literal("§b⛵ Abordage dans " + left + " s — arme-toi"));
        r.bar.setPercent(clamp01(1f - (float) r.timer / APPROACH_TICKS));
        mist(r);
        if (r.timer % 20 == 0) {
            r.world.playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_BELL_USE,
                    SoundCategory.AMBIENT, 1f, 0.5f);
        }
        if (r.timer <= 0) {
            r.phase = BOARDING;
            r.groupTimer = 0;
            pl.networkHandler.sendPacket(new TitleFadeS2CPacket(5, 35, 10));
            pl.networkHandler.sendPacket(new TitleS2CPacket(Text.literal("§c☠ À L'ABORDAGE ! ☠")));
            pl.networkHandler.sendPacket(new SubtitleS2CPacket(
                    Text.literal("§7Ils sautent du pont…")));
        }
    }

    /** débarquement échelonné : groupes espacés, plafond dur, file d'attente. */
    private static void tickBoarding(Raid r, ServerPlayerEntity pl) {
        ServerWorld w = r.world;

        // 1) purge des disparus (les morts passent par AFTER_DEATH)
        r.mobs.removeIf(u -> {
            Entity e = w.getEntity(u);
            return e == null || !e.isAlive();
        });
        r.gunners.retainAll(r.mobs);

        // 2) libération du groupe suivant
        r.groupTimer -= STEP;
        if (r.groupTimer <= 0 && r.nextGroup <= GROUPS) {
            r.ready.addAll(group(r.nextGroup));
            r.groupTimer = GROUP_DELAY;
            announceGroup(r, pl, r.nextGroup);
            r.nextGroup++;
        }

        // 3) mise à l'eau sous PLAFOND DUR (10 vivants dans 48 blocs), 2 par
        //    scrutation pour lisser la charge
        int alive = aliveNear(r, pl);
        int budget = 2;
        while (!r.ready.isEmpty() && alive < MOB_CAP && budget-- > 0) {
            if (!spawnBoarder(r, pl, r.ready.get(0))) break;
            r.ready.remove(0);
            alive++;
        }

        // 4) les assaillants qui ont perdu leur cible la retrouvent
        retarget(r, pl);

        // 5) horde épuisée → le capitaine paraît
        if (r.nextGroup > GROUPS && r.ready.isEmpty() && r.mobs.size() <= 2) {
            summonCaptain(r, pl);
            return;
        }

        int remaining = ASSAILANTS - r.killed;
        r.bar.setColor(BossBar.Color.RED);
        r.bar.setName(Text.literal("§c☠ Abordage §8· §f" + remaining + " pirate"
                + (remaining > 1 ? "s" : "") + " §7sur " + ASSAILANTS));
        r.bar.setPercent(clamp01((float) remaining / ASSAILANTS));
    }

    /** dernière phase : le capitaine. Sa mort gagne le raid. */
    private static void tickCaptain(Raid r, ServerPlayerEntity pl) {
        r.captainAge += STEP;
        retarget(r, pl);
        if (r.captainDead) {
            finish(r, pl, true, null);
            return;
        }
        // filet : un capitaine effacé (plafond de population des mini-boss,
        // chunk déchargé…) ne doit pas bloquer le raid indéfiniment.
        if (r.captainAge > CAPTAIN_GRACE
                && (r.captain == null || r.world.getEntity(r.captain) == null)) {
            finish(r, pl, true, null);
            return;
        }
        r.bar.setColor(BossBar.Color.PURPLE);
        r.bar.setName(Text.literal("§5☠ Le capitaine tient le pont"));
        r.bar.setPercent(1f);
    }

    // ══════════════════════════════════════════════════════════════════
    //  débarquement
    // ══════════════════════════════════════════════════════════════════
    /**
     * Composition des {@value #GROUPS} groupes — {@value #ASSAILANTS} hommes au
     * total : <b>8 corsaires noyés</b> (le gros de la troupe, ils nagent),
     * <b>4 squelettes d'équipage</b>, <b>2 canonniers</b> qui restent à bord et
     * tirent en cloche depuis leurs sabords, et <b>1 sorcière des récifs</b> au
     * dernier groupe.
     * <pre>
     *  1 · 4 — 2 corsaires, 1 squelette, 1 CANONNIER (il monte au canon)
     *  2 · 4 — 2 corsaires, 2 squelettes
     *  3 · 4 — 3 corsaires, 1 CANONNIER (second canon)
     *  4 · 3 — 1 corsaire, 1 squelette, 1 SORCIÈRE
     * </pre>
     */
    private static List<EntityType<?>> group(int n) {
        List<EntityType<?>> l = new ArrayList<>();
        switch (n) {
            case 1 -> {
                l.add(HarborUndead.CORSAIR_DROWNED);
                l.add(HarborUndead.CANNONEER_SKELETON);
                l.add(HarborUndead.CORSAIR_DROWNED);
                l.add(HarborUndead.CREW_SKELETON);
            }
            case 2 -> {
                l.add(HarborUndead.CORSAIR_DROWNED);
                l.add(HarborUndead.CREW_SKELETON);
                l.add(HarborUndead.CORSAIR_DROWNED);
                l.add(HarborUndead.CREW_SKELETON);
            }
            case 3 -> {
                l.add(HarborUndead.CORSAIR_DROWNED);
                l.add(HarborUndead.CANNONEER_SKELETON);
                l.add(HarborUndead.CORSAIR_DROWNED);
                l.add(HarborUndead.CORSAIR_DROWNED);
            }
            default -> {
                l.add(HarborUndead.CORSAIR_DROWNED);
                l.add(HarborUndead.REEF_WITCH);
                l.add(HarborUndead.CREW_SKELETON);
            }
        }
        return l;
    }

    private static void announceGroup(Raid r, ServerPlayerEntity pl, int n) {
        String flavor = switch (n) {
            case 1 -> "§7Les premiers sautent du bastingage.";
            case 2 -> "§7Une seconde bordée descend en nage.";
            case 3 -> "§7Le second canon crache — bouge !";
            default -> "§5Une sorcière des récifs quitte la dunette.";
        };
        pl.sendMessage(Text.literal("§8☠ §cGroupe " + n + "/" + GROUPS + " §7— " + flavor), false);
        r.world.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_RAVAGER_ROAR,
                SoundCategory.AMBIENT, 0.8f, 0.55f + n * 0.08f);
        r.world.playSound(null, r.ship.deckCenter(), SoundEvents.BLOCK_CHAIN_PLACE,
                SoundCategory.AMBIENT, 1.5f, 0.7f);
    }

    /** assaillants vivants tagués dans {@value #CAP_RADIUS} blocs — le plafond dur. */
    private static int aliveNear(Raid r, ServerPlayerEntity pl) {
        return r.world.getEntitiesByClass(MobEntity.class, pl.getBoundingBox().expand(CAP_RADIUS),
                e -> e.isAlive() && e.getCommandTags().contains(RAID_TAG)).size();
    }

    /**
     * Pose UN assaillant <b>sur le pont du navire</b> — jamais autour du joueur.
     * Les canonniers prennent un poste de tir et y sont consignés
     * ({@code setPositionTarget}) ; les autres reçoivent une impulsion
     * par-dessus la lisse, en direction du radeau.
     */
    private static boolean spawnBoarder(Raid r, ServerPlayerEntity pl, EntityType<?> type) {
        ServerWorld w = r.world;
        boolean gunner = type == HarborUndead.CANNONEER_SKELETON;
        List<BlockPos> spots = gunner ? r.ship.gunPosts() : r.ship.deckSpawns();
        if (spots.isEmpty()) return false;
        BlockPos p = spots.get(w.random.nextInt(spots.size()));
        if (!w.isChunkLoaded(p.getX() >> 4, p.getZ() >> 4)) return false;

        Entity e = HarborUndead.spawnUndead(w, type, p.getX() + 0.5, p.getY(), p.getZ() + 0.5);
        if (e == null) return false;
        e.addCommandTag(RAID_TAG);
        r.mobs.add(e.getUuid());
        r.landed++;
        if (type == HarborUndead.REEF_WITCH) r.witches.add(e.getId());
        if (e instanceof MobEntity m) {
            m.setPersistent();
            m.setTarget(pl);
            if (gunner) {
                r.gunners.add(e.getUuid());
                m.setPositionTarget(p, 4);          // consigné à bord, il canarde
            } else {
                Vec3d d = new Vec3d(pl.getX() - e.getX(), 0, pl.getZ() - e.getZ()).normalize();
                m.setVelocity(d.x * 0.30, 0.42, d.z * 0.30);   // saut par-dessus la lisse
                m.velocityModified = true;
            }
        }
        w.spawnParticles(ParticleTypes.SOUL_FIRE_FLAME, p.getX() + 0.5, p.getY() + 0.9, p.getZ() + 0.5,
                8, 0.3, 0.4, 0.3, 0.01);
        w.spawnParticles(ParticleTypes.SMOKE, p.getX() + 0.5, p.getY() + 0.6, p.getZ() + 0.5,
                6, 0.3, 0.2, 0.3, 0.01);
        return true;
    }

    /** le navire est loin : sans coup de pouce, les assaillants perdent leur cible. */
    private static void retarget(Raid r, ServerPlayerEntity pl) {
        ServerWorld w = r.world;
        for (UUID u : r.mobs) {
            if (w.getEntity(u) instanceof MobEntity m && m.isAlive() && m.getTarget() == null) {
                m.setTarget(pl);
            }
        }
        if (r.captain != null && w.getEntity(r.captain) instanceof MobEntity cap
                && cap.isAlive() && cap.getTarget() == null) {
            cap.setTarget(pl);
        }
    }

    /** le mini-boss de fin, sur la dunette, avec sa propre bossbar. */
    private static void summonCaptain(Raid r, ServerPlayerEntity pl) {
        ServerWorld w = r.world;
        int which = w.random.nextInt(4) == 0 ? 0 : 2;      // 3 fois sur 4 : l'amiral noyé
        UndeadBossEntity boss = HarborUndead.spawnBoss(w, r.ship.captainPost(), which);
        r.phase = CAPTAIN;
        r.captainAge = 0;
        if (boss == null) {                                 // rien n'a pu naître : victoire acquise
            finish(r, pl, true, null);
            return;
        }
        boss.addCommandTag(RAID_TAG);
        boss.setPersistent();
        boss.setTarget(pl);
        r.captain = boss.getUuid();

        pl.networkHandler.sendPacket(new TitleFadeS2CPacket(8, 55, 15));
        pl.networkHandler.sendPacket(new TitleS2CPacket(Text.literal("§4☠ LE CAPITAINE ☠")));
        pl.networkHandler.sendPacket(new SubtitleS2CPacket(
                Text.literal("§7Il descend de la dunette. Abats-le.")));
        pl.sendMessage(Text.literal("§4☠ §cLe capitaine du navire met pied à terre §7— "
                + "abats-le pour mettre fin au raid."), false);
        w.playSound(null, r.ship.captainPost(), SoundEvents.ENTITY_WITHER_SPAWN,
                SoundCategory.HOSTILE, 1.4f, 0.7f);
        w.spawnParticles(ParticleTypes.SOUL, r.ship.captainPost().getX() + 0.5,
                r.ship.captainPost().getY() + 1.2, r.ship.captainPost().getZ() + 0.5,
                40, 0.8, 1.0, 0.8, 0.05);
    }

    // ══════════════════════════════════════════════════════════════════
    //  fin + récompenses
    // ══════════════════════════════════════════════════════════════════
    /**
     * Clôt le raid : mobs effacés d'abord, puis le navire part en NAUFRAGE
     * (effacement niveau par niveau, cf. {@link PirateShip#tickSink}) — le raid
     * reste dans la liste jusqu'à ce que le dernier bloc ait retrouvé son état
     * d'origine.
     *
     * <p>Victoire : {@value #GOLD_WIN} ⛃ + {@value #BP_XP_WIN} XP de pass +
     * {@value #VANILLA_XP_WIN} XP vanilla + un coffre de butin, <b>en plus</b>
     * de ce que lâche le capitaine lui-même (350 ⛃, son trophée et un jeton de
     * labo). Soit ≈ 700 ⛃ contre 200 pour un assaut en vagues complet.
     * Échec : {@value #GOLD_PER_KILL} ⛃ et {@value #BP_XP_PER_KILL} XP de pass
     * par pirate abattu — on ne repart jamais bredouille.</p>
     */
    private static void finish(Raid r, ServerPlayerEntity pl, boolean success, String failMsg) {
        cleanupMobs(r);
        closeBar(r);
        r.phase = SINKING;
        PirateShip.beginSink(r.ship);

        int gold = success ? GOLD_WIN : r.killed * GOLD_PER_KILL;
        int bpXp = success ? BP_XP_WIN : r.killed * BP_XP_PER_KILL;
        if (pl == null) return;
        if (gold > 0) Gold.add(pl.getUuid(), gold);
        if (bpXp > 0) BattlePass.addXp(pl, bpXp, "raid pirate");
        if (success) pl.addExperience(VANILLA_XP_WIN);

        ServerWorld w = r.world;
        if (success) {
            pl.networkHandler.sendPacket(new TitleFadeS2CPacket(8, 70, 20));
            pl.networkHandler.sendPacket(new TitleS2CPacket(Text.literal("§6☠ NAVIRE COULÉ ☠")));
            pl.networkHandler.sendPacket(new SubtitleS2CPacket(
                    Text.literal("§eLe capitaine et ses " + ASSAILANTS + " hommes")));
            w.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_PLAYER_LEVELUP,
                    SoundCategory.PLAYERS, 0.9f, 1.1f);
            w.playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME,
                    SoundCategory.AMBIENT, 1f, 0.8f);
            pl.sendMessage(Text.literal("§6☠ RAID REPOUSSÉ §f— §7le navire sombre. §6+" + gold
                    + " " + Gold.SYMBOL + " §7· §b+" + bpXp + " XP de pass §7· §a+"
                    + VANILLA_XP_WIN + " XP§7."), false);
        } else {
            if (failMsg != null) pl.sendMessage(Text.literal(failMsg), false);
            w.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_ELDER_GUARDIAN_CURSE,
                    SoundCategory.AMBIENT, 0.9f, 0.6f);
            if (r.killed > 0) {
                pl.sendMessage(Text.literal("§7Tu as tout de même abattu §f" + r.killed + "/"
                        + ASSAILANTS + " §7pirates §7· §6+" + gold + " " + Gold.SYMBOL
                        + " §7· §b+" + bpXp + " XP de pass§7."), false);
            } else {
                pl.sendMessage(Text.literal("§8Pas un seul pirate abattu — aucune prime."), false);
            }
        }
        dropLoot(w, pl, r.killed, success);
    }

    /** butin : un lot par pirate abattu, plus les exclusivités de victoire. */
    private static void dropLoot(ServerWorld w, ServerPlayerEntity pl, int killed, boolean success) {
        List<ItemStack> loot = new ArrayList<>();
        int rolls = success ? Math.max(6, killed) : Math.max(0, killed / 2);
        for (int i = 0; i < rolls; i++) {
            float r = w.random.nextFloat();
            loot.add(r < 0.28f ? new ItemStack(Items.EMERALD, 1 + w.random.nextInt(3))
                    : r < 0.52f ? new ItemStack(Items.GOLD_INGOT, 1 + w.random.nextInt(3))
                    : r < 0.72f ? new ItemStack(Items.PRISMARINE_CRYSTALS, 1 + w.random.nextInt(3))
                    : r < 0.90f ? new ItemStack(Items.GUNPOWDER, 4 + w.random.nextInt(5))
                    : new ItemStack(Items.NAUTILUS_SHELL, 1));
        }
        if (success) {
            if (HarborUndead.RITUAL_BONE != null) loot.add(new ItemStack(HarborUndead.RITUAL_BONE, 1));
            loot.add(new ItemStack(Items.NAUTILUS_SHELL, 2));
            if (BLACK_FLAG != null && w.random.nextFloat() < 0.45f) {
                loot.add(new ItemStack(BLACK_FLAG, 1));
                pl.sendMessage(Text.literal("§8☠ §7Le §fpavillon noir§7 du navire a été repêché."), false);
            }
        }
        for (ItemStack st : loot) {
            if (!pl.giveItemStack(st)) {
                w.spawnEntity(new ItemEntity(w, pl.getX(), pl.getY() + 0.4, pl.getZ(), st));
            }
        }
        if (!loot.isEmpty()) {
            w.spawnParticles(ParticleTypes.HAPPY_VILLAGER, pl.getX(), pl.getY() + 1.0, pl.getZ(),
                    20, 0.6, 0.6, 0.6, 0.02);
        }
    }

    /**
     * ANTI-LAG : efface tout ce que le raid a fait naître — assaillants tagués,
     * capitaine, et sbires invoqués par les sorcières du raid (qui, eux, n'ont
     * pas le tag). Le navire, lui, part par {@link PirateShip}.
     */
    private static void cleanupMobs(Raid r) {
        ServerWorld w = r.world;
        Box box = new Box(r.center.x - 128, r.center.y - 64, r.center.z - 128,
                r.center.x + 128, r.center.y + 64, r.center.z + 128);
        for (MobEntity m : w.getEntitiesByClass(MobEntity.class, box,
                e -> e.getCommandTags().contains(RAID_TAG))) {
            w.spawnParticles(ParticleTypes.SOUL, m.getX(), m.getY() + 0.8, m.getZ(),
                    10, 0.3, 0.5, 0.3, 0.02);
            m.discard();
        }
        if (!r.witches.isEmpty()) {
            for (CrewSkeletonEntity m : w.getEntitiesByClass(CrewSkeletonEntity.class, box,
                    e -> r.witches.contains(e.summonedBy()))) {
                m.discard();
            }
        }
        r.mobs.clear();
        r.gunners.clear();
        r.witches.clear();
        r.ready.clear();
    }

    private static void closeBar(Raid r) {
        if (r.bar != null) {
            r.bar.clearPlayers();
            r.bar.setVisible(false);
        }
    }

    /** nappe de brume qui traîne autour de la coque pendant l'approche. */
    private static void mist(Raid r) {
        ServerWorld w = r.world;
        BlockPos c = r.ship.deckCenter();
        w.spawnParticles(ParticleTypes.CLOUD, c.getX() + 0.5, c.getY() - 1.2, c.getZ() + 0.5,
                14, 7.0, 0.6, 7.0, 0.005);
        w.spawnParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, c.getX() + 0.5, c.getY() + 2.0, c.getZ() + 0.5,
                4, 4.0, 2.0, 4.0, 0.002);
    }

    // ── utilitaires ───────────────────────────────────────────────────
    private static Raid byPlayer(UUID player) {
        for (Raid r : RAIDS) if (r.phase != SINKING && r.player.equals(player)) return r;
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
