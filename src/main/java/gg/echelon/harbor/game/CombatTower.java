package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.block.TowerPadBlock;
import gg.echelon.harbor.network.TowerActionPayload;
import gg.echelon.harbor.network.TowerDataPayload;
import gg.echelon.harbor.util.SafeIO;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.block.AbstractBlock;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.boss.BossBar;
import net.minecraft.entity.boss.ServerBossBar;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.network.packet.s2c.play.SubtitleS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleFadeS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleS2CPacket;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.BlockSoundGroup;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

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

/**
 * TOUR DE COMBAT À ÉTAGES INFINIS — le mode « push-your-luck » d'Harbor.
 *
 * <p>Le joueur entre SEUL. Chaque étage est une salle close générée à la volée,
 * peuplée d'une vague ; tuer toute la vague fait apparaître deux dalles :
 * l'<b>escalier</b> (monter, tout remettre en jeu) et la <b>sortie</b>
 * (encaisser). Les gains — Or, XP de chasseur, XP de battlepass — s'ACCUMULENT
 * sans être crédités : ils ne tombent dans la poche qu'à la sortie volontaire.
 * <b>Mourir, se déconnecter ou quitter la salle fait tout perdre.</b>
 *
 * <p>Un mini-boss garde chaque dixième étage. La difficulté monte en continu
 * (nombre, PV, dégâts, vitesse) et la palette de la salle change tous les
 * 10 étages, pour qu'on VOIE qu'on progresse.
 *
 * <p>Instanciée PAR JOUEUR : chaque run occupe un emplacement réservé d'une
 * grille lointaine ({@link #ORIGIN}), donc deux joueurs ne se croisent jamais.
 *
 * <p><b>Périmètre</b> : système autonome. {@link Dungeons} n'est que LU
 * (garde « déjà en donjon ») — aucune de ses structures n'est réutilisée ni
 * modifiée.
 */
public final class CombatTower {

    // ── mobilier ──────────────────────────────────────────────────────────
    /** dalle ESCALIER : entrée de la tour dans un hub, puis montée d'étage. */
    public static Block GATE;
    /** dalle SORTIE : encaisse le butin accumulé. */
    public static Block EXIT;
    public static Item GATE_ITEM, EXIT_ITEM;

    // ── géométrie ─────────────────────────────────────────────────────────
    /** demi-largeur intérieure de la salle (13×13 au total). */
    private static final int ROOM = 6;
    /** hauteur intérieure. */
    private static final int HEIGHT = 7;
    /** origine de la grille d'emplacements (loin de tout, sous le plancher). */
    private static final int GRID_X = 128_000, GRID_Z = 128_000, GRID_STEP = 64;
    private static final int MAX_SLOTS = 64;

    // ── barème ────────────────────────────────────────────────────────────
    private static final int BOSS_EVERY = 10;
    private static final int MAX_MOBS = 14;

    private static final class Run {
        UUID player;
        String name;
        RegistryKey<World> world;
        int slot;
        BlockPos center;              // centre du SOL de la salle
        RegistryKey<World> backWorld;
        BlockPos backPos;
        float backYaw, backPitch;
        int floor;                    // étage courant
        int best;                     // plus haut étage NETTOYÉ de cette run
        int phase;                    // 1 = combat, 2 = étage nettoyé
        int padCooldown;
        final Set<UUID> mobs = new HashSet<>();
        int waveSize = 1;
        UUID bossId;
        ServerBossBar bar;
        long gold, jobXp, bpXp;
    }

    private static final Map<UUID, Run> RUNS = new HashMap<>();
    private static final Set<Integer> USED_SLOTS = new HashSet<>();

    // ── records persistés ─────────────────────────────────────────────────
    private static final Map<UUID, Integer> BEST = new HashMap<>();
    private static final Map<UUID, String> NAMES = new HashMap<>();
    private static MinecraftServer server;
    private static volatile boolean dirty;

    private CombatTower() {}

