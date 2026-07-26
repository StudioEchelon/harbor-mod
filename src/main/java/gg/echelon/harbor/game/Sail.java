package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.entity.RaftEntity;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static net.minecraft.server.command.CommandManager.literal;

/**
 * /voile (ou gouvernail) : le raft ENTIER devient une entité qui DÉRIVE
 * lentement au gré du vent (~1 b/s, cap cardinal — un radeau ne va pas où on
 * veut). Pont virtuel : on marche dessus, on pose/casse des blocs en mer.
 * /voile à nouveau (ou obstacle) = ancre : tous les blocs se reposent
 * proprement, coffres intacts.
 */
public final class Sail {

    /** plafond partagé — source unique : {@link Rafts#MAX_RAFT_BLOCKS}. */
    private static final int MAX_BLOCKS = Rafts.MAX_RAFT_BLOCKS;

    private Sail() {}

    public static void init() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("voile").executes(ctx -> {
                    ServerPlayerEntity pl = ctx.getSource().getPlayer();
                    if (pl != null) setSail(pl);
                    return 1;
                })));
        // file d'étalement : un radeau de plusieurs milliers de blocs ne se
        // pose/démolit plus en un seul tick (pic de lag serveur) mais par
        // paquets de Rafts.BLOCKS_PER_TICK.
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK
                .register(srv -> Perf.time("raft-ops", Sail::tickOps));
    }

    // ── ÉTALEMENT DES GROSSES OPÉRATIONS DE BLOCS ────────────────────
    // même pattern que SeaFloorRelief / OceanStructures : une file + un
    // budget par tick, jamais de boucle monolithique sur 4000 blocs.

    private static final class Op {
        ServerWorld world;
        List<BlockPos> pos;                 // positions ABSOLUES, dans l'ordre de traitement
        List<BlockState> states;            // null pour une démolition
        Map<BlockPos, NbtCompound> nbt;     // clé = position absolue ; null si aucun BE
        int cursor;
        Runnable onDone;
    }

    private static final ArrayDeque<Op> OPS = new ArrayDeque<>();

    /** une opération de blocs est-elle encore en cours ? (garde anti-double) */
    public static boolean busy() { return !OPS.isEmpty(); }

    /** démolition étalée : retire proprement les blocs (BE d'abord, eau autour conservée). */
    public static void enqueueDemolish(ServerWorld world, List<BlockPos> absOrdered, Runnable onDone) {
        Op op = new Op();
        op.world = world; op.pos = absOrdered; op.states = null; op.nbt = null; op.onDone = onDone;
        OPS.add(op);
    }

    /** pose étalée : repose les blocs + restaure les BlockEntities depuis leur NBT. */
    public static void enqueuePlace(ServerWorld world, List<BlockPos> absOrdered,
                                    List<BlockState> states, Map<BlockPos, NbtCompound> nbt,
                                    Runnable onDone) {
        Op op = new Op();
        op.world = world; op.pos = absOrdered; op.states = states; op.nbt = nbt; op.onDone = onDone;
        OPS.add(op);
    }

    private static void tickOps() {
        int budget = Rafts.BLOCKS_PER_TICK;
        while (budget > 0 && !OPS.isEmpty()) {
            Op op = OPS.peek();
            while (budget > 0 && op.cursor < op.pos.size()) {
                BlockPos p = op.pos.get(op.cursor++);
                budget--;
                // chunk déchargé entre-temps : on saute, sinon on force un
                // chargement synchrone au pire moment
                if (!op.world.isChunkLoaded(p.getX() >> 4, p.getZ() >> 4)) continue;
                if (op.states == null) {
                    // retirer le BE AVANT le remplacement : sinon onStateReplaced
                    // éparpille le contenu (coffres) au moment de la démolition
                    op.world.removeBlockEntity(p);
                    boolean nearWater = op.world.getFluidState(p.north()).isIn(FluidTags.WATER)
                            || op.world.getFluidState(p.south()).isIn(FluidTags.WATER)
                            || op.world.getFluidState(p.east()).isIn(FluidTags.WATER)
                            || op.world.getFluidState(p.west()).isIn(FluidTags.WATER);
                    op.world.setBlockState(p, nearWater
                            ? Blocks.WATER.getDefaultState() : Blocks.AIR.getDefaultState(), 2 | 16);
                } else {
                    BlockState st = op.states.get(op.cursor - 1);
                    if (op.world.getBlockState(p).isSolidBlock(op.world, p)) continue;   // terrain : on n'écrase pas
                    op.world.setBlockState(p, st, 2 | 16);
                    NbtCompound tag = op.nbt == null ? null : op.nbt.get(p);
                    if (tag != null) {
                        var nbe = net.minecraft.block.entity.BlockEntity.createFromNbt(
                                p, st, tag, op.world.getRegistryManager());
                        if (nbe != null) op.world.addBlockEntity(nbe);
                    }
                }
            }
            if (op.cursor >= op.pos.size()) {
                OPS.poll();
                if (op.onDone != null) op.onDone.run();
            }
        }
    }

    public static void setSail(ServerPlayerEntity pl) {
        ServerWorld world = pl.getServerWorld();

        // un raft navigue à proximité ? → jeter l'ancre
        var rafts = world.getEntitiesByClass(RaftEntity.class, pl.getBoundingBox().expand(40), e -> true);
        if (!rafts.isEmpty()) {
            RaftEntity nearest = rafts.get(0);
            for (RaftEntity r : rafts) {
                if (r.squaredDistanceTo(pl) < nearest.squaredDistanceTo(pl)) nearest = r;
            }
            pl.sendMessage(Text.literal("§b⚓ Ancre jetée."), true);
            nearest.anchor(pl.hasVehicle() ? pl : null);
            return;
        }

        BlockPos anchor = pl.getBlockPos().down();
        if (world.getBlockState(anchor).isAir()) anchor = anchor.down();
        if (world.getBlockState(anchor).isAir()) {
            pl.sendMessage(Text.literal("§cMonte sur ton raft d'abord."), false);
            return;
        }

        if (busy()) {
            pl.sendMessage(Text.literal("§eUne manœuvre est déjà en cours — patiente une seconde."), true);
            return;
        }

        // flood-fill de la structure (sans l'eau ni le fond). On compte
        // jusqu'à COUNT_CEILING pour pouvoir annoncer la taille RÉELLE en cas
        // de dépassement, au lieu d'un « trop grand » aveugle.
        Set<BlockPos> found = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        queue.add(anchor);
        found.add(anchor);
        int minY = anchor.getY() - 4;
        while (!queue.isEmpty() && found.size() <= Rafts.COUNT_CEILING) {
            BlockPos p = queue.poll();
            for (Direction d : Direction.values()) {
                BlockPos n = p.offset(d);
                if (n.getY() < minY || found.contains(n)) continue;
                BlockState st = world.getBlockState(n);
                if (st.isAir()) continue;
                if (!world.getFluidState(n).isEmpty()) {
                    // l'eau POSÉE SUR le raft (bassin d'arrosage) voyage avec
                    boolean source = world.getFluidState(n).isStill();
                    var below = world.getBlockState(n.down());
                    boolean onRaft = !below.isAir() && world.getFluidState(n.down()).isEmpty();
                    if (!(source && onRaft)) continue;
                }
                found.add(n);
                queue.add(n);
            }
        }
        if (found.size() > MAX_BLOCKS) {
            boolean capped = found.size() > Rafts.COUNT_CEILING;
            pl.sendMessage(Text.literal("§cTon radeau fait §e"
                    + (capped ? "plus de " + Rafts.COUNT_CEILING : String.valueOf(found.size()))
                    + "§c blocs, maximum §e" + MAX_BLOCKS + "§c"
                    + (capped ? "§c. Il touche peut-être une île — décolle-le de la terre."
                               : " — retire §e" + (found.size() - MAX_BLOCKS) + "§c blocs pour naviguer.")), false);
            return;
        }

        // capture : états + NBT COMPLET des BlockEntities (pattern BlockSail.moveRaft —
        // l'ancien transfert "Inventory only" perdait les données custom : planteurs, etc.)
        List<BlockPos> relList = new ArrayList<>();
        List<BlockState> states = new ArrayList<>();
        Map<BlockPos, NbtCompound> beNbt = new HashMap<>();
        List<BlockPos> absList = new ArrayList<>(found);
        // ORDRE DÉTERMINISTE : porteurs d'abord dans la liste → démolition en
        // ordre inverse (fragiles d'abord), rien ne saute pendant la capture
        absList.sort(java.util.Comparator.comparingInt(p -> world.getBlockState(p).isSolid() ? 0 : 1));
        for (BlockPos p : absList) {
            relList.add(p.subtract(anchor));
            states.add(world.getBlockState(p));
            var be = world.getBlockEntity(p);
            if (be != null) {
                beNbt.put(p.subtract(anchor), be.createNbtWithIdentifyingData(world.getRegistryManager()));
            }
        }
        // DÉMOLITION ÉTALÉE (fragiles d'abord, cf. tri ci-dessus) : sur un
        // radeau de plusieurs milliers de blocs, un seul tick monolithique
        // ferait un pic de 100-200 ms. La file vide ~512 blocs/tick.
        List<BlockPos> reverse = new ArrayList<>(absList);
        java.util.Collections.reverse(reverse);
        enqueueDemolish(world, reverse, null);

        RaftEntity raft = Harbor.RAFT.create(world);
        if (raft == null) return;
        // POSE PILE SUR L'EAU : calé direct sur la surface de houle réelle (la
        // même que la nappe visuelle) — pas de saut ni de raft qui plane.
        int surfY = world.getTopY(net.minecraft.world.Heightmap.Type.MOTION_BLOCKING,
                anchor.getX(), anchor.getZ());
        double waterY = surfY - 0.05
                + gg.echelon.harbor.game.Waves.height(world, anchor.getX() + 0.5, anchor.getZ() + 0.5);
        raft.refreshPositionAndAngles(anchor.getX() + 0.5,
                Math.max(anchor.getY(), waterY), anchor.getZ() + 0.5, pl.getYaw(), 0);
        raft.setup(relList, states, beNbt, Math.round(pl.getYaw() / 90f) * 90f);
        raft.owner = pl.getUuid();
        world.spawnEntity(raft);

        world.playSound(null, anchor, SoundEvents.ITEM_ELYTRA_FLYING, SoundCategory.PLAYERS, 0.35f, 1.4f);
        pl.sendMessage(Text.literal("§b⛵ LARGUE LES AMARRES ! §7Le raft dérive au gré du vent — "
                + "marche dessus, construis, et /voile pour jeter l'ancre."), false);
    }
}
