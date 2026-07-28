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
import net.minecraft.block.entity.ChestBlockEntity;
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
 * barils de poudre, coffres de salve, et BOSS final — le Capitaine Maudit
 * (bossbar, invocations, charge, VRAIE seconde phase à mi-vie : renforts,
 * frappes de flammes, cadence accélérée). À la mort du boss : coffre de
 * récompenses matérialisé dans l'arène, 15 s pour le vider, puis retour au
 * portail. Premier clear d'un type = butin ×2 + annonce serveur.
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
        int phase;             // 0 = compte à rebours, 1 = combat, 2 = BOSS, 3 = butin
        int stateTicks;
        final Set<UUID> mobs = new HashSet<>();
        final Set<BlockPos> barrels = new HashSet<>();
        final List<Pending> pending = new ArrayList<>();
        /** coffres de salve posés en cours de run — retirés à la fermeture. */
        final List<BlockPos> chests = new ArrayList<>();
        /**
         * Blocs de TERRAIN posés par une mécanique de type (l'eau qui monte de
         * la Cale Inondée). Sans ce suivi ils survivaient à la run : l'arène
         * finissait noyée pour l'instance suivante qui réutilise l'emprise.
         * Borné — au-delà on arrête d'en poser plutôt que de faire enfler le set.
         */
        final Set<BlockPos> terrain = new HashSet<>();
        // boss
        UUID bossId;
        ServerBossBar bossBar;
        int abilityTicks;
        boolean enraged;
        Vec3d lastBossPos;
        // frappe de flammes (phase enragée)
        BlockPos bossStrikePos; int bossStrikeTicks = -1;
        // onde de choc
        BlockPos pendingStrike; long strikeAt;
        int waveTick = -1;         // ticks depuis le lancement de l'onde (-1 = aucune)
        Vec3d waveCenter;
        boolean waveHit;
        boolean waveHintShown;
        // ── KILLSTREAK & COMBO (par-run : la mort ou la fin de run détruit la
        // Run, donc le reset « à la mort » est structurel, pas un flag).
        int streak;              // kills sans mourir dans CETTE run
        int comboHits;           // coups portés en chaîne (<2,5 s d'écart)
        long lastHitTick = -1;   // tick du dernier coup porté (-1 = pas de combo)
        float comboMult = 1.0f;  // multiplicateur courant (1.0 → 1.5, palier /5 hits)
    }

    private static final Map<UUID, Run> RUNS = new HashMap<>();

    private Dungeons() {}

    public static void init() {
        ServerTickEvents.END_SERVER_TICK.register(srv -> Perf.time("donjons", () -> tick(srv)));

        // ── ARRÊT SERVEUR : les mobs de donjon sont setPersistent(). Sans cette
        // passe, un /stop en pleine run les sauvegarde dans le chunk et ils
        // rouvrent les yeux au redémarrage, dans une arène sans run — hors de
        // portée de tout cleanup() puisque la Run, elle, ne survit pas.
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPING.register(srv -> {
            for (Run r : RUNS.values()) {
                ServerWorld w = r.worldId != null ? Rafts.worldById(srv, r.worldId) : null;
                if (w == null) w = srv.getOverworld();
                cleanup(r, w);
                removeChests(r, w);
            }
            RUNS.clear();
            DungeonInstances.clear();
        });

        // ── KILLSTREAK : chaque mob de la run tué par le joueur nourrit la série
        net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (!(source.getAttacker() instanceof ServerPlayerEntity pl)) return;
            Run r = RUNS.get(pl.getUuid());
            if (r == null) return;
            UUID id = entity.getUuid();
            if (!r.mobs.contains(id) && !id.equals(r.bossId)) return;
            if (!(entity.getWorld() instanceof ServerWorld world)) return;
            onDungeonKill(r, pl, world);
        });

        // ── COMBO DE DÉGÂTS : bonus additionnel APRÈS le coup vanilla (pattern
        // ZirconWeapons : dégât ajouté + reset i-frames + garde ré-entrante).
        net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents.AFTER_DAMAGE.register(
                (entity, source, baseDamage, taken, blocked) -> {
            if (comboReentrant || blocked || taken <= 0f) return;
            // le joueur en run SE FAIT toucher → son combo casse
            if (entity instanceof ServerPlayerEntity victim) {
                Run rv = RUNS.get(victim.getUuid());
                if (rv != null && rv.comboMult > 1.0f && source.getAttacker() != null) {
                    rv.comboHits = 0; rv.lastHitTick = -1; rv.comboMult = 1.0f;
                    victim.sendMessage(Text.literal("§c✖ Combo brisé !"), true);
                }
                return;
            }
            // coup de mêlée DIRECT d'un joueur sur un mob de SA run uniquement
            if (!(source.getAttacker() instanceof ServerPlayerEntity pl) || source.getSource() != pl) return;
            Run r = RUNS.get(pl.getUuid());
            if (r == null) return;
            UUID id = entity.getUuid();
            if (!r.mobs.contains(id) && !id.equals(r.bossId)) return;
            if (!(entity.getWorld() instanceof ServerWorld world)) return;

            long t = world.getTime();
            r.comboHits = (r.lastHitTick >= 0 && t - r.lastHitTick <= 50) ? r.comboHits + 1 : 1;
            r.lastHitTick = t;
            // ×1,0 → ×1,5 : +0,1 par palier de 5 hits, cap ×1,5 (25 hits)
            float mult = Math.min(1.5f, 1.0f + 0.1f * (r.comboHits / 5));
            if (mult > r.comboMult + 1e-4f) {
                r.comboMult = mult;
                pl.sendMessage(Text.literal(String.format(java.util.Locale.ROOT, "§b⚔ COMBO ×%.1f !", mult)), true);
                world.playSound(null, entity.getBlockPos(), SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME,
                        SoundCategory.PLAYERS, 1f, 0.8f + 0.2f * Math.round((mult - 1f) * 10));
                world.spawnParticles(ParticleTypes.ENCHANTED_HIT,
                        entity.getX(), entity.getBodyY(0.6), entity.getZ(), 14, 0.3, 0.4, 0.3, 0.2);
            }
            if (r.comboMult > 1.0f && entity.isAlive()) {
                float bonus = taken * (r.comboMult - 1f);
                comboReentrant = true;
                try {
                    entity.timeUntilRegen = 0;
                    entity.damage(world.getDamageSources().playerAttack(pl), bonus);
                } finally {
                    comboReentrant = false;
                }
            }
        });
    }

    /** garde ré-entrante : notre dégât bonus ne re-déclenche pas AFTER_DAMAGE. */
    private static boolean comboReentrant = false;

    /** kill validé dans la run : série +1, Or par kill dès 10, palier tous les 5. */
    private static void onDungeonKill(Run r, ServerPlayerEntity pl, ServerWorld world) {
        r.streak++;
        // Or bonus PAR KILL qui grimpe avec la série : +1 dès 10, +2 dès 20, cap +3
        int goldPerKill = Math.min(3, r.streak / 10);
        if (goldPerKill > 0) Gold.add(pl.getUuid(), goldPerKill);
        if (r.streak % 5 != 0) return;
        // PALIER (5/10/15/20…) : annonce + son montant + bonus qui grimpe
        int tier = r.streak / 5;
        String bonus = tier >= 3 ? " §7(+absorption)" : goldPerKill > 0 ? " §7(+" + goldPerKill + " Or/kill)" : "";
        pl.sendMessage(Text.literal("§6🔥 SÉRIE DE " + r.streak + " KILLS !" + bonus), true);
        world.playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_NOTE_BLOCK_BELL.value(),
                SoundCategory.PLAYERS, 1f, Math.min(2f, 0.7f + 0.15f * tier));
        world.spawnParticles(ParticleTypes.FLAME, pl.getX(), pl.getY() + 1.2, pl.getZ(),
                10 + 4 * tier, 0.4, 0.5, 0.4, 0.03);
        // vitesse courte durée à CHAQUE palier (durée qui grimpe), absorption dès 15
        pl.addStatusEffect(new net.minecraft.entity.effect.StatusEffectInstance(
                net.minecraft.entity.effect.StatusEffects.SPEED, 120 + 20 * tier, 0, false, false, true));
        if (tier >= 3) {
            pl.addStatusEffect(new net.minecraft.entity.effect.StatusEffectInstance(
                    net.minecraft.entity.effect.StatusEffects.ABSORPTION, 600, tier >= 5 ? 1 : 0, false, false, true));
        }
    }

    public static boolean active(ServerPlayerEntity pl) { return RUNS.containsKey(pl.getUuid()); }

    /** type (0..9, cf. {@link DungeonTypes}) de la run en cours de ce joueur,
     *  -1 s'il n'en a aucune. Lecture seule, pour l'écran /donjons. */
    public static int activeType(ServerPlayerEntity pl) {
        Run r = pl == null ? null : RUNS.get(pl.getUuid());
        return r == null ? -1 : r.type;
    }

    /**
     * Pré-contrôle appelable AVANT toute mise en scène (particules de départ,
     * consommation d'un ticket…) : le joueur peut-il ouvrir un donjon ?
     * Prévient lui-même en cas de refus.
     */
    public static boolean hasRoom(ServerPlayerEntity pl) {
        if (RUNS.containsKey(pl.getUuid())) {
            pl.sendMessage(Text.literal("§c⚓ Tu es déjà dans un donjon."), true);
            return false;
        }
        if (DungeonInstances.full()) {
            pl.sendMessage(Text.literal("§c⚓ Trop de donjons ouverts en ce moment ("
                    + DungeonInstances.live() + "/" + DungeonInstances.MAX + ") — réessaie dans un instant."), false);
            return false;
        }
        return true;
    }

    /**
     * OUVERTURE D'UN DONJON — le SEUL point d'entrée à utiliser.
     *
     * <p>Réserve une emprise propre au joueur ({@link DungeonInstances}), y
     * creuse une arène neuve, téléporte le joueur dedans et lance la run. Deux
     * joueurs qui ouvrent un donjon au même endroit et au même instant se
     * retrouvent dans deux salles distinctes, séparées d'assez de roche pour
     * que ni les salves, ni le boss, ni le coffre ne se mélangent.</p>
     *
     * <p>Le scaling d'équipe reste intact : {@code teamCount()} compte les
     * joueurs à 30 blocs du centre, donc un ami téléporté DANS l'instance
     * durcit bien les mobs. Ce qui disparaît, c'est le passant qui nettoyait la
     * salve d'autrui sans le savoir.</p>
     *
     * @param anchor point souhaité pour l'arène (sous le portail, sous les
     *               pieds du joueur…) — l'allocateur s'en écarte si l'emprise
     *               est déjà prise.
     * @return {@code false} si aucune instance n'a pu être ouverte (le joueur
     *         n'a alors PAS été déplacé : l'appelant peut annuler sans frais).
     */
    public static boolean begin(ServerPlayerEntity pl, String name, int difficulty,
                                BlockPos anchor, BlockPos returnPos, int type) {
        if (!hasRoom(pl)) return false;
        ServerWorld world = pl.getServerWorld();
        BlockPos center = DungeonInstances.claim(world, anchor, pl.getUuid());
        if (center == null) {
            pl.sendMessage(Text.literal("§c⚓ Aucune emprise libre pour creuser ce donjon."), false);
            return false;
        }
        BlockPos spawn = DungeonBuilder.buildPirate(world, center, type);
        pl.teleport(world, spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5, pl.getYaw(), pl.getPitch());
        start(pl, name, difficulty, center.up(), returnPos, type);
        return true;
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
        // RYTHME : les premiers types sont courts (2 salves), les derniers longs
        // (3 salves), le Sans-Tête pousse à 4 via extraWaves. La difficulté ne
        // rallonge plus la run (elle densifie et durcit les salves à la place).
        r.totalWaves = Math.max(2, Math.min(4,
                (type >= 5 ? 3 : 2) + DungeonTypes.ALL[type].extraWaves()));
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
            // EXPLOIT : on résout TOUJOURS le monde mémorisé au démarrage. En se
            // basant sur le monde COURANT du joueur, un /spawn ou /warp en pleine
            // run faisait chercher mobs et boss dans la mauvaise dimension → tous
            // « morts » → win() gratuit (loot + XP + prime), et cleanup() ratait
            // les mobs persistants restés à vie dans l'arène.
            ServerWorld resolved = r.worldId != null ? Rafts.worldById(srv, r.worldId) : null;
            if (resolved == null && pl != null) resolved = pl.getServerWorld();
            final ServerWorld world = resolved != null ? resolved : srv.getOverworld();
            if (pl == null || pl.isDead()) {
                // phase 3 = boss déjà tombé : la victoire est acquise, on referme
                // proprement sans message d'échec.
                if (r.phase == 3) cleanup(r, world);
                else fail(r, pl, world);
                done.add(r.player);
                continue;
            }
            // joueur téléporté hors du monde de la run → run échouée (le donjon
            // ne se gagne pas depuis le spawn), nettoyage dans le BON monde.
            if (pl.getServerWorld() != world) {
                if (r.phase == 3) cleanup(r, world);
                else fail(r, pl, world);
                done.add(r.player);
                continue;
            }
            // ABANDON : s'éloigner franchement de l'arène (remonter le puits,
            // s'échapper à la pioche…) referme le donjon. Vérif 1×/s, 0 scan.
            if (r.phase < 3 && world.getTime() % 20 == 0) {
                double dx = pl.getX() - r.center.getX(), dz = pl.getZ() - r.center.getZ();
                if (dx * dx + dz * dz > 60 * 60 || pl.getY() - r.center.getY() > 30) {
                    fail(r, pl, world);
                    done.add(r.player);
                    continue;
                }
            }

            // COMBO : 4 s (80 ticks) sans frapper → le multiplicateur retombe
            if (r.comboMult > 1.0f && r.lastHitTick >= 0 && world.getTime() - r.lastHitTick > 80) {
                r.comboHits = 0; r.lastHitTick = -1; r.comboMult = 1.0f;
                pl.sendMessage(Text.literal("§8⚔ Combo retombé."), true);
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
                        spawnWaveChest(r, pl, world);
                        r.phase = 0;
                        r.stateTicks = 80;
                    } else {
                        // compteur lisible + rappel des fuyards (l'enderman qui se
                        // téléporte hors de l'arène ne doit pas bloquer la salve).
                        // Série et combo FUSIONNÉS sur la même ligne : l'actionbar
                        // est unique, deux messages se battraient à l'écran.
                        pl.sendMessage(Text.literal(statusLine(r)), true);
                        for (UUID id : r.mobs) {
                            var e = world.getEntity(id);
                            if (e != null && e.isAlive()
                                    && !e.getBlockPos().isWithinDistance(r.center, 28)) {
                                BlockPos back = ringSpot(world, r.center, 5);
                                if (back != null) {
                                    e.refreshPositionAfterTeleport(back.getX() + 0.5, back.getY(), back.getZ() + 0.5);
                                    world.spawnParticles(ParticleTypes.PORTAL, back.getX() + 0.5,
                                            back.getY() + 1, back.getZ() + 0.5, 12, 0.3, 0.5, 0.3, 0.05);
                                }
                            }
                        }
                    }
                }
            } else if (r.phase == 2) {
                tickBoss(r, pl, world, done);
            } else if (r.phase == 3) {
                // BUTIN : le coffre est posé, compte à rebours avant le retour
                if (r.stateTicks % 20 == 0) {
                    pl.sendMessage(Text.literal("§6⚓ Retour au portail dans §f"
                            + (r.stateTicks / 20) + " s §6— vide le coffre !"), true);
                }
                if (--r.stateTicks <= 0) {
                    world.spawnParticles(ParticleTypes.REVERSE_PORTAL, pl.getX(), pl.getY() + 1, pl.getZ(),
                            60, 0.5, 1, 0.5, 0.1);
                    pl.teleport(world, r.returnPos.getX() + 0.5, r.returnPos.getY(), r.returnPos.getZ() + 0.5,
                            pl.getYaw(), pl.getPitch());
                    world.playSound(null, r.returnPos, SoundEvents.BLOCK_END_PORTAL_SPAWN,
                            SoundCategory.BLOCKS, 0.5f, 1.6f);
                    // le délai avait une valeur d'annonce mais aucune dent : les
                    // coffres restaient à vie dans l'arène (butin gratuit pour
                    // qui revenait, et blocs orphelins dans l'emprise rendue).
                    removeChests(r, world);
                    done.add(r.player);
                }
            }
            if (r.phase == 1 || r.phase == 2) special(r, pl, world);
        }
        // POINT UNIQUE de fermeture : quelle que soit la sortie (victoire,
        // échec, abandon, déconnexion, changement de monde), l'emprise est
        // rendue ici et nulle part ailleurs — impossible d'oublier une branche
        // et de fuir un slot jusqu'au plafond.
        for (UUID id : done) {
            RUNS.remove(id);
            DungeonInstances.release(id);
        }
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
                        if (world.getBlockState(wp).isAir() && r.terrain.size() < 600) {
                            world.setBlockState(wp, net.minecraft.block.Blocks.WATER.getDefaultState(), 2 | 16);
                            r.terrain.add(wp.toImmutable());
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

    /** ligne d'actionbar unique : ennemis restants | série | combo (fusion). */
    private static String statusLine(Run r) {
        StringBuilder sb = new StringBuilder("§7⚔ Ennemis restants : §c").append(r.mobs.size());
        if (r.streak >= 5) sb.append(" §8| §6🔥 Série ").append(r.streak);
        if (r.comboMult > 1.0f) sb.append(" §8| §b⚔ ×").append(String.format(java.util.Locale.ROOT, "%.1f", r.comboMult));
        return sb.toString();
    }

    /** joueurs à portée de l'arène (scaling équipe : +40 % de vie des mobs par
     *  joueur supplémentaire). Boucle sur les joueurs du monde — pas de scan. */
    private static int teamCount(ServerWorld world, BlockPos center) {
        int n = 0;
        for (ServerPlayerEntity p : world.getPlayers()) {
            if (!p.isSpectator() && p.getBlockPos().isWithinDistance(center, 30)) n++;
        }
        return Math.max(1, n);
    }

    // ── salves ────────────────────────────────────────────────────────
    private static final String[] MOB_NAMES = {"§b☠ Noyé", "§d☠ Écumeur", "§c☠ Maudit"};

    private static void spawnWave(Run r, ServerPlayerEntity pl, ServerWorld world) {
        r.wave++;
        r.phase = 1;
        int team = teamCount(world, r.center);
        int count = 3 + r.wave * 2 + r.difficulty + 2 * (team - 1);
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

    /** coffre de salve : apparaît quand la salle est nettoyée — petit butin
     *  immédiat qui donne le goût d'y retourner. Retiré si la run échoue. */
    private static void spawnWaveChest(Run r, ServerPlayerEntity pl, ServerWorld world) {
        BlockPos cp = ringSpot(world, r.center, 3 + world.random.nextInt(3));
        if (cp == null) return;
        world.setBlockState(cp, Blocks.CHEST.getDefaultState(), 3);
        if (!(world.getBlockEntity(cp) instanceof ChestBlockEntity chest)) return;
        var rnd = world.random;
        chest.setStack(11, new ItemStack(Items.EMERALD, 2 + r.wave + r.difficulty));
        chest.setStack(13, new ItemStack(rnd.nextBoolean() ? Items.GOLDEN_CARROT : Items.COOKED_SALMON,
                2 + rnd.nextInt(3)));
        if (rnd.nextFloat() < 0.30f) chest.setStack(15, new ItemStack(Items.GOLD_INGOT, 2 + rnd.nextInt(3)));
        if (r.difficulty >= 3 && rnd.nextFloat() < 0.25f) {
            chest.setStack(4, new ItemStack(gg.echelon.harbor.HarborBlocks.CRATE_KEY, 1));
        }
        r.chests.add(cp);
        world.spawnParticles(ParticleTypes.GLOW, cp.getX() + 0.5, cp.getY() + 0.8, cp.getZ() + 0.5,
                20, 0.4, 0.5, 0.4, 0.02);
        world.playSound(null, cp, SoundEvents.BLOCK_ENDER_CHEST_OPEN, SoundCategory.BLOCKS, 0.8f, 1.4f);
        pl.sendMessage(Text.literal("§6🧰 Un coffre de salve apparaît !"), false);
    }

    private static void spawnMob(Run r, ServerPlayerEntity pl, ServerWorld world, BlockPos sp, EntityType<?> type) {
        var mob = type.create(world);
        if (!(mob instanceof HostileEntity h)) return;
        h.refreshPositionAndAngles(sp.getX() + 0.5, sp.getY(), sp.getZ() + 0.5,
                world.random.nextFloat() * 360f, 0);
        int team = teamCount(world, r.center);
        var hp = h.getAttributeInstance(EntityAttributes.GENERIC_MAX_HEALTH);
        if (hp != null) {
            hp.setBaseValue(hp.getBaseValue() * (1 + 0.25 * r.difficulty + 0.1 * r.wave)
                    * (1 + 0.4 * (team - 1)));
            h.setHealth((float) hp.getBaseValue());
        }
        var spd = h.getAttributeInstance(EntityAttributes.GENERIC_MOVEMENT_SPEED);
        if (spd != null) spd.setBaseValue(spd.getBaseValue() * (1 + 0.06 * r.difficulty
                + (r.type == 9 ? 0.10 : 0)));
        // ÉCART RÉEL entre types : les derniers donjons frappent plus fort
        var atk = h.getAttributeInstance(EntityAttributes.GENERIC_ATTACK_DAMAGE);
        if (atk != null && r.type >= 6) {
            atk.setBaseValue(atk.getBaseValue() * (1.15 + 0.10 * (r.type - 6)));
        }
        h.setCustomName(Text.literal(MOB_NAMES[r.difficulty - 1]));
        if (r.type == 7) {   // ARSENAL ROUILLÉ : blindés
            h.equipStack(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
            h.equipStack(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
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
        int team = teamCount(world, r.center);
        double teamMult = 1 + 0.4 * (team - 1);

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
                if (hp2 != null) { hp2.setBaseValue((120 + 30 * r.difficulty) * teamMult); jk.setHealth((float) hp2.getBaseValue()); }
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
        if (hp != null) { hp.setBaseValue((70 + 40 * r.difficulty) * (r.type == 9 ? 1.5 : 1) * teamMult); boss.setHealth((float) hp.getBaseValue()); }
        var dmg = boss.getAttributeInstance(EntityAttributes.GENERIC_ATTACK_DAMAGE);
        if (dmg != null) dmg.setBaseValue(5 + 2.0 * r.difficulty + (r.type >= 7 ? 2 : 0));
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
        world.playSound(null, sp, SoundEvents.ENTITY_ENDER_DRAGON_AMBIENT, SoundCategory.HOSTILE, 0.6f, 0.6f);
    }

    private static void tickBoss(Run r, ServerPlayerEntity pl, ServerWorld world, List<UUID> done) {
        var e = world.getEntity(r.bossId);
        if (!(e instanceof HostileEntity boss) || !boss.isAlive()) {
            // victoire ! le coffre du Capitaine se matérialise dans l'arène
            startLoot(r, pl, world);
            return;
        }
        r.lastBossPos = boss.getPos();
        r.bossBar.setPercent(Math.max(0f, boss.getHealth() / boss.getMaxHealth()));
        boss.setTarget(pl);
        r.abilityTicks++;

        // ambiance sourde : cloche grave qui bat pendant tout le combat
        if (r.abilityTicks % 150 == 0) {
            world.playSound(null, r.center, SoundEvents.BLOCK_BELL_RESONATE,
                    SoundCategory.HOSTILE, 0.5f, 0.5f);
        }

        // aura : fumée d'âme qui suinte
        if (r.abilityTicks % 8 == 0) {
            world.spawnParticles(ParticleTypes.SCULK_SOUL, boss.getX(), boss.getY() + 1.4, boss.getZ(),
                    2, 0.3, 0.4, 0.3, 0.01);
        }

        // CHARGE : bond vers le joueur toutes les 5 s (4 s enragé)
        if (r.abilityTicks % (r.enraged ? 80 : 100) == 0) {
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

        // ONDE DE CHOC : télégraphe (cri + particules qui convergent) puis vague
        // au sol — cadence ACCÉLÉRÉE en phase enragée.
        int wp = r.enraged ? 110 : 160;
        if (r.abilityTicks % wp == wp - 30) {
            world.playSound(null, boss.getBlockPos(), SoundEvents.ENTITY_EVOKER_PREPARE_ATTACK,
                    SoundCategory.HOSTILE, 1f, 0.7f);
            world.spawnParticles(ParticleTypes.SCULK_CHARGE_POP, boss.getX(), boss.getY() + 0.3, boss.getZ(),
                    30, 2.5, 0.2, 2.5, -0.15);
        }
        if (r.abilityTicks % wp == wp - 15) {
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

        // PHASE 2 à mi-vie : plus rapide, renforts immédiats, frappes de flammes
        if (!r.enraged && boss.getHealth() < boss.getMaxHealth() / 2) {
            r.enraged = true;
            var spd = boss.getAttributeInstance(EntityAttributes.GENERIC_MOVEMENT_SPEED);
            if (spd != null) spd.setBaseValue(spd.getBaseValue() * 1.35);
            r.bossBar.setColor(BossBar.Color.PURPLE);
            r.bossBar.setName(Text.literal("☠ Capitaine Maudit — §5ENRAGÉ§f — " + r.name.toUpperCase()));
            pl.networkHandler.sendPacket(new TitleFadeS2CPacket(2, 24, 6));
            pl.networkHandler.sendPacket(new TitleS2CPacket(Text.literal("§5⚡ IL S'ÉNERVE ⚡")));
            pl.networkHandler.sendPacket(new SubtitleS2CPacket(Text.literal("§7Renforts… et le sol va brûler.")));
            world.playSound(null, boss.getBlockPos(), SoundEvents.ENTITY_ENDER_DRAGON_GROWL,
                    SoundCategory.HOSTILE, 0.7f, 1.5f);
            // renforts d'enrage : l'équipage du type surgit autour de lui
            EntityType<?>[] pool = DungeonTypes.ALL[r.type].mobs();
            for (int i = 0; i < 2 + r.difficulty; i++) {
                BlockPos sp = ringSpot(world, boss.getBlockPos(), 4);
                if (sp != null) r.pending.add(new Pending(sp, pool[world.random.nextInt(pool.length)], 22 + i * 4));
            }
        }
        if (r.enraged && r.abilityTicks % 4 == 0) {
            world.spawnParticles(ParticleTypes.SOUL_FIRE_FLAME, boss.getX(), boss.getY() + 0.8, boss.getZ(),
                    2, 0.25, 0.5, 0.25, 0.015);
        }

        // FRAPPE DE FLAMMES (enragé seulement) : marque ta position, brûle 1,2 s après
        if (r.enraged && r.abilityTicks % 90 == 45) {
            r.bossStrikePos = pl.getBlockPos();
            r.bossStrikeTicks = 25;
            world.playSound(null, r.bossStrikePos, SoundEvents.ENTITY_BLAZE_AMBIENT,
                    SoundCategory.HOSTILE, 0.9f, 0.7f);
        }
        if (r.bossStrikeTicks >= 0) {
            if (r.bossStrikeTicks % 4 == 0 && r.bossStrikePos != null) {
                world.spawnParticles(ParticleTypes.FLAME,
                        r.bossStrikePos.getX() + 0.5, r.bossStrikePos.getY() + 0.2, r.bossStrikePos.getZ() + 0.5,
                        14, 1.1, 0.15, 1.1, 0.02);
            }
            if (--r.bossStrikeTicks < 0 && r.bossStrikePos != null) {
                world.spawnParticles(ParticleTypes.LAVA,
                        r.bossStrikePos.getX() + 0.5, r.bossStrikePos.getY() + 0.3, r.bossStrikePos.getZ() + 0.5,
                        25, 1.2, 0.3, 1.2, 0.05);
                world.playSound(null, r.bossStrikePos, SoundEvents.ENTITY_GENERIC_EXPLODE.value(),
                        SoundCategory.HOSTILE, 0.7f, 1.3f);
                if (pl.getBlockPos().isWithinDistance(r.bossStrikePos, 2.5)) {
                    pl.damage(world.getDamageSources().onFire(), 3 + 2f * r.difficulty);
                    pl.setOnFireFor(2);
                }
                r.bossStrikePos = null;
            }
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
    /** boss tombé : stats + prime immédiates, coffre de récompenses matérialisé
     *  dans l'arène (particules + son), puis phase 3 = 15 s pour le vider. */
    private static void startLoot(Run r, ServerPlayerEntity pl, ServerWorld world) {
        cleanup(r, world);   // purge mobs restants + bossbar + barils
        boolean first = DungeonStats.clearsByType(pl.getUuid())[r.type] == 0;
        DungeonStats.record(pl, r.type);
        // PHASE 5 : le donjon nourrit la recherche (PR + un Plan à redéployer)
        Research.award(pl, Research.Source.DUNGEON, 1);
        ItemStack plan = new ItemStack(gg.echelon.harbor.HarborBlocks.PLAN);
        if (!pl.giveItemStack(plan)) pl.dropItem(plan, false);

        pl.networkHandler.sendPacket(new TitleFadeS2CPacket(8, 60, 15));
        pl.networkHandler.sendPacket(new TitleS2CPacket(Text.literal(first
                ? "§6✦ PREMIER CLEAR — BUTIN ×2 ✦" : "§6✦ DONJON TERMINÉ ✦")));
        pl.networkHandler.sendPacket(new SubtitleS2CPacket(
                Text.literal("§f" + r.name.toUpperCase() + "  §7— le Capitaine est tombé")));
        world.playSound(null, pl.getBlockPos(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE,
                SoundCategory.PLAYERS, 0.9f, 1f);
        if (first) {
            // annonce serveur : le premier clear d'un type se fête
            world.getServer().getPlayerManager().broadcast(Text.literal(
                    "§6☠ §e" + pl.getGameProfile().getName() + "§6 a vaincu §c"
                            + DungeonTypes.ALL[r.type].name() + "§6 pour la première fois !"), false);
        }

        float mult = DungeonTypes.ALL[r.type].rewardMult();
        // colonne vertébrale (même esprit que la prime kraken du Logbook) :
        // XP de battlepass + prime CoinZ, scalées par la difficulté ET le
        // rewardMult du type — doublées au premier clear.
        BattlePass.addXp(pl, (300 + 150 * r.difficulty) * (first ? 2 : 1), "donjon");
        long prime = Math.round((100 + 100 * r.difficulty) * mult) * (first ? 2 : 1);
        Gold.add(pl.getUuid(), prime);
        pl.sendMessage(Text.literal("§a⚓ Prime : ").append(Gold.display(prime))
                .append(Text.literal("§7 — le coffre du Capitaine t'attend.")), false);

        // COFFRE DU CAPITAINE : là où le boss est tombé (ou au centre), avec
        // foudre cosmétique + gerbe de particules + son de coffre.
        BlockPos cp = r.lastBossPos != null
                ? BlockPos.ofFloored(r.lastBossPos) : r.center;
        if (!world.getBlockState(cp).isAir() || !world.getBlockState(cp.down()).isSolidBlock(world, cp.down())) {
            BlockPos alt = ringSpot(world, r.center, 2);
            cp = alt != null ? alt : r.center.up();
        }
        world.setBlockState(cp, Blocks.CHEST.getDefaultState(), 3);
        if (world.getBlockEntity(cp) instanceof ChestBlockEntity chest) {
            fillRewardChest(world, chest, r, first);
        }
        r.chests.add(cp);
        world.spawnParticles(ParticleTypes.TOTEM_OF_UNDYING,
                cp.getX() + 0.5, cp.getY() + 1, cp.getZ() + 0.5, 50, 0.6, 0.8, 0.6, 0.15);
        world.spawnParticles(ParticleTypes.FIREWORK,
                cp.getX() + 0.5, cp.getY() + 1.5, cp.getZ() + 0.5, 30, 0.5, 0.7, 0.5, 0.08);
        world.playSound(null, cp, SoundEvents.BLOCK_CHEST_OPEN, SoundCategory.BLOCKS, 1f, 0.8f);
        world.playSound(null, cp, SoundEvents.ENTITY_PLAYER_LEVELUP, SoundCategory.PLAYERS, 0.9f, 0.8f);

        // point d'accroche du chantier « jetons de laboratoire »
        bonusTokenDrop(r.type, r.difficulty);

        r.phase = 3;
        r.stateTicks = 300;   // 15 s pour vider le coffre avant le retour
    }

    /** loot du coffre du Capitaine — par type (rewardMult) et difficulté,
     *  doublé au premier clear du type. */
    private static void fillRewardChest(ServerWorld world, ChestBlockEntity chest, Run r, boolean first) {
        var rnd = world.random;
        int d = r.difficulty;
        float mult = DungeonTypes.ALL[r.type].rewardMult() * (first ? 2f : 1f);
        chest.setStack(10, new ItemStack(Items.EMERALD,
                Math.min(64, Math.round((10 + 8 * d) * mult))));
        chest.setStack(12, new ItemStack(Items.DIAMOND,
                Math.min(64, Math.round((1 + 2 * d) * mult))));
        chest.setStack(14, new ItemStack(Items.GOLD_INGOT,
                Math.min(64, Math.round((6 + 5 * d) * mult))));
        chest.setStack(16, new ItemStack(gg.echelon.harbor.HarborBlocks.CRATE_KEY,
                1 + (d >= 3 ? 1 : 0) + (first ? 1 : 0)));
        chest.setStack(4, new ItemStack(gg.echelon.harbor.HarborBlocks.ECHELONIUM,
                Math.max(1, d + r.type / 4)));
        if (d >= 2) {
            chest.setStack(6, new ItemStack(gg.echelon.harbor.HarborBlocks.ZIRCON_INGOT, 1 + rnd.nextInt(2)));
        }
        if (d >= 3 || first || rnd.nextFloat() < 0.35f) {
            chest.setStack(22, gg.echelon.harbor.item.EmeraldBookItem.random(world));
        }
        chest.setStack(24, new ItemStack(Items.GOLDEN_APPLE, 1 + rnd.nextInt(2)));
        if (d >= 2 && rnd.nextFloat() < 0.35f * d) {
            chest.setStack(26, new ItemStack(Items.TRIDENT));
        }
        // JETON DE LABORATOIRE — drop rare du coffre du Capitaine : chance qui
        // monte avec la difficulté (11 % → 26 %), garanti au premier clear du type.
        if (first || rnd.nextFloat() < 0.06f + 0.05f * d) {
            chest.setStack(8, new ItemStack(gg.echelon.harbor.HarborNewItems.LAB_TOKEN));
        }
    }

    /**
     * POINT D'ACCROCHE — « jetons de laboratoire ».
     *
     * <p>Appelée à CHAQUE loot de boss (depuis {@link #startLoot}), après le
     * remplissage du coffre du Capitaine. Le chantier « jetons de laboratoire »
     * y branchera le drop rare (item défini dans HarborBlocks par un autre
     * chantier) : typiquement un tirage {@code rnd.nextFloat() < p(type, difficulty)}
     * qui glisse le jeton dans un slot libre du coffre ou le donne au joueur.
     * Pour l'instant : volontairement vide.</p>
     */
    private static void bonusTokenDrop(int type, int difficulty) {
        // BRANCHÉ : le drop du jeton (harbor:lab_token) est posé dans le coffre
        // du Capitaine par fillRewardChest (slot 8 — le coffre y est en main,
        // cette signature-ci n'y donne pas accès). Méthode conservée comme
        // point d'accroche si un drop hors-coffre devient nécessaire.
    }

    /** retire les coffres (salve + Capitaine) encore posés dans l'arène. */
    private static void removeChests(Run r, ServerWorld world) {
        for (BlockPos cp : r.chests) {
            if (world.getBlockState(cp).isOf(Blocks.CHEST)) {
                world.removeBlockEntity(cp);
                world.setBlockState(cp, Blocks.AIR.getDefaultState(), 2 | 16);
            }
        }
        r.chests.clear();
    }

    private static void fail(Run r, ServerPlayerEntity pl, ServerWorld world) {
        cleanup(r, world);
        removeChests(r, world);   // les coffres non vidés partent avec le donjon
        if (pl != null) {
            pl.networkHandler.sendPacket(new TitleFadeS2CPacket(4, 40, 10));
            pl.networkHandler.sendPacket(new TitleS2CPacket(Text.literal("§4☠ DONJON ÉCHOUÉ ☠")));
            pl.networkHandler.sendPacket(new SubtitleS2CPacket(Text.literal("§7Le portail s'est refermé…")));
            pl.sendMessage(Text.literal("§c☠ Donjon échoué — le portail s'est refermé."), false);
            // vivant et encore dans le monde de la run → retour propre au portail
            if (!pl.isDead() && pl.getServerWorld() == world) {
                world.playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_FIRE_EXTINGUISH,
                        SoundCategory.PLAYERS, 0.8f, 0.6f);
                pl.teleport(world, r.returnPos.getX() + 0.5, r.returnPos.getY(),
                        r.returnPos.getZ() + 0.5, pl.getYaw(), pl.getPitch());
            }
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
        // l'eau montée par la Cale Inondée : rendue à l'air, sinon l'emprise
        // repart noyée pour la run suivante qui la réutilise.
        for (BlockPos wp : r.terrain) {
            if (world.getBlockState(wp).isOf(Blocks.WATER)) {
                world.setBlockState(wp, Blocks.AIR.getDefaultState(), 2 | 16);
            }
        }
        r.terrain.clear();
    }
}