    // ── init ──────────────────────────────────────────────────────────────
    public static void init() {
        GATE = Registry.register(Registries.BLOCK, Identifier.of(Harbor.MOD_ID, "tower_gate"),
                new TowerPadBlock(AbstractBlock.Settings.create()
                        .strength(25f, 1200f).luminance(s -> 10)
                        .sounds(BlockSoundGroup.STONE), false));
        EXIT = Registry.register(Registries.BLOCK, Identifier.of(Harbor.MOD_ID, "tower_exit"),
                new TowerPadBlock(AbstractBlock.Settings.create()
                        .strength(25f, 1200f).luminance(s -> 10)
                        .sounds(BlockSoundGroup.STONE), true));
        GATE_ITEM = Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, "tower_gate"),
                new BlockItem(GATE, new Item.Settings()));
        EXIT_ITEM = Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, "tower_exit"),
                new BlockItem(EXIT, new Item.Settings()));
        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                        Identifier.of(Harbor.MOD_ID, "harbor")))
                .register(entries -> { entries.add(GATE_ITEM); entries.add(EXIT_ITEM); });

        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> {
            for (Run r : new ArrayList<>(RUNS.values())) lose(r, "arrêt du serveur");
            if (dirty) save();
        });

        Perf.tick("tour_combat", srv -> {
            if (!RUNS.isEmpty()) tick(srv);
            if (dirty && srv.getTicks() % 1200 == 0) flushNow();
        });

        // ── réseau : /tour pousse l'état (le client ouvre TowerScreen), le
        // bouton de l'écran répond par un TowerActionPayload. Toutes les gardes
        // restent dans start()/cashOutCmd() — le paquet n'est qu'une intention.
        PayloadTypeRegistry.playS2C().register(TowerDataPayload.ID, TowerDataPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(TowerActionPayload.ID, TowerActionPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(TowerActionPayload.ID, (payload, ctx) ->
                ctx.server().execute(() -> {
                    if (payload.op() == 0) start(ctx.player());
                    else if (payload.op() == 1) cashOutCmd(ctx.player());
                }));

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("tour")
                        .executes(c -> { openUi(c.getSource().getPlayer()); return 1; })
                        .then(literal("go").executes(c -> { start(c.getSource().getPlayer()); return 1; }))
                        .then(literal("stop").executes(c -> { cashOutCmd(c.getSource().getPlayer()); return 1; }))
                        .then(literal("info").executes(c -> { info(c.getSource().getPlayer()); return 1; }))
                        .then(literal("top").executes(c -> { top(c.getSource().getPlayer()); return 1; }))));
    }

    /** {@code /tour} : envoie l'état de la Tour — le client ouvre l'écran. */
    public static void openUi(ServerPlayerEntity pl) {
        if (pl == null) return;
        Run r = RUNS.get(pl.getUuid());
        int blocked = r != null ? 1
                : Dungeons.active(pl) ? 2
                : freeSlot() < 0 ? 3 : 0;
        List<Map.Entry<UUID, Integer>> rows = new ArrayList<>(BEST.entrySet());
        rows.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        List<String> names = new ArrayList<>(5);
        List<Integer> floors = new ArrayList<>(5);
        for (int i = 0; i < Math.min(5, rows.size()); i++) {
            names.add(NAMES.getOrDefault(rows.get(i).getKey(), "?"));
            floors.add(rows.get(i).getValue());
        }
        ServerPlayNetworking.send(pl, new TowerDataPayload(
                BEST.getOrDefault(pl.getUuid(), 0),
                r != null, r == null ? 0 : r.floor, r == null ? 0 : r.gold,
                blocked, names, floors));
    }

    // ── API publique ──────────────────────────────────────────────────────
    public static boolean active(ServerPlayerEntity pl) {
        return pl != null && RUNS.containsKey(pl.getUuid());
    }

    /** meilleur étage jamais nettoyé par ce joueur (lecture externe, HUD/écrans). */
    public static int bestFloor(UUID id) { return BEST.getOrDefault(id, 0); }

    /** état LIVE pour le scoreboard : {@code null} hors Tour, sinon
     *  {étage, ennemis restants, taille de vague, phase (1 = combat, 2 = nettoyé)}. */
    public static int[] hudState(UUID id) {
        Run r = RUNS.get(id);
        if (r == null) return null;
        return new int[]{r.floor, r.mobs.size() + (r.bossId != null ? 1 : 0), r.waveSize, r.phase};
    }

    /** butin (Or) en jeu dans la run en cours — 0 hors Tour. */
    public static long hudGold(UUID id) {
        Run r = RUNS.get(id);
        return r == null ? 0 : r.gold;
    }

    /**
     * Dalle actionnée (marchée ou cliquée).
     *
     * @param stepped vrai si le joueur a simplement MARCHÉ dessus — dans ce cas
     *                on ne DÉMARRE jamais une tour (sinon traverser un hub
     *                décoré par-dessus une dalle t'y expédierait) : marcher ne
     *                sert qu'à monter ou à encaisser une run déjà en cours.
     */
    public static void onPad(ServerPlayerEntity pl, BlockPos pos, boolean exit, boolean stepped) {
        if (pl == null) return;
        Run r = RUNS.get(pl.getUuid());
        if (r == null) {
            // L'ENTRÉE PAR BLOC N'EXISTE PLUS : une dalle posée dans un hub est
            // purement décorative. Hors run, on renvoie vers /tour (écran) —
            // le bloc reste enregistré pour ne pas casser les mondes existants.
            if (!stepped && !exit) {
                pl.sendMessage(Text.literal("§6🗼 §7La Tour s'ouvre avec §f/tour§7."), true);
            }
            return;
        }
        if (r.padCooldown > 0) return;
        if (r.phase != 2) {
            pl.sendMessage(Text.literal("§c⚔ Nettoie l'étage d'abord."), true);
            return;
        }
        r.padCooldown = 20;
        if (exit) cashOut(r, pl);
        else enterFloor(r, pl, r.floor + 1);
    }

    // ── démarrage ─────────────────────────────────────────────────────────
    public static void start(ServerPlayerEntity pl) {
        if (pl == null) return;
        if (RUNS.containsKey(pl.getUuid())) { info(pl); return; }
        if (Dungeons.active(pl)) {
            pl.sendMessage(Text.literal("§c🗼 Termine ton donjon avant d'entrer dans la Tour."), true);
            return;
        }
        int slot = freeSlot();
        if (slot < 0) {
            pl.sendMessage(Text.literal("§c🗼 Toutes les tours sont occupées, réessaie dans un instant."), true);
            return;
        }
        ServerWorld arena = pl.server.getOverworld();
        Run r = new Run();
        r.player = pl.getUuid();
        r.name = pl.getGameProfile().getName();
        r.slot = slot;
        USED_SLOTS.add(slot);
        r.world = arena.getRegistryKey();
        r.center = new BlockPos(GRID_X + slot * GRID_STEP,
                arena.getBottomY() + 8, GRID_Z);
        r.backWorld = pl.getServerWorld().getRegistryKey();
        r.backPos = pl.getBlockPos();
        r.backYaw = pl.getYaw();
        r.backPitch = pl.getPitch();
        r.bar = new ServerBossBar(Text.literal("§6🗼 LA TOUR"), BossBar.Color.YELLOW, BossBar.Style.NOTCHED_10);
        r.bar.addPlayer(pl);
        RUNS.put(pl.getUuid(), r);

        Notify.info(pl, Text.literal("§6🗼 §eLA TOUR DE COMBAT§7 — chaque étage remet tout en jeu."));
        Notify.info(pl, Text.literal("§7Sors quand tu veux pour encaisser. §cMourir = tout perdre."));
        enterFloor(r, pl, 1);
    }

    private static int freeSlot() {
        for (int i = 0; i < MAX_SLOTS; i++) if (!USED_SLOTS.contains(i)) return i;
        return -1;
    }

    // ── étage ─────────────────────────────────────────────────────────────
    private static void enterFloor(Run r, ServerPlayerEntity pl, int floor) {
        ServerWorld world = pl.server.getWorld(r.world);
        if (world == null) { lose(r, "monde introuvable"); return; }
        r.floor = floor;
        r.phase = 1;
        r.mobs.clear();
        r.bossId = null;

        buildRoom(world, r);
        BlockPos spawn = r.center;   // r.center = 1re couche d'AIR, le sol est dessous
        pl.teleport(world, spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5, pl.getYaw(), pl.getPitch());
        world.spawnParticles(ParticleTypes.REVERSE_PORTAL, spawn.getX() + 0.5, spawn.getY() + 1.2,
                spawn.getZ() + 0.5, 50, 0.6, 1.0, 0.6, 0.10);

        boolean boss = floor % BOSS_EVERY == 0;
        pl.networkHandler.sendPacket(new TitleFadeS2CPacket(6, 32, 10));
        pl.networkHandler.sendPacket(new TitleS2CPacket(Text.literal(
                (boss ? "§c☠ ÉTAGE " : "§6🗼 ÉTAGE ") + floor)));
        pl.networkHandler.sendPacket(new SubtitleS2CPacket(Text.literal(
                boss ? "§7Un gardien t'attend." : "§7Butin en jeu : §6" + r.gold + " ⛃")));
        world.playSound(null, r.center, boss ? SoundEvents.EVENT_RAID_HORN.value()
                : SoundEvents.BLOCK_BEACON_ACTIVATE, SoundCategory.HOSTILE, 0.7f, boss ? 0.8f : 1.4f);

        spawnWave(r, pl, world, floor, boss);
        r.waveSize = Math.max(1, r.mobs.size() + (r.bossId != null ? 1 : 0));
        updateBar(r);
    }

    /** étage nettoyé : on comptabilise (sans créditer) et on ouvre les deux dalles. */
    private static void clearFloor(Run r, ServerPlayerEntity pl, ServerWorld world) {
        r.phase = 2;
        r.best = Math.max(r.best, r.floor);
        boolean boss = r.floor % BOSS_EVERY == 0;

        r.gold += 12L + 6L * r.floor + (boss ? 150L + 20L * r.floor : 0L);
        r.jobXp += 6L + 3L * r.floor + (boss ? 60L : 0L);
        r.bpXp += 2L + r.floor / 2L + (boss ? 25L : 0L);

        // les deux dalles : monter (nord) ou encaisser (sud)
        BlockPos up = r.center.north(2), out = r.center.south(2);
        world.setBlockState(up, GATE.getDefaultState(), Block.NOTIFY_LISTENERS);
        world.setBlockState(out, EXIT.getDefaultState(), Block.NOTIFY_LISTENERS);
        world.spawnParticles(ParticleTypes.END_ROD, up.getX() + 0.5, up.getY() + 1.2, up.getZ() + 0.5,
                24, 0.3, 0.4, 0.3, 0.02);
        world.spawnParticles(ParticleTypes.HAPPY_VILLAGER, out.getX() + 0.5, out.getY() + 1.2, out.getZ() + 0.5,
                24, 0.3, 0.4, 0.3, 0.02);
        world.playSound(null, r.center, SoundEvents.BLOCK_BEACON_POWER_SELECT,
                SoundCategory.PLAYERS, 0.8f, 1.3f);

        Notify.info(pl, Text.literal("§a✔ Étage " + r.floor + " nettoyé §7— §6" + r.gold
                + " ⛃§7 · §b" + r.jobXp + " XP chasseur§7 · §d" + r.bpXp + " XP passe"));
        Notify.info(pl, Text.literal("§7Dalle §edorée§7 = étage suivant · dalle §averte§7 = encaisser"
                + " §8(ou §7/tour stop§8)"));
        updateBar(r);
    }

    // ── construction de la salle ──────────────────────────────────────────
    private static void set(ServerWorld w, BlockPos p, BlockState s) {
        w.setBlockState(p, s, Block.NOTIFY_LISTENERS);
    }

    /** palettes successives : la salle CHANGE tous les 10 étages. */
    private static Block[] palette(int floor) {
        int t = (floor - 1) / BOSS_EVERY;
        return switch (t % 5) {
            case 0 -> new Block[]{Blocks.DEEPSLATE_BRICKS, Blocks.DEEPSLATE_TILES, Blocks.POLISHED_DEEPSLATE};
            case 1 -> new Block[]{Blocks.PRISMARINE_BRICKS, Blocks.DARK_PRISMARINE, Blocks.PRISMARINE};
            case 2 -> new Block[]{Blocks.POLISHED_BLACKSTONE_BRICKS, Blocks.BLACKSTONE, Blocks.GILDED_BLACKSTONE};
            case 3 -> new Block[]{Blocks.NETHER_BRICKS, Blocks.RED_NETHER_BRICKS, Blocks.POLISHED_BASALT};
            default -> new Block[]{Blocks.END_STONE_BRICKS, Blocks.PURPUR_BLOCK, Blocks.PURPUR_PILLAR};
        };
    }

    private static void buildRoom(ServerWorld w, Run r) {
        Block[] pal = palette(r.floor);
        BlockState floor = pal[0].getDefaultState();
        BlockState wall = pal[1].getDefaultState();
        BlockState accent = pal[2].getDefaultState();
        BlockPos c = r.center;
        int y0 = c.getY(), y1 = y0 + HEIGHT;
        BlockPos.Mutable p = new BlockPos.Mutable();

        for (int dx = -ROOM - 1; dx <= ROOM + 1; dx++) {
            for (int dz = -ROOM - 1; dz <= ROOM + 1; dz++) {
                boolean edge = Math.abs(dx) > ROOM || Math.abs(dz) > ROOM;
                for (int y = y0 - 1; y <= y1 + 1; y++) {
                    p.set(c.getX() + dx, y, c.getZ() + dz);
                    if (y == y0 - 1) set(w, p, floor);                 // sol
                    else if (y == y1 + 1) set(w, p, wall);             // plafond
                    else if (edge) set(w, p, wall);                    // murs
                    else set(w, p, Blocks.AIR.getDefaultState());      // volume libre
                }
            }
        }
        // éclairage : 4 lanternes de mer encastrées dans le plafond
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sz = -1; sz <= 1; sz += 2) {
                set(w, new BlockPos(c.getX() + sx * (ROOM - 1), y1 + 1, c.getZ() + sz * (ROOM - 1)),
                        Blocks.SEA_LANTERN.getDefaultState());
            }
        }
        decorate(w, r, accent);
    }

    /** 4 agencements de salle en rotation — la Tour ne doit pas se répéter. */
    private static void decorate(ServerWorld w, Run r, BlockState accent) {
        BlockPos c = r.center;
        int y0 = c.getY();
        switch (r.floor % 4) {
            case 0 -> {   // 4 piliers d'angle
                for (int sx = -1; sx <= 1; sx += 2)
                    for (int sz = -1; sz <= 1; sz += 2)
                        for (int y = y0; y <= y0 + HEIGHT; y++)
                            set(w, new BlockPos(c.getX() + sx * 3, y, c.getZ() + sz * 3), accent);
            }
            case 1 -> {   // estrade centrale
                for (int dx = -2; dx <= 2; dx++)
                    for (int dz = -2; dz <= 2; dz++)
                        set(w, new BlockPos(c.getX() + dx, y0, c.getZ() + dz), accent);
            }
            case 2 -> {   // banquettes d'angle (couverts bas)
                for (int sx = -1; sx <= 1; sx += 2)
                    for (int sz = -1; sz <= 1; sz += 2)
                        for (int dx = 0; dx <= 2; dx++)
                            for (int dz = 0; dz <= 2; dz++)
                                set(w, new BlockPos(c.getX() + sx * (ROOM - dx), y0,
                                        c.getZ() + sz * (ROOM - dz)), accent);
            }
            default -> {  // arène nue : rien ne protège
            }
        }
    }

    // ── vagues ────────────────────────────────────────────────────────────
    /** vivier d'ennemis : il s'élargit et se durcit avec l'étage. */
    private static List<EntityType<?>> pool(int floor) {
        List<EntityType<?>> out = new ArrayList<>();
        out.add(EntityType.ZOMBIE);
        out.add(EntityType.SKELETON);
        add(out, "harbor:corsair_drowned");
        add(out, "harbor:crew_skeleton");
        if (floor >= 5) { out.add(EntityType.DROWNED); out.add(EntityType.HUSK); }
        if (floor >= 10) { add(out, "harbor:sea_archer"); add(out, "harbor:cannoneer_skeleton"); }
        if (floor >= 15) { out.add(EntityType.STRAY); add(out, "harbor:sea_creeper"); }
        if (floor >= 20) { add(out, "harbor:ice_walker"); add(out, "harbor:reef_witch"); }
        if (floor >= 30) { out.add(EntityType.VINDICATOR); add(out, "harbor:sea_enderman"); }
        if (floor >= 40) { out.add(EntityType.PIGLIN_BRUTE); out.add(EntityType.EVOKER); }
        return out;
    }

    /** ajoute un type par identifiant : un mob pas encore livré est ignoré. */
    private static void add(List<EntityType<?>> out, String id) {
        int i = id.indexOf(':');
        EntityType<?> t = Registries.ENTITY_TYPE.get(Identifier.of(id.substring(0, i), id.substring(i + 1)));
        if (t != null) out.add(t);
    }

    /** gardiens des étages multiples de 10, en rotation. */
    private static EntityType<?> bossType(int floor) {
        String[] ids = {"harbor:skeleton_king", "harbor:zombie_king",
                "harbor:drowned_admiral", "harbor:captain"};
        int k = (floor / BOSS_EVERY - 1) % ids.length;
        for (int n = 0; n < ids.length; n++) {
            String id = ids[(k + n) % ids.length];
            int i = id.indexOf(':');
            EntityType<?> t = Registries.ENTITY_TYPE.get(
                    Identifier.of(id.substring(0, i), id.substring(i + 1)));
            if (t != null) return t;
        }
        return EntityType.RAVAGER;   // filet de sécurité : un gardien, toujours
    }

    private static void spawnWave(Run r, ServerPlayerEntity pl, ServerWorld w, int floor, boolean boss) {
        List<EntityType<?>> pool = pool(floor);
        int count = Math.min(MAX_MOBS, 3 + floor / 2);
        if (boss) count = Math.max(2, count / 2);
        for (int i = 0; i < count; i++) {
            spawn(r, pl, w, pool.get(w.random.nextInt(pool.size())), floor, false);
        }
        if (boss) spawn(r, pl, w, bossType(floor), floor, true);
    }

    private static void spawn(Run r, ServerPlayerEntity pl, ServerWorld w,
                              EntityType<?> type, int floor, boolean boss) {
        var e = type.create(w);
        if (!(e instanceof HostileEntity h)) return;
        BlockPos sp = ringSpot(w, r.center, boss ? 4 : 3 + w.random.nextInt(ROOM - 3));
        h.refreshPositionAndAngles(sp.getX() + 0.5, sp.getY(), sp.getZ() + 0.5,
                w.random.nextFloat() * 360f, 0);
        h.initialize(w, w.getLocalDifficulty(sp), SpawnReason.EVENT, null);

        double hpMult = Math.min(9.0, 1 + 0.10 * floor) * (boss ? 1.6 : 1.0);
        var hp = h.getAttributeInstance(EntityAttributes.GENERIC_MAX_HEALTH);
        if (hp != null) { hp.setBaseValue(hp.getBaseValue() * hpMult); h.setHealth(h.getMaxHealth()); }
        var atk = h.getAttributeInstance(EntityAttributes.GENERIC_ATTACK_DAMAGE);
        if (atk != null) atk.setBaseValue(atk.getBaseValue() * Math.min(3.0, 1 + 0.05 * floor));
        var spd = h.getAttributeInstance(EntityAttributes.GENERIC_MOVEMENT_SPEED);
        if (spd != null) spd.setBaseValue(spd.getBaseValue() * Math.min(1.45, 1 + 0.008 * floor));
        var kb = h.getAttributeInstance(EntityAttributes.GENERIC_KNOCKBACK_RESISTANCE);
        if (kb != null && boss) kb.setBaseValue(Math.min(1.0, kb.getBaseValue() + 0.6));

        h.setCustomName(Text.literal((boss ? "§c☠ Gardien du " : "§7Sentinelle du ") + floor + "ᵉ étage"));
        h.setCustomNameVisible(boss);
        h.setPersistent();
        h.setTarget(pl);
        w.spawnEntity(h);
        w.spawnParticles(ParticleTypes.SOUL, sp.getX() + 0.5, sp.getY() + 0.8, sp.getZ() + 0.5,
                boss ? 40 : 12, 0.3, 0.5, 0.3, 0.05);
        if (boss) r.bossId = h.getUuid();
        else r.mobs.add(h.getUuid());
    }

    /** point d'apparition sur un anneau, borné à la salle (jamais dans un mur). */
    private static BlockPos ringSpot(ServerWorld w, BlockPos c, int radius) {
        int rad = Math.max(1, Math.min(ROOM - 1, radius));
        for (int tries = 0; tries < 16; tries++) {
            double a = w.random.nextDouble() * Math.PI * 2;
            int x = c.getX() + (int) Math.round(Math.cos(a) * rad);
            int z = c.getZ() + (int) Math.round(Math.sin(a) * rad);
            BlockPos p = new BlockPos(x, c.getY(), z);
            if (w.getBlockState(p).isAir() && w.getBlockState(p.up()).isAir()) return p;
        }
        return c;
    }

    // ── boucle ────────────────────────────────────────────────────────────
    private static void tick(MinecraftServer srv) {
        // ITÉRATION SUR COPIE, obligatoire : fail()/lose() retirent la run de
        // RUNS (et une run peut aussi se clore sur une dalle dans le même tick)
        // — parcourir la map vivante levait une ConcurrentModificationException
        // au premier joueur mort.
        for (Run r : new ArrayList<>(RUNS.values())) {
            if (r.padCooldown > 0) r.padCooldown--;
            ServerPlayerEntity pl = srv.getPlayerManager().getPlayer(r.player);
            if (pl == null) { lose(r, "déconnexion"); continue; }    // déconnexion = échec
            ServerWorld w = srv.getWorld(r.world);
            if (w == null) { lose(r, "monde introuvable"); continue; }

            if (!pl.isAlive()) { fail(r, pl, "§c☠ Tu es tombé — la Tour garde tout."); continue; }
            if (!inRoom(r, pl)) { fail(r, pl, "§c🚪 Tu as quitté la Tour — butin perdu."); continue; }

            if (r.phase != 1) continue;
            r.mobs.removeIf(id -> {
                var e = w.getEntity(id);
                return e == null || !e.isAlive();
            });
            if (r.bossId != null) {
                var b = w.getEntity(r.bossId);
                if (b == null || !b.isAlive()) r.bossId = null;
            }
            updateBar(r);
            if (r.mobs.isEmpty() && r.bossId == null) clearFloor(r, pl, w);
        }
    }

    private static boolean inRoom(Run r, ServerPlayerEntity pl) {
        if (!pl.getServerWorld().getRegistryKey().equals(r.world)) return false;
        BlockPos p = pl.getBlockPos();
        return Math.abs(p.getX() - r.center.getX()) <= ROOM + 2
                && Math.abs(p.getZ() - r.center.getZ()) <= ROOM + 2
                && p.getY() >= r.center.getY() - 3 && p.getY() <= r.center.getY() + HEIGHT + 3;
    }

    private static void updateBar(Run r) {
        if (r.bar == null) return;
        int left = r.mobs.size() + (r.bossId != null ? 1 : 0);
        if (r.phase == 2) {
            r.bar.setName(Text.literal("§a✔ Étage " + r.floor + " §7— §6" + r.gold + " ⛃ en jeu"));
            r.bar.setColor(BossBar.Color.GREEN);
            r.bar.setPercent(1f);
        } else {
            boolean boss = r.floor % BOSS_EVERY == 0;
            r.bar.setName(Text.literal((boss ? "§c☠ ÉTAGE " : "§6🗼 ÉTAGE ") + r.floor
                    + " §7— " + left + " ennemi" + (left > 1 ? "s" : "")));
            r.bar.setColor(boss ? BossBar.Color.RED : BossBar.Color.YELLOW);
            r.bar.setPercent(Math.max(0f, Math.min(1f, left / (float) r.waveSize)));
        }
    }

    // ── fins de run ───────────────────────────────────────────────────────
    private static void cashOutCmd(ServerPlayerEntity pl) {
        if (pl == null) return;
        Run r = RUNS.get(pl.getUuid());
        if (r == null) { pl.sendMessage(Text.literal("§7Tu n'es pas dans la Tour."), true); return; }
        if (r.phase != 2) {
            pl.sendMessage(Text.literal("§c⚔ Impossible en plein combat — nettoie l'étage."), true);
            return;
        }
        cashOut(r, pl);
    }

    /** SORTIE VOLONTAIRE : c'est le SEUL moment où les gains sont crédités. */
    private static void cashOut(Run r, ServerPlayerEntity pl) {
        ServerWorld w = pl.server.getWorld(r.world);
        if (w != null) cleanup(r, w);

        if (r.gold > 0) Gold.add(pl.getUuid(), r.gold);
        if (r.jobXp > 0) Jobs.addXp(pl, Jobs.Job.CHASSEUR, (int) Math.min(Integer.MAX_VALUE, r.jobXp));
        if (r.bpXp > 0) BattlePass.addXp(pl, (int) Math.min(Integer.MAX_VALUE, r.bpXp), "Tour de combat");

        pl.networkHandler.sendPacket(new TitleFadeS2CPacket(6, 40, 12));
        pl.networkHandler.sendPacket(new TitleS2CPacket(Text.literal("§a✔ BUTIN ENCAISSÉ")));
        pl.networkHandler.sendPacket(new SubtitleS2CPacket(Text.literal(
                "§7Étage " + r.best + " §8· §6" + r.gold + " ⛃")));
        Notify.info(pl, Text.literal("§a🗼 Tour quittée à l'étage §f" + r.best + "§a — §6" + r.gold
                + " ⛃§7 · §b" + r.jobXp + " XP chasseur§7 · §d" + r.bpXp + " XP passe"));
        finish(r, pl, true);
    }

    private static void fail(Run r, ServerPlayerEntity pl, String message) {
        Notify.info(pl, Text.literal(message));
        if (r.gold > 0) {
            Notify.info(pl, Text.literal("§7Perdu : §6" + r.gold + " ⛃§7 · §b" + r.jobXp
                    + " XP chasseur§7 · §d" + r.bpXp + " XP passe"));
        }
        finish(r, pl, false);
    }

    /** rend le joueur à son point de départ et referme la run. */
    private static void finish(Run r, ServerPlayerEntity pl, boolean won) {
        ServerWorld back = pl.server.getWorld(r.backWorld);
        if (back == null) back = pl.server.getOverworld();
        // un joueur MORT ne se téléporte pas : son écran de mort puis sa
        // réapparition décident seuls d'où il repart.
        if (pl.isAlive()) {
            pl.teleport(back, r.backPos.getX() + 0.5, r.backPos.getY(), r.backPos.getZ() + 0.5,
                    r.backYaw, r.backPitch);
        }
        back.playSound(null, r.backPos, won ? SoundEvents.UI_TOAST_CHALLENGE_COMPLETE
                : SoundEvents.ENTITY_ELDER_GUARDIAN_CURSE, SoundCategory.PLAYERS, 0.8f, won ? 1.1f : 0.8f);
        if (r.bar != null) r.bar.clearPlayers();
        ServerWorld w = pl.server.getWorld(r.world);
        if (w != null) cleanup(r, w);
        recordBest(r);
        USED_SLOTS.remove(r.slot);
        RUNS.remove(r.player);
    }

    /** échec sans joueur sous la main (arrêt serveur) : on purge, on garde le record. */
    private static void lose(Run r, String why) {
        if (server != null) {
            ServerWorld w = server.getWorld(r.world);
            if (w != null) cleanup(r, w);
        }
        Harbor.LOGGER.info("Harbor — tour de {} interrompue ({}) à l'étage {}.", r.name, why, r.floor);
        recordBest(r);
        if (r.bar != null) r.bar.clearPlayers();
        USED_SLOTS.remove(r.slot);
        RUNS.remove(r.player);
    }

    private static void cleanup(Run r, ServerWorld w) {
        for (UUID id : r.mobs) {
            var e = w.getEntity(id);
            if (e != null) e.discard();
        }
        r.mobs.clear();
        if (r.bossId != null) {
            var b = w.getEntity(r.bossId);
            if (b != null) b.discard();
            r.bossId = null;
        }
        // les deux dalles ne doivent pas survivre à la run
        w.setBlockState(r.center.north(2), Blocks.AIR.getDefaultState(), Block.NOTIFY_LISTENERS);
        w.setBlockState(r.center.south(2), Blocks.AIR.getDefaultState(), Block.NOTIFY_LISTENERS);
    }

    private static void recordBest(Run r) {
        if (r.best <= 0) return;
        if (r.best > BEST.getOrDefault(r.player, 0)) {
            BEST.put(r.player, r.best);
            NAMES.put(r.player, r.name);
            dirty = true;
            if (server != null) {
                server.getPlayerManager().broadcast(Text.literal("§6🗼 §e" + r.name
                        + "§7 atteint l'étage §f" + r.best + "§7 de la Tour !"), false);
            }
        }
    }

    // ── info / classement ─────────────────────────────────────────────────
    private static void info(ServerPlayerEntity pl) {
        if (pl == null) return;
        Run r = RUNS.get(pl.getUuid());
        pl.sendMessage(Text.literal("§6🗼 §eLA TOUR §7— record perso : §f"
                + BEST.getOrDefault(pl.getUuid(), 0)), false);
        if (r == null) {
            pl.sendMessage(Text.literal("§7Entre avec §f/tour§7 (le bouton de l'écran lance la montée)."), false);
        } else {
            pl.sendMessage(Text.literal("§7Étage §f" + r.floor + "§7 · en jeu : §6" + r.gold
                    + " ⛃§7 · §b" + r.jobXp + " XP§7 · §d" + r.bpXp + " XP passe"), false);
        }
    }

    private static void top(ServerPlayerEntity pl) {
        if (pl == null) return;
        List<Map.Entry<UUID, Integer>> rows = new ArrayList<>(BEST.entrySet());
        rows.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        pl.sendMessage(Text.literal("§6🗼 §eMEILLEURS GRIMPEURS"), false);
        if (rows.isEmpty()) {
            pl.sendMessage(Text.literal("§7Personne n'a encore posé un pied dans la Tour."), false);
            return;
        }
        for (int i = 0; i < Math.min(10, rows.size()); i++) {
            var e = rows.get(i);
            pl.sendMessage(Text.literal("§7" + (i + 1) + ". §f"
                    + NAMES.getOrDefault(e.getKey(), "?") + " §8— §6étage " + e.getValue()), false);
        }
    }

    // ── persistance ───────────────────────────────────────────────────────
    public static synchronized void flushNow() {
        if (!dirty) return;
        dirty = false;
        save();
    }

    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_tower.json");
    }

    private static void save() {
        if (server == null) return;
        try {
            JsonObject root = new JsonObject();
            for (var e : BEST.entrySet()) {
                JsonObject o = new JsonObject();
                o.addProperty("best", e.getValue());
                o.addProperty("name", NAMES.getOrDefault(e.getKey(), "?"));
                root.add(e.getKey().toString(), o);
            }
            SafeIO.writeString(file(), root.toString());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Sauvegarde de la tour de combat impossible", ex);
        }
    }

    private static void load() {
        BEST.clear();
        NAMES.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(
                    Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (String k : root.keySet()) {
                UUID id = UUID.fromString(k);
                JsonObject o = root.getAsJsonObject(k);
                BEST.put(id, o.get("best").getAsInt());
                NAMES.put(id, o.has("name") ? o.get("name").getAsString() : "?");
            }
            Harbor.LOGGER.info("Harbor — tour de combat : {} record(s).", BEST.size());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Chargement de la tour de combat impossible", ex);
        }
    }
}
