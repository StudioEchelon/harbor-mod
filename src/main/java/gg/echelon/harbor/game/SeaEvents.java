package gg.echelon.harbor.game;

import com.mojang.brigadier.arguments.StringArgumentType;
import gg.echelon.harbor.network.SeaEventPayload;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.Entity;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

/**
 * Événements marins qui IMPACTENT le joueur :
 * — VAGUE SCÉLÉRATE : mur d'eau qui traverse la zone et balaye joueurs/bateaux.
 * — MAELSTRÖM : tourbillon qui aspire vers son centre puis vers le fond.
 * Déclenchement auto (joueurs en mer) + commandes de test /mer vague|tourbillon.
 */
public final class SeaEvents {

    private static final class Event {
        int type;                  // 0 vague, 1 maelström
        ServerWorld world;
        double x, z;
        double dirX, dirZ;
        int age, duration;
        final Set<UUID> swept = new HashSet<>();
    }

    private static final List<Event> EVENTS = new ArrayList<>();
    private static final double WAVE_SPEED = 0.42;   // blocs/tick (~8,4 b/s)

    private SeaEvents() {}

    public static void init() {
        ServerTickEvents.END_SERVER_TICK.register(srv -> Perf.time("mer/debris", () -> tick(srv)));
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("mer")
                        .requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.SEAEVENT))
                        .then(literal("vague").executes(ctx -> {
                            ServerPlayerEntity pl = ctx.getSource().getPlayer();
                            if (pl != null) spawnRogue(ctx.getSource().getServer(), pl);
                            return 1;
                        }))
                        .then(literal("tourbillon").executes(ctx -> {
                            ServerPlayerEntity pl = ctx.getSource().getPlayer();
                            if (pl != null) spawnMaelstrom(ctx.getSource().getServer(), pl);
                            return 1;
                        }))
                        .then(literal("kraken").executes(ctx -> {
                            ServerPlayerEntity pl = ctx.getSource().getPlayer();
                            if (pl != null) {
                                ServerWorld w = pl.getServerWorld();
                                var look = pl.getRotationVec(1f);
                                double x = pl.getX() + look.x * 30, z = pl.getZ() + look.z * 30;
                                if (!w.isChunkLoaded(((int) x) >> 4, ((int) z) >> 4)) return 1;
                                var k = gg.echelon.harbor.Harbor.KRAKEN.create(w);
                                if (k != null) {
                                    k.refreshPositionAndAngles(x, Rafts.seaSurfaceY(w) - 22, z, 0, 0);
                                    w.spawnEntity(k);
                                    w.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_ELDER_GUARDIAN_CURSE,
                                            SoundCategory.HOSTILE, 1.4f, 0.4f);
                                    pl.sendMessage(Text.literal("§5🐙 §fQUELQUE CHOSE D'ÉNORME REMONTE…"), false);
                                }
                            }
                            return 1;
                        }))
                        .then(literal("trombe").executes(ctx -> {
                            ServerPlayerEntity pl = ctx.getSource().getPlayer();
                            if (pl != null) spawnSpout(ctx.getSource().getServer(), pl, 60);
                            return 1;
                        }))
                        .then(literal("requin").executes(ctx -> {
                            ServerPlayerEntity pl = ctx.getSource().getPlayer();
                            if (pl != null) spawnShark(pl.getServerWorld(), pl);
                            return 1;
                        }))));
    }

    /**
     * MENACE DE RETOUR (Phase 3) : porter un cargo lourd attire les prédateurs
     * et la colère de la mer. Poussée par {@link Cargo} 1×/s pour chaque porteur
     * EN MER. Télégraphée (les spawns crient leur arrivée), jamais punitive au
     * hasard : plus tu charges ({@code cargoCount}), plus le retour est tendu —
     * push-your-luck.
     */
    public static void cargoMenace(ServerPlayerEntity pl, int cargoCount) {
        ServerWorld world = pl.getServerWorld();
        float w = Math.min(0.6f, 0.08f * cargoCount);   // pression croissante, bornée
        // requin plus fréquent (borné par le voisinage, comme l'ambiant)
        if (world.random.nextFloat() < w * 0.5f) {
            // idem : rayon de comptage = rayon de despawn (64 blocs), toutes espèces.
            // CAP DUR = 3, comme partout ailleurs : un < 4 laissait passer un
            // QUATRIÈME requin par la voie « menace de cargaison ».
            if (sharksNear(pl) < SHARK_CAP) spawnShark(world, pl);
        }
        // vague scélérate / maelström : rare, un seul évènement à la fois
        if (EVENTS.isEmpty() && world.random.nextFloat() < w / 22f) {
            if (world.random.nextBoolean()) spawnRogue(pl.getServer(), pl);
            else spawnMaelstrom(pl.getServer(), pl);
        }
    }

    // ── entrées publiques pour le métronome raft (OceanEvents) ────────
    /**
     * Visite de requin « événement » : même plafond que le spawn ambiant
     * (max 3 requins dans le rayon de despawn de 64 blocs) — le métronome
     * ne peut jamais dépasser les caps de l'ambiant.
     */
    public static void sharkVisit(ServerPlayerEntity pl) {
        if (sharksNear(pl) < SHARK_CAP) spawnShark(pl.getServerWorld(), pl);
    }

    /** maelström commandé par le métronome raft ; ignoré si un événement de mer court déjà. */
    public static void raftMaelstrom(ServerPlayerEntity pl) {
        if (!EVENTS.isEmpty()) return;
        spawnMaelstrom(pl.getServer(), pl);
    }

    // ── déclenchement ─────────────────────────────────────────────────
    private static void spawnRogue(MinecraftServer srv, ServerPlayerEntity target) {
        ServerWorld world = target.getServerWorld();
        Event e = new Event();
        e.type = 0;
        e.world = world;
        double ang = world.random.nextDouble() * Math.PI * 2;
        e.dirX = Math.cos(ang); e.dirZ = Math.sin(ang);
        e.x = target.getX() - e.dirX * 42;      // part à 42 blocs, traverse le joueur
        e.z = target.getZ() - e.dirZ * 42;
        e.duration = 220;                        // ~11 s de course
        EVENTS.add(e);
        broadcast(srv, e);
        for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
            if (pl.squaredDistanceTo(target) < 96 * 96) {
                pl.sendMessage(Text.literal("§b🌊 §fUNE VAGUE SCÉLÉRATE APPROCHE !"), true);
            }
        }
        world.playSound(null, target.getBlockPos(), SoundEvents.ENTITY_ELDER_GUARDIAN_CURSE,
                SoundCategory.AMBIENT, 1f, 1.6f);
    }

    private static void spawnMaelstrom(MinecraftServer srv, ServerPlayerEntity target) {
        ServerWorld world = target.getServerWorld();
        Event e = new Event();
        e.type = 1;
        e.world = world;
        Vec3d look = target.getRotationVec(1f);
        e.x = target.getX() + look.x * 14;
        e.z = target.getZ() + look.z * 14;
        e.duration = 340;                        // ~17 s
        EVENTS.add(e);
        broadcast(srv, e);
        for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
            if (pl.getPos().squaredDistanceTo(e.x, pl.getY(), e.z) < 80 * 80) {
                pl.sendMessage(Text.literal("§3🌀 §fUN MAELSTRÖM SE CREUSE !"), true);
            }
        }
        world.playSound(null, target.getBlockPos(), SoundEvents.ENTITY_WARDEN_ROAR,
                SoundCategory.AMBIENT, 0.8f, 0.6f);
    }

    // ── TROMBE MARINE : colonne qui aspire, dérive lente, spawn au loin ──
    private static final double SPOUT_SPEED = 0.10;   // blocs/tick (dérive ~2 b/s)

    private static void spawnSpout(MinecraftServer srv, ServerPlayerEntity target, int dist) {
        ServerWorld world = target.getServerWorld();
        Event e = new Event();
        e.type = 2;
        e.world = world;
        double ang = world.random.nextDouble() * Math.PI * 2;
        e.x = target.getX() + Math.cos(ang) * dist;
        e.z = target.getZ() + Math.sin(ang) * dist;
        // BORDURE raft : 60-140 blocs tombe hors de la zone accessible d'un
        // monde-radeau (±25 au départ) — on rabat dedans en gardant 18 blocs
        // de recul. No-op sur l'océan partagé ; si inconciliable, on garde le
        // point lointain (trombe décorative, aspiration hors de portée).
        Vec3d in = gg.echelon.harbor.entity.DriftEntity.clampToReach(
                world, target.getX(), target.getZ(), e.x, e.z, 18);
        if (in != null) { e.x = in.x; e.z = in.z; }
        double drift = world.random.nextDouble() * Math.PI * 2;   // dérive SANS viser le joueur
        e.dirX = Math.cos(drift); e.dirZ = Math.sin(drift);
        e.duration = 2200 + world.random.nextInt(800);            // ~2 min
        EVENTS.add(e);
        broadcast(srv, e);
        for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
            if (pl.getServerWorld() != world) continue;
            if (pl.getPos().squaredDistanceTo(e.x, pl.getY(), e.z) < 200 * 200) {
                pl.sendMessage(Text.literal("§b🌪 §fUNE TROMBE MARINE SE FORME AU LOIN…"), false);
                world.playSound(null, pl.getBlockPos(), SoundEvents.ITEM_ELYTRA_FLYING,
                        SoundCategory.WEATHER, 0.7f, 0.45f);
            }
        }
    }

    private static void tickSpout(MinecraftServer srv, ServerWorld world, Event e) {
        double sx = e.x + e.dirX * e.age * SPOUT_SPEED;
        double sz = e.z + e.dirZ * e.age * SPOUT_SPEED;
        if (!world.isChunkLoaded(((int) sx) >> 4, ((int) sz) >> 4)) return;
        int top = world.getTopY(net.minecraft.world.Heightmap.Type.MOTION_BLOCKING, (int) sx, (int) sz);

        // rugissement périodique + alerte de proximité
        if (e.age % 50 == 0) {
            world.playSound(null, net.minecraft.util.math.BlockPos.ofFloored(sx, top, sz),
                    SoundEvents.ITEM_ELYTRA_FLYING, SoundCategory.WEATHER, 1.6f, 0.4f);
        }

        // ASPIRATION : tout ce qui flotte à moins de 14 blocs (progressif, pas abusé)
        var box = new net.minecraft.util.math.Box(sx - 14, top - 6, sz - 14, sx + 14, top + 22, sz + 14);
        for (Entity en : world.getOtherEntities(null, box, en2 -> !en2.isSpectator())) {
            double dx = sx - en.getX(), dz = sz - en.getZ();
            double d = Math.hypot(dx, dz);
            if (d > 14) continue;
            double pull = 0.055 * (1.0 - d / 14.0);               // doux au bord, fort au cœur
            double lift = d < 4 ? 0.16 : d < 8 ? 0.07 : 0.015;
            if (en instanceof ServerPlayerEntity p2 && p2.isSneaking()) { pull *= 0.45; lift *= 0.45; }
            en.addVelocity(dx / (d + 0.01) * pull, lift, dz / (d + 0.01) * pull);
            en.velocityModified = true;
            if (en instanceof ServerPlayerEntity p3 && e.age % 30 == 0 && d < 20) {
                p3.sendMessage(Text.literal("§b🌪 §fLA TROMBE T'ASPIRE — accroche-toi (sneak) !"), true);
            }
        }
    }

    private static void broadcast(MinecraftServer srv, Event e) {
        SeaEventPayload payload = new SeaEventPayload((byte) e.type, e.x, e.z,
                (float) e.dirX, (float) e.dirZ, e.duration);
        for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
            ServerPlayNetworking.send(pl, payload);
        }
    }

    // ── boucle ────────────────────────────────────────────────────────
    private static void tick(MinecraftServer srv) {
        ServerWorld world = srv.getOverworld();   // horloge de référence

        // événements auto : ~1 toutes les 2-3 min quand quelqu'un est en mer
        if (world.getTime() % 20 == 0 && EVENTS.isEmpty() && world.random.nextFloat() < 1f / 150f) {
            List<ServerPlayerEntity> inSea = new ArrayList<>();
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                if (pl.isTouchingWater() || (pl.hasVehicle() && pl.getVehicle().isTouchingWater())) {
                    inSea.add(pl);
                }
            }
            if (!inSea.isEmpty()) {
                ServerPlayerEntity t = inSea.get(world.random.nextInt(inSea.size()));
                float roll = world.random.nextFloat();
                if (roll < 0.40f) spawnRogue(srv, t);
                else if (roll < 0.75f) spawnMaelstrom(srv, t);
                else spawnSpout(srv, t, 90 + world.random.nextInt(50));   // TRÈS loin
            }
        }

        // DÉBRIS FLOTTANTS (boucle Raft) : spawn en amont du courant, dérive vers les joueurs
        if (world.getTime() % 45 == 0) {
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                ServerWorld pw = pl.getServerWorld();
                // seulement en mer (surface d'eau sous le joueur ou autour)
                var below = new net.minecraft.util.math.BlockPos(pl.getBlockPos().getX(),
                        pw.getTopY(net.minecraft.world.Heightmap.Type.MOTION_BLOCKING,
                                pl.getBlockPos().getX(), pl.getBlockPos().getZ()) - 1, pl.getBlockPos().getZ());
                if (!pw.getFluidState(below).isIn(net.minecraft.registry.tag.FluidTags.WATER)) continue;
                // PERF : tirage aléatoire (gratuit) AVANT le scan d'entités (cher) —
                // même densité de spawn, 25 % de scans en moins.
                // LABORATOIRE : la piste « génération de barils » multiplie le
                // rythme (probabilité de tirage) ET le plafond local de débris.
                float labMul = Lab.driftRateMul(pl.getUuid());
                if (pw.random.nextFloat() > Math.min(1f, 0.75f * labMul)) continue;
                // FUITE CORRIGÉE — c'était la principale source d'accumulation.
                // Le plafond comptait les débris dans 56 blocs, alors que DriftEntity
                // ne despawn QUE si aucun joueur n'est à 140 blocs (DriftEntity:96-99),
                // et que le spawn se faisait à 45-70 blocs + jusqu'à ±30 de dérive
                // latérale, soit jusqu'à ~76 blocs. Tout débris tombant entre 56 et
                // 140 blocs était donc INVISIBLE au plafond mais IMMUNISÉ au despawn :
                // il vivait ses 6000 ticks (5 min) pleins sans jamais bloquer un
                // nouveau spawn. Régime permanent = 0,33 spawn/s × 300 s ≈ 100 débris
                // au lieu des 9 voulus — d'où un lag qui démarre vers 50 s et empire
                // sans cesse pendant 5 minutes.
                // Le rayon de comptage colle maintenant au rayon de despawn : tout ce
                // qui est compté est exactement tout ce qui ne peut pas disparaître.
                int near = pw.getEntitiesByClass(gg.echelon.harbor.entity.DriftEntity.class,
                        pl.getBoundingBox().expand(140), e2 -> true).size();
                if (near >= Math.round(12 * labMul)) continue;
                Vec3d cur = gg.echelon.harbor.entity.DriftEntity.current(pw);
                // spawn resserré : les débris arrivent plus vite à portée de vue et
                // restent dans la zone comptée (avant : 45-70 blocs + ±30 latéral).
                Vec3d lateral = new Vec3d(-cur.z, 0, cur.x).multiply((pw.random.nextDouble() - 0.5) * 32);
                double x = pl.getX() - cur.x * (30 + pw.random.nextInt(20)) + lateral.x;
                double z = pl.getZ() - cur.z * (30 + pw.random.nextInt(20)) + lateral.z;
                // BORDURE : dans un monde-radeau, la zone accessible démarre à
                // ±25 blocs (Rafts.applyBorder, BORDER_BASE = 50) — ces 30-50
                // blocs en amont tombaient DEHORS, le débris était injouable.
                // On rabat le point à l'intérieur (no-op sur l'océan partagé).
                Vec3d in = gg.echelon.harbor.entity.DriftEntity.clampToReach(pw, pl.getX(), pl.getZ(), x, z, 12);
                if (in == null) continue;
                x = in.x; z = in.z;
                if (!pw.isChunkLoaded(((int) x) >> 4, ((int) z) >> 4)) continue;
                int top = pw.getTopY(net.minecraft.world.Heightmap.Type.MOTION_BLOCKING, (int) x, (int) z);
                var wp = new net.minecraft.util.math.BlockPos((int) x, top - 1, (int) z);
                if (!pw.getFluidState(wp).isIn(net.minecraft.registry.tag.FluidTags.WATER)) continue;
                var drift = gg.echelon.harbor.Harbor.DRIFT.create(pw);
                if (drift == null) continue;
                float roll = pw.random.nextFloat();
                // POIDS DE SPAWN — le BARIL (1) est l'objet emblématique : il
                // passe de 24,5 % à 38 %. La VARIANTE 0 (« caisse » rendue en
                // cube de planches de chêne, HarborClient:1236-1245) est
                // NEUTRALISÉE : poids 0, retirée du tirage. Son index reste
                // valide (loot(), libellés de balise, succès) — AUCUNE
                // renumérotation, les autres variantes gardent leur index.
                // 1 baril 38 | 3 bûche 16 | 2 algues 12 | 4 bouteille 8 |
                // 5 filet 8 | 6 poudre 5 | 7 carcasse 5 | 8 glacière 4 | 9 bouée 4
                drift.setVariant(roll < 0.38f ? 1 : roll < 0.54f ? 3 : roll < 0.66f ? 2
                        : roll < 0.74f ? 4 : roll < 0.82f ? 5 : roll < 0.87f ? 6
                        : roll < 0.92f ? 7 : roll < 0.96f ? 8 : 9);
                drift.refreshPositionAndAngles(x, top - 0.3, z, pw.random.nextFloat() * 360f, 0);
                pw.spawnEntity(drift);
            }
        }

        // monstres des fonds : SPAWN NATUREL DÉSACTIVÉ (déplacés ailleurs — donjons/events)
        if (false && world.getTime() % 100 == 0) {
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                ServerWorld pw2 = pl.getServerWorld();
                if (world.random.nextFloat() > 0.22f) continue;
                int monsters = pw2.getEntitiesByClass(net.minecraft.entity.mob.HostileEntity.class,
                        pl.getBoundingBox().expand(40),
                        e2 -> e2 instanceof gg.echelon.harbor.entity.SeaCreeperEntity
                                || e2 instanceof gg.echelon.harbor.entity.SeaArcherEntity
                                || e2 instanceof gg.echelon.harbor.entity.SeaEndermanEntity).size();
                if (monsters >= 4) continue;
                double a2 = pw2.random.nextDouble() * Math.PI * 2;
                double d2 = 16 + pw2.random.nextDouble() * 16;
                int mx = (int) (pl.getX() + Math.cos(a2) * d2), mz = (int) (pl.getZ() + Math.sin(a2) * d2);
                if (!pw2.isChunkLoaded(mx >> 4, mz >> 4)) continue;
                int top2 = pw2.getTopY(net.minecraft.world.Heightmap.Type.MOTION_BLOCKING, mx, mz);
                // descendre jusqu'au plancher marin
                int floor = top2;
                while (floor > pw2.getBottomY() + 1 && pw2.getFluidState(
                        new net.minecraft.util.math.BlockPos(mx, floor - 1, mz))
                        .isIn(net.minecraft.registry.tag.FluidTags.WATER)) {
                    floor--;
                }
                if (top2 - floor < 3) continue;   // besoin de vraie profondeur
                // les monstres restent dans la zone jouable proche surface,
                // pas collés au plancher (surface réelle par monde, pas getSeaLevel)
                floor = Math.max(floor, Rafts.seaSurfaceY(pw2) - 24);
                net.minecraft.entity.mob.HostileEntity mob = switch (pw2.random.nextInt(3)) {
                    case 0 -> gg.echelon.harbor.Harbor.SEA_CREEPER.create(pw2);
                    case 1 -> gg.echelon.harbor.Harbor.SEA_ARCHER.create(pw2);
                    default -> gg.echelon.harbor.Harbor.SEA_ENDERMAN.create(pw2);
                };
                if (mob == null) continue;
                mob.refreshPositionAndAngles(mx + 0.5, floor, mz + 0.5, pw2.random.nextFloat() * 360f, 0);
                mob.setPersistent();
                pw2.spawnEntity(mob);
            }
        }

        // mines marines : semées au large, loin des rafts posés
        if (world.getTime() % 200 == 0) {
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                ServerWorld pw2 = pl.getServerWorld();
                if (pw2.random.nextFloat() > 0.14f) continue;
                // rayon de comptage aligné sur le rayon de despawn de MineEntity
                // (120 blocs, MineEntity:75-76) : sinon les mines posées entre 64 et
                // 120 blocs ne comptaient pas mais ne disparaissaient pas non plus.
                int mines = pw2.getEntitiesByClass(gg.echelon.harbor.entity.MineEntity.class,
                        pl.getBoundingBox().expand(120), e2 -> true).size();
                if (mines >= 3) continue;
                double a2 = pw2.random.nextDouble() * Math.PI * 2;
                double d2 = 28 + pw2.random.nextDouble() * 30;
                double mx = pl.getX() + Math.cos(a2) * d2, mz = pl.getZ() + Math.sin(a2) * d2;
                if (!pw2.isChunkLoaded(((int) mx) >> 4, ((int) mz) >> 4)) continue;
                int top2 = pw2.getTopY(net.minecraft.world.Heightmap.Type.MOTION_BLOCKING, (int) mx, (int) mz);
                var below2 = new net.minecraft.util.math.BlockPos((int) mx, top2 - 2, (int) mz);
                if (!pw2.getFluidState(below2).isIn(net.minecraft.registry.tag.FluidTags.WATER)) continue;
                var mine = gg.echelon.harbor.Harbor.MINE.create(pw2);
                if (mine == null) continue;
                mine.refreshPositionAndAngles(mx, top2 - 0.6, mz, 0, 0);
                pw2.spawnEntity(mine);
            }
        }

        // requins ambiants : les joueurs qui traînent à l'eau attirent l'aileron
        if (world.getTime() % 40 == 0) {
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                boolean inSea = pl.isTouchingWater() || (pl.hasVehicle() && pl.getVehicle().isTouchingWater());
                // dans l'eau = très attirant, sinon présence ambiante autour du raft
                float chance = inSea ? 1f / 10f : 1f / 45f;
                if (world.random.nextFloat() > chance) continue;
                // rayon de comptage aligné sur le rayon de despawn de SharkEntity
                // (64 blocs, SharkEntity:107-108) : les requins entre 48 et 64 blocs
                // ne comptaient pas mais ne despawnaient pas. Et le comptage passe
                // par sharksNear() — TOUTES espèces — sinon la voie ambiante (la
                // plus fréquente) rouvrait le trou du « 3× trop de requins ».
                if (sharksNear(pl) < SHARK_CAP) spawnShark(pl.getServerWorld(), pl);
            }
        }

        for (Iterator<Event> it = EVENTS.iterator(); it.hasNext(); ) {
            Event e = it.next();
            e.age++;
            if (e.age >= e.duration) { it.remove(); continue; }
            ServerWorld ew = e.world != null ? e.world : world;
            if (e.type == 0) tickRogue(srv, ew, e);
            else if (e.type == 1) tickMaelstrom(srv, ew, e);
            else tickSpout(srv, ew, e);
        }
    }

    /**
     * Requins de TOUTES espèces autour du joueur, dans le rayon de despawn de
     * {@link gg.echelon.harbor.entity.SharkEntity} (64 blocs). Le requin
     * végétarien et le requin taureau comptent : sans ça les caps de ce fichier
     * ignoraient deux tiers de la population et le patron voyait des bancs de
     * requins malgré la règle « jamais plus de 3 au même endroit ».
     */
    public static final int SHARK_CAP = 3;

    private static int sharksNear(ServerPlayerEntity pl) {
        var box = pl.getBoundingBox().expand(64);
        ServerWorld w = pl.getServerWorld();
        return w.getEntitiesByClass(gg.echelon.harbor.entity.SharkEntity.class, box, e -> true).size()
                + w.getEntitiesByClass(gg.echelon.harbor.entity.HerbivoreSharkEntity.class, box, e -> true).size()
                + w.getEntitiesByClass(gg.echelon.harbor.entity.BullSharkEntity.class, box, e -> true).size();
    }

    private static void spawnShark(ServerWorld world, ServerPlayerEntity near) {
        double a = world.random.nextDouble() * Math.PI * 2;
        double d = 24 + world.random.nextDouble() * 10;
        double x = near.getX() + Math.cos(a) * d, z = near.getZ() + Math.sin(a) * d;
        if (!world.isChunkLoaded(((int) x) >> 4, ((int) z) >> 4)) return;
        int top = world.getTopY(net.minecraft.world.Heightmap.Type.MOTION_BLOCKING,
                (int) x, (int) z);
        var below = new net.minecraft.util.math.BlockPos((int) x, top - 3, (int) z);
        if (!world.getFluidState(below).isIn(net.minecraft.registry.tag.FluidTags.WATER)) return;
        var shark = gg.echelon.harbor.Harbor.SHARK.create(world);
        if (shark == null) return;
        shark.refreshPositionAndAngles(x, top - 2.2, z, world.random.nextFloat() * 360f, 0);
        world.spawnEntity(shark);
        near.sendMessage(Text.literal("§9🦈 Un aileron fend l'eau non loin…"), true);
        world.playSound(null, near.getBlockPos(), SoundEvents.AMBIENT_UNDERWATER_LOOP_ADDITIONS_RARE,
                SoundCategory.AMBIENT, 1f, 0.7f);
    }

    /** front de vague : position actuelle de la crête le long de sa direction. */
    private static void tickRogue(MinecraftServer srv, ServerWorld world, Event e) {
        double fx = e.x + e.dirX * e.age * WAVE_SPEED;
        double fz = e.z + e.dirZ * e.age * WAVE_SPEED;

        if (e.age % 3 == 0) {
            // embruns le long du front
            for (int i = -3; i <= 3; i++) {
                double px2 = fx - e.dirZ * i * 4, pz2 = fz + e.dirX * i * 4;
                if (!world.isChunkLoaded(((int) px2) >> 4, ((int) pz2) >> 4)) continue;
                int y = world.getTopY(net.minecraft.world.Heightmap.Type.MOTION_BLOCKING, (int) px2, (int) pz2);
                world.spawnParticles(ParticleTypes.SPLASH, px2, y + 0.6, pz2, 6, 1.6, 0.7, 1.6, 0.1);
            }
        }

        for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
            if (pl.getServerWorld() != world) continue;
            if (e.swept.contains(pl.getUuid())) continue;
            boolean onWater = pl.isTouchingWater() || (pl.hasVehicle() && pl.getVehicle().isTouchingWater());
            if (!onWater) continue;
            // distance signée au front, le long de la direction
            double d = (pl.getX() - fx) * e.dirX + (pl.getZ() - fz) * e.dirZ;
            if (Math.abs(d) < 2.6) {
                e.swept.add(pl.getUuid());
                Entity ride = pl.hasVehicle() ? pl.getVehicle() : pl;
                ride.addVelocity(e.dirX * 1.7, 0.95, e.dirZ * 1.7);
                ride.velocityModified = true;
                world.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_PLAYER_SPLASH,
                        SoundCategory.AMBIENT, 1f, 0.8f);
                pl.sendMessage(Text.literal("§b🌊 Balayé par la vague !"), true);
            }
        }
    }

    private static void tickMaelstrom(MinecraftServer srv, ServerWorld world, Event e) {
        if (e.age % 4 == 0 && world.isChunkLoaded(((int) e.x) >> 4, ((int) e.z) >> 4)) {
            int y = world.getTopY(net.minecraft.world.Heightmap.Type.MOTION_BLOCKING, (int) e.x, (int) e.z) - 1;
            double a = world.random.nextDouble() * Math.PI * 2;
            double r = 3 + world.random.nextDouble() * 8;
            world.spawnParticles(ParticleTypes.SPLASH, e.x + Math.cos(a) * r, y + 0.6, e.z + Math.sin(a) * r,
                    8, 0.5, 0.3, 0.5, 0.1);
            world.spawnParticles(ParticleTypes.BUBBLE_COLUMN_UP, e.x, y - 1.5, e.z, 10, 0.8, 1.2, 0.8, 0.05);
        }

        for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
            if (pl.getServerWorld() != world) continue;
            boolean onWater = pl.isTouchingWater() || (pl.hasVehicle() && pl.getVehicle().isTouchingWater());
            if (!onWater) continue;
            double dx = e.x - pl.getX(), dz = e.z - pl.getZ();
            double r = Math.hypot(dx, dz);
            if (r > 15) continue;
            Entity ride = pl.hasVehicle() ? pl.getVehicle() : pl;
            double pull = 0.085 * (1 - r / 15);
            // aspiration en spirale : vers le centre + tangente
            double tx = -dz / (r + 0.01), tz = dx / (r + 0.01);
            ride.addVelocity(dx / (r + 0.01) * pull + tx * pull * 0.8, 0,
                    dz / (r + 0.01) * pull + tz * pull * 0.8);
            if (r < 2.8) ride.addVelocity(0, -0.10, 0);   // le cœur t'avale
            ride.velocityModified = true;
        }
    }
}
