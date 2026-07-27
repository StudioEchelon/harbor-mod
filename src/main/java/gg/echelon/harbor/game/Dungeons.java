package gg.echelon.harbor.game;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.block.Blocks;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LightningEntity;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.boss.BossBar;
import net.minecraft.entity.boss.ServerBossBar;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.s2c.play.SubtitleS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleFadeS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleS2CPacket;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Donjons custom : salves télégraphiées (cercle de flammes avant le spawn),
 * barils de poudre, et BOSS final — le Capitaine Maudit (bossbar, invocations,
 * charge, enrage à mi-vie). Récompenses puis retour au portail.
 */
public final class Dungeons {

    private static final class Pending {
        BlockPos pos; EntityType<?> type; int ticks;
        Pending(BlockPos p, EntityType<?> t, int k) { pos = p; type = t; ticks = k; }
    }

    private static final class Run {
        UUID player;
        /**
         * Dimension où vit RÉELLEMENT la run (monde-radeau privé, haute mer…).
         * Sans elle, {@code tick()} retombait sur {@code srv.getOverworld()} dès
         * que le joueur se déconnectait : {@code cleanup()} y cherchait des
         * entités qui n'y sont pas, ne trouvait rien, et laissait la vague de
         * mobs {@code setPersistent()} + le boss vivants À VIE dans l'arène.
         */
        net.minecraft.util.Identifier worldId;
        BlockPos center;       // centre géométrique de l'arène (spawns fiables)
        BlockPos returnPos;
        String name;
        int difficulty;
        int wave;
        int totalWaves;
        int type;              // 0..9 — voir DungeonTypes
        int phase;             // 0 = compte à rebours, 1 = combat, 2 = BOSS
        int stateTicks;
        final Set<UUID> mobs = new HashSet<>();
        final Set<BlockPos> barrels = new HashSet<>();
        final List<Pending> pending = new ArrayList<>();
        // boss
        UUID bossId;
        ServerBossBar bossBar;
        int abilityTicks;
        boolean enraged;
        // onde de choc
        BlockPos pendingStrike; long strikeAt;
        int waveTick = -1;         // ticks depuis le lancement de l'onde (-1 = aucune)
        Vec3d waveCenter;
        boolean waveHit;
        boolean waveHintShown;
    }

    private static final Map<UUID, Run> RUNS = new HashMap<>();

    private Dungeons() {}

    public static void init() {
        ServerTickEvents.END_SERVER_TICK.register(srv -> Perf.time("donjons", () -> tick(srv)));
    }

    public static boolean active(ServerPlayerEntity pl) { return RUNS.containsKey(pl.getUuid()); }

    /** type (0..9, cf. {@link DungeonTypes}) de la run en cours de ce joueur,
     *  -1 s'il n'en a aucune. Lecture seule, pour l'écran /donjons. */
    public static int activeType(ServerPlayerEntity pl) {
        Run r = pl == null ? null : RUNS.get(pl.getUuid());
        return r == null ? -1 : r.type;
    }

    public static void start(ServerPlayerEntity pl, String name, int difficulty, BlockPos arenaCenter, BlockPos returnPos) {
        start(pl, name, difficulty, arenaCenter, returnPos, 0);
    }

    public static void start(ServerPlayerEntity pl, String name, int difficulty, BlockPos arenaCenter,
                             BlockPos returnPos, int type) {
        Run r = new Run();
        r.player = pl.getUuid();
        r.worldId = pl.getServerWorld().getRegistryKey().getValue();
        r.center = arenaCenter;
        r.returnPos = returnPos;
        r.name = name;
        r.difficulty = difficulty;
        r.type = type;
        r.totalWaves = Math.max(2, 2 + difficulty + DungeonTypes.ALL[type].extraWaves());
        r.phase = 0;
        r.stateTicks = 70;
        RUNS.put(pl.getUuid(), r);
    }

