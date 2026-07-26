package gg.echelon.harbor.game;

import gg.echelon.harbor.entity.DriftEntity;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.ItemStack;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Heightmap;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * VOYAGE FANTÔME (l'astuce Valkyrien Skies, version solo-dev) : les blocs du
 * raft ne bougent JAMAIS pendant la traversée → coffres, craft, construction,
 * tout est 100 % vanilla et parfaitement smooth. Une position virtuelle
 * traverse l'océan dans le vent ; l'illusion du mouvement vient du monde :
 * débris qui défilent à contre-sens, sillage, compteur de distance. À
 * l'arrivée ("TERRE EN VUE"), le raft se matérialise près de l'île en un
 * seul déplacement, masqué par l'accostage.
 */
public final class BlockSail {

    private static final class Voyage {
        UUID owner;
        ServerWorld world;
        BlockPos anchor;        // position réelle des blocs (fixe pendant le voyage)
        Vec3d virtual;          // position virtuelle qui traverse l'océan
        double traveled;
        double nextIsland;      // distance à laquelle la prochaine île émerge
        int hudCooldown;
    }

    /** plafond partagé — source unique : {@link Rafts#MAX_RAFT_BLOCKS}. */
    private static final int MAX_BLOCKS = Rafts.MAX_RAFT_BLOCKS;
    private static final double SPEED = 0.16;   // blocs/tick virtuels (3,2 b/s)
    private static final Map<UUID, Voyage> ACTIVE = new HashMap<>();

    private BlockSail() {}

    public static void init() {
        ServerTickEvents.END_SERVER_TICK.register(srv -> Perf.time("voile", () -> tick(srv)));
    }

    public static BlockPos position(UUID owner) {
        Voyage v = ACTIVE.get(owner);
        return v != null ? v.anchor : null;
    }

    /** flux relatif pour les débris : ils défilent à contre-sens d'un raft en voyage. */
    public static Vec3d relativeFlow(ServerWorld world, Vec3d pos) {
        for (Voyage v : ACTIVE.values()) {
            if (v.world == world && pos.squaredDistanceTo(Vec3d.ofCenter(v.anchor)) < 90 * 90) {
                Vec3d wind = DriftEntity.current(world);
                return wind.multiply(-SPEED * 0.85);
            }
        }
        return Vec3d.ZERO;
    }

    /** un voyage est-il en cours près de ce joueur ? (spawner de débris) */
    public static BlockPos sailingNear(ServerPlayerEntity pl) {
        for (Voyage v : ACTIVE.values()) {
            if (v.world == pl.getServerWorld()
                    && pl.squaredDistanceTo(Vec3d.ofCenter(v.anchor)) < 80 * 80) {
                return v.anchor;
            }
        }
        return null;
    }

    /** /voile ou gouvernail : larguer les amarres / jeter l'ancre. */
    public static void toggle(ServerPlayerEntity pl) {
        Voyage v = ACTIVE.remove(pl.getUuid());
        if (v != null) {
            Rafts.setHome(v.owner, v.anchor.up());
            pl.sendMessage(Text.literal("§b⚓ Ancre jetée — voyage de "
                    + (int) v.traveled + " m."), false);
            v.world.playSound(null, v.anchor, SoundEvents.BLOCK_ANVIL_LAND, SoundCategory.BLOCKS, 0.4f, 1.6f);
            return;
        }
        BlockPos anchor = pl.getBlockPos().down();
        if (pl.getServerWorld().getBlockState(anchor).isAir()) anchor = anchor.down();
        Set<BlockPos> test = floodFill(pl.getServerWorld(), anchor, Rafts.COUNT_CEILING);
        if (test.isEmpty()) {
            pl.sendMessage(Text.literal("§cMonte sur ton raft d'abord."), false);
            return;
        }
        if (test.size() > MAX_BLOCKS) {
            pl.sendMessage(Text.literal("§cTon radeau fait §e" + test.size()
                    + "§c blocs, maximum §e" + MAX_BLOCKS + "§c — retire §e"
                    + (test.size() - MAX_BLOCKS) + "§c blocs pour naviguer."), false);
            return;
        }
        Voyage nv = new Voyage();
        nv.owner = pl.getUuid();
        nv.world = pl.getServerWorld();
        nv.anchor = anchor;
        nv.virtual = Vec3d.ofCenter(anchor);
        nv.nextIsland = 180 + pl.getServerWorld().random.nextInt(280);
        ACTIVE.put(pl.getUuid(), nv);
        pl.getServerWorld().playSound(null, anchor, SoundEvents.ITEM_ELYTRA_FLYING,
                SoundCategory.PLAYERS, 0.4f, 1.3f);
        pl.sendMessage(Text.literal("§b⛵ LARGUE LES AMARRES ! §7Le vent te porte. "
                + "Vis ta vie à bord — /voile pour jeter l'ancre."), false);
    }

    // ── boucle ────────────────────────────────────────────────────────
    private static void tick(MinecraftServer srv) {
        if (ACTIVE.isEmpty()) return;
        List<UUID> done = new ArrayList<>();
        for (Voyage v : ACTIVE.values()) {
            Vec3d wind = DriftEntity.current(v.world);
            // Vent arrière (enchant Émeraude) + palier de COQUE (Phase 3) : le
            // raft accélère si le pilote le porte et selon le niveau de coque.
            ServerPlayerEntity pilot = srv.getPlayerManager().getPlayer(v.owner);
            double speed = SPEED * EmeraldEnchants.tailwindFactor(pilot) * HullTiers.sailFactor(v.owner);
            v.virtual = v.virtual.add(wind.multiply(speed));
            v.traveled += speed;

            // LE RAFT AVANCE POUR DE VRAI : pas-à-pas d'1 bloc dès que la
            // position virtuelle a pris un bloc d'avance (≈ 3 blocs/s, fluide).
            // moveRaft est fiable (NBT complet, tri porteurs→fragiles, bassins).
            int mdx = (int) Math.floor(v.virtual.x) - v.anchor.getX();
            int mdz = (int) Math.floor(v.virtual.z) - v.anchor.getZ();
            if (mdx != 0 || mdz != 0) {
                int sx = Integer.signum(mdx), sz = Integer.signum(mdz);
                BlockPos next = v.anchor.add(sx, 0, sz);
                // terre droit devant → ancre automatique (on n'écrase pas une île)
                BlockPos probe = next.add(sx * 14, 0, sz * 14);
                boolean landAhead = v.world.isChunkLoaded(probe.getX() >> 4, probe.getZ() >> 4)
                        && v.world.getTopY(net.minecraft.world.Heightmap.Type.MOTION_BLOCKING,
                                probe.getX(), probe.getZ()) > v.anchor.getY() + 2;
                if (landAhead) {
                    ServerPlayerEntity pl = srv.getPlayerManager().getPlayer(v.owner);
                    if (pl != null) pl.sendMessage(Text.literal("§6⚓ TERRE DROIT DEVANT — ancre jetée !"), false);
                    Rafts.setHome(v.owner, v.anchor.up());
                    done.add(v.owner);
                } else if (v.world.isChunkLoaded(next.getX() >> 4, next.getZ() >> 4)) {
                    moveRaft(v.world, v.anchor, next);
                    v.anchor = next;
                    v.virtual = new Vec3d(v.virtual.x, v.anchor.getY() + 0.5, v.virtual.z);
                }
            }

            // sillage autour du raft réel (vend le mouvement)
            if (v.world.getTime() % 5 == 0) {
                double a = v.world.random.nextDouble() * Math.PI * 2;
                v.world.spawnParticles(ParticleTypes.SPLASH,
                        v.anchor.getX() + 0.5 + Math.cos(a) * 4.5, v.anchor.getY() + 0.7,
                        v.anchor.getZ() + 0.5 + Math.sin(a) * 4.5, 4, 0.6, 0.1, 0.6, 0.05);
            }
            if (v.world.getTime() % 90 == 0) {
                v.world.playSound(null, v.anchor, SoundEvents.ITEM_ELYTRA_FLYING,
                        SoundCategory.AMBIENT, 0.25f, 1.6f);
            }

            // HUD : distance + région traversée
            if (--v.hudCooldown <= 0) {
                v.hudCooldown = 60;
                ServerPlayerEntity pl = srv.getPlayerManager().getPlayer(v.owner);
                if (pl != null && pl.getServerWorld() == v.world) {
                    String region = SeaRegions.name(v.virtual.x, v.virtual.z);
                    pl.sendMessage(Text.literal("§b⛵ " + region + " §7— " + (int) v.traveled + " m parcourus"), true);
                }
            }

            // TERRE EN VUE : l'île ÉMERGE de la mer devant le raft
            if (v.traveled >= v.nextIsland) {
                BlockPos spot = null;
                for (int back = 0; back < 4 && spot == null; back++) {
                    Vec3d cand = Vec3d.ofCenter(v.anchor)
                            .add(wind.multiply(46 - back * 4))
                            .add(-wind.z * (v.world.random.nextDouble() - 0.5) * 24,
                                 0, wind.x * (v.world.random.nextDouble() - 0.5) * 24);
                    BlockPos cp = BlockPos.ofFloored(cand.x, v.anchor.getY(), cand.z);
                    if (areaIsWater(v.world, cp)) spot = cp;
                }
                if (spot != null) {
                    Islands.emergeAt(v.world, spot);
                    for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                        if (pl.getServerWorld() == v.world
                                && pl.squaredDistanceTo(Vec3d.ofCenter(v.anchor)) < 80 * 80) {
                            pl.sendMessage(Text.literal("§6⚓ TERRE EN VUE — une île émerge des brumes !"), false);
                        }
                    }
                    Rafts.setHome(v.owner, v.anchor.up());
                    done.add(v.owner);   // fin du voyage : à toi la plage
                } else {
                    v.nextIsland += 120;   // pas de place — on continue
                }
            }
        }
        for (UUID id : done) ACTIVE.remove(id);
    }

    /** accostage : matérialise le raft près de la terre trouvée, joueurs à bord. */
    private static void arrive(MinecraftServer srv, Voyage v) {
        ServerWorld world = v.world;
        Vec3d wind = DriftEntity.current(world);
        // on se pose 16 blocs avant la terre, sur de l'eau libre
        Vec3d spot = v.virtual.subtract(wind.multiply(16));
        BlockPos target = null;
        for (int back = 0; back < 5; back++) {
            BlockPos cand = BlockPos.ofFloored(spot.x - wind.x * back * 8, v.anchor.getY(), spot.z - wind.z * back * 8);
            if (areaIsWater(world, cand)) { target = cand; break; }
        }
        if (target == null) return;   // pas de place — le voyage continue au prochain tick

        moveRaft(world, v.anchor, target);
        Rafts.setHome(v.owner, target.up());

        for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
            if (pl.squaredDistanceTo(Vec3d.ofCenter(target)) < 64 * 64
                    || pl.getUuid().equals(v.owner)) {
                pl.sendMessage(Text.literal("§6⚓ TERRE EN VUE — accostage !"), false);
            }
        }
        world.playSound(null, target, SoundEvents.BLOCK_END_PORTAL_SPAWN, SoundCategory.AMBIENT, 0.5f, 1.7f);
        world.playSound(null, target, SoundEvents.ENTITY_PLAYER_SPLASH, SoundCategory.AMBIENT, 1f, 0.8f);
        world.spawnParticles(ParticleTypes.SPLASH, target.getX() + 0.5, target.getY() + 1, target.getZ() + 0.5,
                140, 5, 1, 5, 0.15);
    }

    /** vérifie ~9×9 d'eau libre autour du candidat. */
    private static boolean areaIsWater(ServerWorld world, BlockPos c) {
        for (int dx = -5; dx <= 5; dx += 2) {
            for (int dz = -5; dz <= 5; dz += 2) {
                if (!world.isChunkLoaded((c.getX() + dx) >> 4, (c.getZ() + dz) >> 4)) return false;
                int top = world.getTopY(Heightmap.Type.MOTION_BLOCKING, c.getX() + dx, c.getZ() + dz);
                BlockPos p = new BlockPos(c.getX() + dx, top - 1, c.getZ() + dz);
                if (!world.getFluidState(p).isIn(FluidTags.WATER)) return false;
            }
        }
        return true;
    }

    /** déplace la structure entière (un seul saut) avec joueurs et coffres. */
    private static void moveRaft(ServerWorld world, BlockPos from, BlockPos to) {
        Set<BlockPos> set = floodFill(world, from);
        if (set.isEmpty()) return;
        int dx = to.getX() - from.getX(), dy = to.getY() - from.getY(), dz = to.getZ() - from.getZ();

        List<BlockPos> posList = new ArrayList<>(set);
        Map<BlockPos, BlockState> states = new HashMap<>();
        // NBT COMPLET de chaque BlockEntity (coffres, planteurs de mer, tout) —
        // l'ancien transfert "Inventory only" perdait les données custom
        Map<BlockPos, net.minecraft.nbt.NbtCompound> bes = new HashMap<>();
        for (BlockPos p : posList) {
            states.put(p, world.getBlockState(p));
            var be = world.getBlockEntity(p);
            if (be != null) {
                bes.put(p, be.createNbtWithIdentifyingData(world.getRegistryManager()));
            }
        }

        // ORDRE DÉTERMINISTE : blocs porteurs d'abord, blocs fragiles (cultures,
        // torches…) en DERNIER à la pose — sinon la graine posée avant sa terre
        // labourée saute. Démolition en ordre inverse (fragiles d'abord).
        posList.sort(java.util.Comparator.comparingInt(p ->
                states.get(p).isSolid() ? 0 : 1));

        // passagers avant démolition
        List<ServerPlayerEntity> riders = new ArrayList<>();
        for (ServerPlayerEntity pl : world.getPlayers()) {
            BlockPos under = BlockPos.ofFloored(pl.getX(), pl.getY() - 0.4, pl.getZ());
            if (set.contains(under) || set.contains(under.down())) riders.add(pl);
        }

        List<BlockPos> reverse = new ArrayList<>(posList);
        java.util.Collections.reverse(reverse);
        for (BlockPos p : reverse) {
            // retirer le BE AVANT le remplacement : sinon onStateReplaced
            // éparpille le contenu (coffres) au moment de la démolition
            world.removeBlockEntity(p);
            boolean nearWater = world.getFluidState(p.north()).isIn(FluidTags.WATER)
                    || world.getFluidState(p.south()).isIn(FluidTags.WATER)
                    || world.getFluidState(p.east()).isIn(FluidTags.WATER)
                    || world.getFluidState(p.west()).isIn(FluidTags.WATER);
            world.setBlockState(p, nearWater ? Blocks.WATER.getDefaultState() : Blocks.AIR.getDefaultState(), 2 | 16);
        }
        for (BlockPos p : posList) {
            BlockPos np = p.add(dx, dy, dz);
            world.setBlockState(np, states.get(p), 2 | 16);
            var nbt = bes.get(p);
            if (nbt != null) {
                var nbe = net.minecraft.block.entity.BlockEntity.createFromNbt(
                        np, states.get(p), nbt, world.getRegistryManager());
                if (nbe != null) world.addBlockEntity(nbe);
            }
        }
        // vérification : tout est-il bien arrivé ? (diagnostic voile/cultures)
        int lost = 0;
        for (BlockPos p : posList) {
            BlockPos np = p.add(dx, dy, dz);
            if (!world.getBlockState(np).equals(states.get(p))) {
                lost++;
                gg.echelon.harbor.Harbor.LOGGER.warn("voile: bloc perdu à l'arrivée {} → {}",
                        states.get(p), np.toShortString());
            }
        }
        if (lost > 0) gg.echelon.harbor.Harbor.LOGGER.warn("voile: {} bloc(s) perdus sur {}", lost, posList.size());
        for (ServerPlayerEntity pl : riders) {
            pl.teleport(world, pl.getX() + dx, pl.getY() + dy, pl.getZ() + dz, pl.getYaw(), pl.getPitch());
        }
    }

    /** structure du raft depuis un bloc d'ancrage (partagé avec l'aperçu 3D /raft). */
    public static Set<BlockPos> floodFill(ServerWorld world, BlockPos anchor) {
        return floodFill(world, anchor, MAX_BLOCKS);
    }

    /**
     * variante avec plafond explicite : passer {@link Rafts#COUNT_CEILING}
     * quand on veut connaître la taille RÉELLE (pour dire au joueur de combien
     * il dépasse) plutôt que de s'arrêter net à la limite.
     */
    public static Set<BlockPos> floodFill(ServerWorld world, BlockPos anchor, int cap) {
        Set<BlockPos> found = new HashSet<>();
        if (world.getBlockState(anchor).isAir()) return found;
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        queue.add(anchor);
        found.add(anchor);
        int minY = anchor.getY() - 4;
        while (!queue.isEmpty() && found.size() <= cap) {
            BlockPos p = queue.poll();
            for (net.minecraft.util.math.Direction d : net.minecraft.util.math.Direction.values()) {
                BlockPos n = p.offset(d);
                if (n.getY() < minY || found.contains(n)) continue;
                BlockState st = world.getBlockState(n);
                if (st.isAir()) continue;
                if (!world.getFluidState(n).isEmpty()) {
                    // l'eau POSÉE SUR le raft (bassin d'arrosage des cultures)
                    // voyage avec — sinon la ferme sèche et les graines sautent.
                    boolean source = world.getFluidState(n).isStill();
                    var below = world.getBlockState(n.down());
                    boolean onRaft = !below.isAir() && world.getFluidState(n.down()).isEmpty();
                    if (!(source && onRaft)) continue;
                }
                found.add(n);
                queue.add(n);
            }
        }
        return found;
    }
}