    // ── boucle ────────────────────────────────────────────────────────
    private static void tick(MinecraftServer srv) {
        if (RUNS.isEmpty()) return;
        List<UUID> done = new ArrayList<>();

        for (Run r : RUNS.values()) {
            ServerPlayerEntity pl = srv.getPlayerManager().getPlayer(r.player);
            // la run vit dans le monde du joueur (océan compris), pas l'overworld.
            // Joueur déconnecté → on RÉSOUT la dimension mémorisée au démarrage
            // (Rafts.worldById rouvre le monde-radeau privé si besoin) : c'est la
            // seule façon que cleanup() atteigne les mobs persistants de la run.
            ServerWorld resolved = pl != null ? pl.getServerWorld() : null;
            if (resolved == null && r.worldId != null) resolved = Rafts.worldById(srv, r.worldId);
            final ServerWorld world = resolved != null ? resolved : srv.getOverworld();
            if (pl == null || pl.isDead()) {
                fail(r, pl, world);
                done.add(r.player);
                continue;
            }

            // télégraphes : cercle de flammes des âmes, puis le mob surgit
            for (Iterator<Pending> it = r.pending.iterator(); it.hasNext(); ) {
                Pending pd = it.next();
                if (pd.ticks % 3 == 0) {
                    double a0 = world.getTime() * 0.35;
                    for (int k = 0; k < 6; k++) {
                        double a = a0 + Math.PI * 2 * k / 6;
                        world.spawnParticles(ParticleTypes.SOUL_FIRE_FLAME,
                                pd.pos.getX() + 0.5 + Math.cos(a) * 0.7, pd.pos.getY() + 0.15,
                                pd.pos.getZ() + 0.5 + Math.sin(a) * 0.7, 1, 0, 0.02, 0, 0.01);
                    }
                }
                if (--pd.ticks <= 0) {
                    it.remove();
                    spawnMob(r, pl, world, pd.pos, pd.type);
                }
            }

            if (r.phase == 0) {
                if (r.stateTicks == 60 || r.stateTicks == 40 || r.stateTicks == 20) {
                    boolean bossNext = r.wave >= r.totalWaves;
                    pl.sendMessage(Text.literal(bossNext
                            ? "§4☠ Le Capitaine arrive dans §f" + (r.stateTicks / 20) + "…"
                            : "§e⚔ Salve " + (r.wave + 1) + "/" + r.totalWaves
                                    + " dans §f" + (r.stateTicks / 20) + "…"), true);
                    world.playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_NOTE_BLOCK_HAT.value(),
                            SoundCategory.PLAYERS, 0.9f, bossNext ? 0.7f : 1.3f);
                }
                if (--r.stateTicks <= 0) {
                    if (r.wave >= r.totalWaves) startBoss(r, pl, world);
                    else spawnWave(r, pl, world);
                }
            } else if (r.phase == 1) {
                if (world.getTime() % 20 == 0 && r.pending.isEmpty()) {
                    r.mobs.removeIf(id -> {
                        var e = world.getEntity(id);
                        boolean dead = e == null || !e.isAlive();
                        if (dead && e != null) {
                            if (r.type == 1) {   // FORT DE POUDRE : les morts explosent
                                world.createExplosion(null, e.getX(), e.getY() + 0.5, e.getZ(),
                                        2.2f, net.minecraft.world.World.ExplosionSourceType.NONE);
                            }
                            if (r.type == 3) {   // BANQUET : ils lâchent à manger
                                e.dropStack(new ItemStack(world.random.nextBoolean() ? Items.BREAD : Items.COOKED_COD, 1));
                            }
                        }
                        return dead;
                    });
                    if (r.mobs.isEmpty()) {
                        world.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_PLAYER_LEVELUP,
                                SoundCategory.PLAYERS, 0.8f, 1.5f);
                        pl.sendMessage(Text.literal(r.wave >= r.totalWaves
                                ? "§4✔ Dernière salve nettoyée… quelque chose approche."
                                : "§a✔ Salve " + r.wave + " nettoyée !"), true);
                        r.phase = 0;
                        r.stateTicks = 80;
                    }
                }
            } else if (r.phase == 2) {
                tickBoss(r, pl, world, done);
            }
            if (r.phase >= 1) special(r, pl, world);
        }
        for (UUID id : done) RUNS.remove(id);
    }

    /** mécaniques signatures des 10 donjons. */
    private static void special(Run r, ServerPlayerEntity pl, ServerWorld world) {
        long t = world.getTime();
        switch (r.type) {
            case 0 -> {   // CALE INONDÉE : l'eau monte à chaque salve
                if (r.phase == 1 && r.wave >= 2 && t % 20 == 0) {
                    int level = r.center.getY() + (r.wave - 2);
                    for (int i = 0; i < 6; i++) {
                        double a = world.random.nextDouble() * Math.PI * 2;
                        double rr = world.random.nextDouble() * 12;
                        BlockPos wp = new BlockPos(r.center.getX() + (int) (Math.cos(a) * rr), level,
                                r.center.getZ() + (int) (Math.sin(a) * rr));
                        if (world.getBlockState(wp).isAir()) {
                            world.setBlockState(wp, net.minecraft.block.Blocks.WATER.getDefaultState(), 2 | 16);
                        }
                    }
                }
            }
            case 2 -> {   // RÉCIF DES OSSEMENTS : pluie de flèches
                if (t % 300 == 0) {
                    world.playSound(null, r.center, SoundEvents.ENTITY_ARROW_SHOOT, SoundCategory.HOSTILE, 1f, 0.7f);
                    for (int i = 0; i < 14; i++) {
                        double a = world.random.nextDouble() * Math.PI * 2;
                        double rr = world.random.nextDouble() * 11;
                        var arrow = EntityType.ARROW.create(world);
                        if (arrow != null) {
                            arrow.refreshPositionAndAngles(r.center.getX() + Math.cos(a) * rr,
                                    r.center.getY() + 9, r.center.getZ() + Math.sin(a) * rr, 0, 90);
                            arrow.setVelocity(0, -0.8, 0);
                            world.spawnEntity(arrow);
                        }
                    }
                }
            }
            case 3 -> {   // BANQUET MAUDIT : la faim ronge, les morts lâchent à manger
                if (t % 120 == 0) {
                    pl.addStatusEffect(new net.minecraft.entity.effect.StatusEffectInstance(
                            net.minecraft.entity.effect.StatusEffects.HUNGER, 140, 1));
                }
            }
            case 5 -> {   // PONT FANTÔME : l'équipage disparaît par vagues
                if (t % 200 < 60 && t % 10 == 0) {
                    for (UUID id : r.mobs) {
                        if (world.getEntity(id) instanceof net.minecraft.entity.LivingEntity le) {
                            le.addStatusEffect(new net.minecraft.entity.effect.StatusEffectInstance(
                                    net.minecraft.entity.effect.StatusEffects.INVISIBILITY, 70, 0, false, false));
                        }
                    }
                }
            }
            case 6 -> {   // CHAMBRE DES MARÉES : ondes du centre — SAUTE
                if (t % 220 == 0) {
                    r.waveTick = 0;
                    r.waveHit = false;
                    r.waveCenter = net.minecraft.util.math.Vec3d.ofCenter(r.center);
                    world.playSound(null, r.center, SoundEvents.ENTITY_WARDEN_SONIC_BOOM,
                            SoundCategory.HOSTILE, 0.7f, 1.6f);
                    ServerPlayNetworking.send(pl, new gg.echelon.harbor.network.BossWavePayload(
                            r.center.getX() + 0.5, r.center.getY(), r.center.getZ() + 0.5, (byte) r.difficulty));
                }
                if (r.waveTick >= 0 && r.phase == 1) {
                    r.waveTick++;
                    double radius = r.waveTick / 22.0 * 9.0;
                    if (!r.waveHit && r.waveCenter != null) {
                        double d = Math.hypot(pl.getX() - r.waveCenter.x, pl.getZ() - r.waveCenter.z);
                        if (Math.abs(d - radius) < 1.1 && pl.isOnGround()) {
                            r.waveHit = true;
                            pl.damage(world.getDamageSources().magic(), 3 + r.difficulty);
                        }
                    }
                    if (r.waveTick > 22) r.waveTick = -1;
                }
            }
            case 8 -> {   // VOLIÈRE DES TEMPÊTES : la foudre te vise
                if (t % 200 == 100) {
                    BlockPos strike = pl.getBlockPos();
                    world.spawnParticles(ParticleTypes.ELECTRIC_SPARK,
                            strike.getX() + 0.5, strike.getY() + 0.2, strike.getZ() + 0.5, 30, 1.2, 0.2, 1.2, 0.05);
                    r.pendingStrike = strike;
                    r.strikeAt = t + 30;
                }
                if (r.pendingStrike != null && t >= r.strikeAt) {
                    var bolt = EntityType.LIGHTNING_BOLT.create(world);
                    if (bolt != null) {
                        bolt.refreshPositionAfterTeleport(r.pendingStrike.getX() + 0.5,
                                r.pendingStrike.getY(), r.pendingStrike.getZ() + 0.5);
                        bolt.setCosmetic(true);
                        world.spawnEntity(bolt);
                    }
                    if (pl.getBlockPos().isWithinDistance(r.pendingStrike, 2.5)) {
                        pl.damage(world.getDamageSources().lightningBolt(), 5 + r.difficulty);
                    }
                    r.pendingStrike = null;
                }
            }
        }
    }

    // ── salves ────────────────────────────────────────────────────────
    private static final EntityType<?>[][] WAVES_BY_DIFF = {
            {EntityType.ZOMBIE, EntityType.DROWNED},                                        // ✦1 LAGON
            {EntityType.DROWNED, EntityType.SKELETON, EntityType.HUSK},                     // ✦2 ABYSSES
            {EntityType.WITHER_SKELETON, EntityType.SKELETON, EntityType.VINDICATOR},       // ✦3 MAUDIT
    };
    private static final String[] MOB_NAMES = {"§b☠ Noyé", "§d☠ Écumeur", "§c☠ Maudit"};

    private static void spawnWave(Run r, ServerPlayerEntity pl, ServerWorld world) {
        r.wave++;
        r.phase = 1;
        int count = 3 + r.wave * 2 + r.difficulty;
        EntityType<?>[] pool = DungeonTypes.ALL[r.type].mobs();

        pl.networkHandler.sendPacket(new TitleFadeS2CPacket(4, 30, 8));
        pl.networkHandler.sendPacket(new TitleS2CPacket(Text.literal("§c⚔ SALVE " + r.wave + "/" + r.totalWaves)));
        pl.networkHandler.sendPacket(new SubtitleS2CPacket(Text.literal("§7" + count + " ennemis — tiens bon !")));
        world.playSound(null, r.center, SoundEvents.EVENT_RAID_HORN.value(), SoundCategory.HOSTILE, 0.6f, 1.1f);

        for (int i = 0; i < count; i++) {
            BlockPos sp = ringSpot(world, r.center, 5 + world.random.nextInt(5));
            if (sp == null) sp = r.center;
            // télégraphe 1,2 s avant l'apparition, décalé pour un effet de vague
            r.pending.add(new Pending(sp, pool[world.random.nextInt(pool.length)], 24 + i * 3));
        }

        int nBarrels = (1 + r.difficulty) * (r.type == 1 || r.type == 7 ? 2 : 1);
        for (int i = 0; i < nBarrels; i++) {
            BlockPos bp = ringSpot(world, r.center, 3 + world.random.nextInt(4));
            if (bp == null || !world.getBlockState(bp).isAir()) continue;
            world.setBlockState(bp, gg.echelon.harbor.HarborBlocks.EXPLOSIVE_BARREL.getDefaultState());
            r.barrels.add(bp);
        }
        if (r.wave == 1) {
            pl.sendMessage(Text.literal("§6🛢 Un coup ou une flèche sur un baril = boum !"), false);
        }
    }

    private static void spawnMob(Run r, ServerPlayerEntity pl, ServerWorld world, BlockPos sp, EntityType<?> type) {
        var mob = type.create(world);
        if (!(mob instanceof HostileEntity h)) return;
        h.refreshPositionAndAngles(sp.getX() + 0.5, sp.getY(), sp.getZ() + 0.5,
                world.random.nextFloat() * 360f, 0);
        var hp = h.getAttributeInstance(EntityAttributes.GENERIC_MAX_HEALTH);
        if (hp != null) {
            hp.setBaseValue(hp.getBaseValue() * (1 + 0.25 * r.difficulty + 0.1 * r.wave));
            h.setHealth((float) hp.getBaseValue());
        }
        var spd = h.getAttributeInstance(EntityAttributes.GENERIC_MOVEMENT_SPEED);
        if (spd != null) spd.setBaseValue(spd.getBaseValue() * (1 + 0.06 * r.difficulty));
        h.setCustomName(Text.literal(MOB_NAMES[r.difficulty - 1]));
        if (r.type == 7) {   // ARSENAL ROUILLÉ : blindés
            h.equipStack(net.minecraft.entity.EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
            h.equipStack(net.minecraft.entity.EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
        }
        h.setPersistent();
        h.initialize(world, world.getLocalDifficulty(sp), SpawnReason.EVENT, null);
        h.setTarget(pl);
        world.spawnEntity(h);
        world.spawnParticles(ParticleTypes.SOUL, sp.getX() + 0.5, sp.getY() + 0.8, sp.getZ() + 0.5,
                14, 0.25, 0.5, 0.25, 0.04);
        world.playSound(null, sp, SoundEvents.PARTICLE_SOUL_ESCAPE.value(), SoundCategory.HOSTILE, 0.7f, 0.8f);
        r.mobs.add(h.getUuid());
    }

    // ── BOSS : le Capitaine Maudit ────────────────────────────────────
    private static void startBoss(Run r, ServerPlayerEntity pl, ServerWorld world) {
        r.phase = 2;
        BlockPos sp = ringSpot(world, r.center, 6);
        if (sp == null) sp = r.center;

        // entrée en scène : foudre cosmétique + champignon de particules
        LightningEntity bolt = EntityType.LIGHTNING_BOLT.create(world);
        if (bolt != null) {
            bolt.refreshPositionAfterTeleport(sp.getX() + 0.5, sp.getY(), sp.getZ() + 0.5);
            bolt.setCosmetic(true);
            world.spawnEntity(bolt);
        }
        world.spawnParticles(ParticleTypes.EXPLOSION_EMITTER, sp.getX() + 0.5, sp.getY() + 1, sp.getZ() + 0.5,
                2, 0.5, 0.5, 0.5, 0);

        if (r.type == 4) {   // FOSSE DU KRAKEN : jeune kraken en guise de boss
            var jk = gg.echelon.harbor.Harbor.KRAKEN.create(world);
            if (jk != null) {
                var hp2 = jk.getAttributeInstance(EntityAttributes.GENERIC_MAX_HEALTH);
                if (hp2 != null) { hp2.setBaseValue(120 + 30 * r.difficulty); jk.setHealth((float) hp2.getBaseValue()); }
                jk.refreshPositionAndAngles(sp.getX() + 0.5, sp.getY() - 6, sp.getZ() + 0.5, 0, 0);
                world.spawnEntity(jk);
                r.bossId = jk.getUuid();
                r.bossBar = new ServerBossBar(Text.literal("🐙 Jeune Kraken — " + r.name.toUpperCase()),
                        BossBar.Color.PURPLE, BossBar.Style.NOTCHED_10);
                r.bossBar.addPlayer(pl);
                return;
            }
        }
        var boss = gg.echelon.harbor.Harbor.CAPTAIN.create(world);
        if (boss == null) return;
        boss.refreshPositionAndAngles(sp.getX() + 0.5, sp.getY(), sp.getZ() + 0.5, 0, 0);
        var hp = boss.getAttributeInstance(EntityAttributes.GENERIC_MAX_HEALTH);
        if (hp != null) { hp.setBaseValue((70 + 40 * r.difficulty) * (r.type == 9 ? 1.5 : 1)); boss.setHealth((float) hp.getBaseValue()); }
        var dmg = boss.getAttributeInstance(EntityAttributes.GENERIC_ATTACK_DAMAGE);
        if (dmg != null) dmg.setBaseValue(5 + 2.0 * r.difficulty);
        boss.setCustomName(Text.literal("§4☠ Capitaine Maudit"));
        boss.setCustomNameVisible(true);
        boss.setTarget(pl);
        world.spawnEntity(boss);
        r.bossId = boss.getUuid();

        r.bossBar = new ServerBossBar(Text.literal("☠ Capitaine Maudit — " + r.name.toUpperCase()),
                BossBar.Color.RED, BossBar.Style.NOTCHED_10);
        r.bossBar.addPlayer(pl);

        pl.networkHandler.sendPacket(new TitleFadeS2CPacket(6, 50, 12));
        pl.networkHandler.sendPacket(new TitleS2CPacket(Text.literal("§4☠ LE CAPITAINE MAUDIT ☠")));
        pl.networkHandler.sendPacket(new SubtitleS2CPacket(Text.literal("§7Il garde l'or de l'épave…")));
        world.playSound(null, sp, SoundEvents.ENTITY_WITHER_SPAWN, SoundCategory.HOSTILE, 0.8f, 1.35f);
    }

    private static void tickBoss(Run r, ServerPlayerEntity pl, ServerWorld world, List<UUID> done) {
        var e = world.getEntity(r.bossId);
        if (!(e instanceof HostileEntity boss) || !boss.isAlive()) {
            // victoire !
            win(r, pl, world);
            done.add(r.player);
            return;
        }
        r.bossBar.setPercent(Math.max(0f, boss.getHealth() / boss.getMaxHealth()));
        boss.setTarget(pl);
        r.abilityTicks++;

        // aura : fumée d'âme qui suinte
        if (r.abilityTicks % 8 == 0) {
            world.spawnParticles(ParticleTypes.SCULK_SOUL, boss.getX(), boss.getY() + 1.4, boss.getZ(),
                    2, 0.3, 0.4, 0.3, 0.01);
        }

        // CHARGE : bond vers le joueur toutes les 5 s
        if (r.abilityTicks % 100 == 0) {
            Vec3d dir = pl.getPos().subtract(boss.getPos());
            double d = dir.horizontalLength();
            if (d > 2.5) {
                dir = dir.normalize();
                boss.setVelocity(dir.x * 0.95, 0.48, dir.z * 0.95);
                boss.velocityModified = true;
                world.playSound(null, boss.getBlockPos(), SoundEvents.ENTITY_RAVAGER_ROAR,
                        SoundCategory.HOSTILE, 0.7f, 1.4f);
                world.spawnParticles(ParticleTypes.CLOUD, boss.getX(), boss.getY() + 0.2, boss.getZ(),
                        12, 0.3, 0.1, 0.3, 0.05);
            }
        }

        // ONDE DE CHOC : télégraphe (cri + particules qui convergent) puis vague au sol
        if (r.abilityTicks % 160 == 130) {
            world.playSound(null, boss.getBlockPos(), SoundEvents.ENTITY_EVOKER_PREPARE_ATTACK,
                    SoundCategory.HOSTILE, 1f, 0.7f);
            world.spawnParticles(ParticleTypes.SCULK_CHARGE_POP, boss.getX(), boss.getY() + 0.3, boss.getZ(),
                    30, 2.5, 0.2, 2.5, -0.15);
        }
        if (r.abilityTicks % 160 == 145) {
            r.waveTick = 0;
            r.waveHit = false;
            r.waveCenter = boss.getPos();
            world.playSound(null, boss.getBlockPos(), SoundEvents.ENTITY_WARDEN_SONIC_BOOM,
                    SoundCategory.HOSTILE, 0.8f, 1.5f);
            var payload = new gg.echelon.harbor.network.BossWavePayload(
                    boss.getX(), boss.getY(), boss.getZ(), (byte) r.difficulty);
            ServerPlayNetworking.send(pl, payload);
            if (!r.waveHintShown) {
                r.waveHintShown = true;
                pl.sendMessage(Text.literal("§e⬆ SAUTE pour esquiver l'onde !"), false);
            }
        }
        if (r.waveTick >= 0) {
            r.waveTick++;
            double radius = r.waveTick / 22.0 * 9.0;
            if (!r.waveHit && r.waveCenter != null) {
                double d = Math.hypot(pl.getX() - r.waveCenter.x, pl.getZ() - r.waveCenter.z);
                if (Math.abs(d - radius) < 1.1 && pl.isOnGround()
                        && Math.abs(pl.getY() - r.waveCenter.y) < 2.5) {
                    r.waveHit = true;
                    pl.damage(world.getDamageSources().mobAttack(boss), 4 + 2f * r.difficulty);
                    Vec3d away = pl.getPos().subtract(r.waveCenter).normalize();
                    pl.setVelocity(away.x * 0.8, 0.45, away.z * 0.8);
                    pl.velocityModified = true;
                }
            }
            if (r.waveTick > 22) r.waveTick = -1;
        }

        // INVOCATION : 2 matelots noyés toutes les 7 s
        if (r.abilityTicks % 140 == 70) {
            for (int i = 0; i < 2; i++) {
                BlockPos sp = ringSpot(world, boss.getBlockPos(), 3);
                if (sp != null) r.pending.add(new Pending(sp, EntityType.DROWNED, 20));
            }
            world.playSound(null, boss.getBlockPos(), SoundEvents.ENTITY_DROWNED_SHOOT,
                    SoundCategory.HOSTILE, 0.8f, 0.8f);
        }

        // ENRAGE à mi-vie : plus rapide, aura de flammes
        if (!r.enraged && boss.getHealth() < boss.getMaxHealth() / 2) {
            r.enraged = true;
            var spd = boss.getAttributeInstance(EntityAttributes.GENERIC_MOVEMENT_SPEED);
            if (spd != null) spd.setBaseValue(spd.getBaseValue() * 1.35);
            r.bossBar.setColor(BossBar.Color.PURPLE);
            pl.networkHandler.sendPacket(new TitleFadeS2CPacket(2, 24, 6));
            pl.networkHandler.sendPacket(new TitleS2CPacket(Text.literal("§5⚡ IL S'ÉNERVE ⚡")));
            world.playSound(null, boss.getBlockPos(), SoundEvents.ENTITY_ENDER_DRAGON_GROWL,
                    SoundCategory.HOSTILE, 0.7f, 1.5f);
        }
        if (r.enraged && r.abilityTicks % 4 == 0) {
            world.spawnParticles(ParticleTypes.SOUL_FIRE_FLAME, boss.getX(), boss.getY() + 0.8, boss.getZ(),
                    2, 0.25, 0.5, 0.25, 0.015);
        }

        // purge des invocations mortes (pour ne pas les compter à la victoire)
        if (world.getTime() % 40 == 0) {
            r.mobs.removeIf(id -> {
                var m = world.getEntity(id);
                return m == null || !m.isAlive();
            });
        }
    }

    /** Point au sol autour du centre : colonne air/air/solide, near-ground only. */
    private static BlockPos ringSpot(ServerWorld world, BlockPos c, int radius) {
        for (int tries = 0; tries < 18; tries++) {
            double a = world.random.nextDouble() * Math.PI * 2;
            int x = c.getX() + (int) Math.round(Math.cos(a) * radius);
            int z = c.getZ() + (int) Math.round(Math.sin(a) * radius);
            for (int y = c.getY() + 2; y >= c.getY() - 3; y--) {
                BlockPos p = new BlockPos(x, y, z);
                if (world.getBlockState(p).isAir() && world.getBlockState(p.up()).isAir()
                        && world.getBlockState(p.up(2)).isAir()
                        && world.getBlockState(p.down()).isSolidBlock(world, p.down())) {
                    return p;
                }
            }
        }
        return null;
    }

    // ── fins de run ───────────────────────────────────────────────────
    private static void win(Run r, ServerPlayerEntity pl, ServerWorld world) {
        cleanup(r, world);
        DungeonStats.record(pl, r.type);
        // PHASE 5 : le donjon nourrit la recherche (PR + un Plan à redéployer)
        Research.award(pl, Research.Source.DUNGEON, 1);
        ItemStack plan = new ItemStack(gg.echelon.harbor.HarborBlocks.PLAN);
        if (!pl.giveItemStack(plan)) pl.dropItem(plan, false);
        pl.networkHandler.sendPacket(new TitleFadeS2CPacket(8, 60, 15));
        pl.networkHandler.sendPacket(new TitleS2CPacket(Text.literal("§6✦ DONJON TERMINÉ ✦")));
        pl.networkHandler.sendPacket(new SubtitleS2CPacket(
                Text.literal("§f" + r.name.toUpperCase() + "  §7— le Capitaine est tombé")));
        world.playSound(null, pl.getBlockPos(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE,
                SoundCategory.PLAYERS, 0.9f, 1f);

        float mult = DungeonTypes.ALL[r.type].rewardMult();
        pl.giveItemStack(new ItemStack(Items.EMERALD, Math.round((10 + 8 * r.difficulty) * mult)));
        pl.giveItemStack(new ItemStack(Items.DIAMOND, Math.round((1 + 2 * r.difficulty) * mult)));
        if (r.difficulty >= 2 && world.random.nextFloat() < 0.35f * r.difficulty) {
            pl.giveItemStack(new ItemStack(Items.TRIDENT));
            pl.sendMessage(Text.literal("§b⚡ Le trident du Capitaine est à toi !"), false);
        }

        // BRANCHE la victoire sur la colonne vertébrale (même esprit que la prime
        // kraken du Logbook) : XP de battlepass + prime CoinZ, scalées par la
        // difficulté ET le rewardMult du type de donjon.
        BattlePass.addXp(pl, 300 + 150 * r.difficulty, "donjon");
        long prime = Math.round((100 + 100 * r.difficulty) * mult);
        CoinZ.add(pl.getUuid(), prime);

        pl.sendMessage(Text.literal("§a⚓ Butin : §2" + (10 + 8 * r.difficulty) + " émeraudes §b+ "
                + (1 + 2 * r.difficulty) + " diamants §7+ ")
                .append(CoinZ.display(prime)), false);

        world.spawnParticles(ParticleTypes.REVERSE_PORTAL, pl.getX(), pl.getY() + 1, pl.getZ(),
                60, 0.5, 1, 0.5, 0.1);
        pl.teleport(world, r.returnPos.getX() + 0.5, r.returnPos.getY(), r.returnPos.getZ() + 0.5,
                pl.getYaw(), pl.getPitch());
        world.playSound(null, r.returnPos, SoundEvents.BLOCK_END_PORTAL_SPAWN, SoundCategory.BLOCKS, 0.5f, 1.6f);
    }

    private static void fail(Run r, ServerPlayerEntity pl, ServerWorld world) {
        cleanup(r, world);
        if (pl != null) {
            pl.sendMessage(Text.literal("§c☠ Donjon échoué — le portail s'est refermé."), false);
        }
    }

    private static void cleanup(Run r, ServerWorld world) {
        for (UUID id : r.mobs) {
            var e = world.getEntity(id);
            if (e != null) {
                world.spawnParticles(ParticleTypes.POOF, e.getX(), e.getY() + 0.5, e.getZ(), 8, 0.3, 0.3, 0.3, 0.02);
                e.discard();
            }
        }
        r.mobs.clear();
        r.pending.clear();
        if (r.bossId != null) {
            var b = world.getEntity(r.bossId);
            if (b != null && b.isAlive()) b.discard();
        }
        if (r.bossBar != null) {
            r.bossBar.clearPlayers();
            r.bossBar.setVisible(false);
        }
        for (BlockPos bp : r.barrels) {
            if (world.getBlockState(bp).isOf(gg.echelon.harbor.HarborBlocks.EXPLOSIVE_BARREL)) {
                world.setBlockState(bp, Blocks.AIR.getDefaultState());
            }
        }
        r.barrels.clear();
    }
}
