package gg.echelon.harbor.game;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.game.perms.PermNodes;
import gg.echelon.harbor.game.perms.Perms;
import gg.echelon.harbor.item.BuildWandItem;
import gg.echelon.harbor.network.BuildActionPayload;
import gg.echelon.harbor.network.BuildUiPayload;
import gg.echelon.harbor.network.SelectionPayload;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.item.Item;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

/**
 * OUTIL DE BUILD STAFF — un WorldEdit natif Fabric, ASYNC et piloté par un seul
 * item ({@link BuildWandItem} : la « baguette de build »).
 *
 * <p>Réimplémentation ORIGINALE des concepts (aucun code copié de WorldEdit /
 * FastAsyncWorldEdit, qui sont GPL/Bukkit) : sélection cuboïde pos1↔pos2, files
 * d'opérations étalées sur plusieurs ticks (zéro pic de lag), historique undo/
 * redo par joueur, presse-papier, pinceaux (sphère/cylindre/lissage), masque et
 * motif (pattern) pondéré.</p>
 *
 * <p>SÉCURITÉ : tout est réservé au staff ({@link PermNodes#BUILD_USE}), le
 * serveur RE-VÉRIFIE toujours la permission avant d'exécuter, et chaque
 * opération est bornée par {@link #MAX_VOLUME} blocs pour ne pas exploser la
 * RAM.</p>
 *
 * <p>Reporté « future » : expressions math ({@code //gen}), schematics disque,
 * rotation/miroir du presse-papier.</p>
 */
public final class BuildTool {

    /** l'item baguette de build (hub de l'outil). Enregistré dans {@link #init()}. */
    public static Item WAND;

    /** plafond de blocs par opération : au-delà, on refuse (protection RAM/lag). */
    public static final int MAX_VOLUME = 500_000;
    /** rayon maximum d'un pinceau. */
    public static final int MAX_RADIUS = 20;
    /** budget de pose par tick de la file de build (staff, on peut aller vite). */
    private static final int BUILD_BUDGET = 4096;
    /** profondeur maximale de l'historique undo par joueur. */
    private static final int MAX_HISTORY = 25;

    // ── codes d'opération de la GUI (BuildActionPayload.op) ─────────────
    public static final byte OP_SET = 1, OP_WALLS = 2, OP_OUTLINE = 3, OP_FILL = 4,
            OP_COPY = 5, OP_PASTE = 6, OP_UNDO = 7, OP_REDO = 8,
            OP_SET_BLOCK = 9, OP_SET_BRUSH = 10, OP_SET_RADIUS = 11,
            OP_SET_MASK = 12, OP_SET_PATTERN = 13, OP_FLY = 14, OP_REFRESH = 15;

    private BuildTool() {}

    private static Identifier id(String p) { return Identifier.of(Harbor.MOD_ID, p); }

    // ══════════════════════════════════════════════════════════════════
    // ÉTAT PAR JOUEUR
    // ══════════════════════════════════════════════════════════════════

    /** un bloc capturé (état + NBT du BlockEntity si présent) pour undo/copie. */
    public record Snap(BlockPos pos, BlockState state, NbtCompound nbt) {}

    /** presse-papier : blocs RELATIFS à l'origine de copie. */
    public record Clip(List<Snap> blocks) {}

    /** session de build d'un joueur : sélection, réglages, historique. */
    public static final class Session {
        BlockPos pos1, pos2;
        Block currentBlock = Blocks.STONE;
        int brush = 0;                 // 0 aucun, 1 sphère, 2 cylindre, 3 lissage
        int radius = 3;
        int mask = 0;                  // 0 aucun, 1 air seulement, 2 non-air seulement
        Pattern pattern = null;        // null = utilise currentBlock
        Clip clipboard;
        final Deque<List<Snap>> undo = new ArrayDeque<>();
        final Deque<List<Snap>> redo = new ArrayDeque<>();
    }

    private static final Map<UUID, Session> SESSIONS = new HashMap<>();

    /**
     * FUITE MÉMOIRE (corrigée) : {@code SESSIONS} n'était jamais purgé. Chaque
     * session retient jusqu'à {@link #MAX_HISTORY} opérations d'undo ET de redo,
     * plafonnées en NOMBRE d'opérations mais pas en VOLUME : une seule opération
     * peut porter {@link #MAX_VOLUME} {@code Snap}, chacun avec un
     * {@code NbtCompound} (coffres, shulkers). Plusieurs centaines de Mo par
     * membre du staff, retenus pour toute la vie du serveur.
     */
    private static void forget(UUID id) { SESSIONS.remove(id); }

    /** budget global de blocs retenus par l'historique d'une session. */
    private static final int UNDO_BLOCK_BUDGET = 200_000;

    public static Session session(ServerPlayerEntity pl) {
        return SESSIONS.computeIfAbsent(pl.getUuid(), u -> new Session());
    }

    /** un pinceau est-il actif pour ce joueur ? (appelé par la baguette). */
    public static boolean hasBrush(ServerPlayerEntity pl) {
        return session(pl).brush != 0;
    }

    // ══════════════════════════════════════════════════════════════════
    // MOTIF (PATTERN) PONDÉRÉ
    // ══════════════════════════════════════════════════════════════════

    /** motif pondéré : liste de blocs avec un poids, tirage aléatoire par bloc. */
    public static final class Pattern {
        private final List<BlockState> states = new ArrayList<>();
        private final List<Integer> weights = new ArrayList<>();
        private int total;
        private final String raw;

        private Pattern(String raw) { this.raw = raw; }

        /** parse "stone", "stone,dirt", "60%stone,40%dirt" → motif, ou null si vide/invalide. */
        public static Pattern parse(String s) {
            if (s == null || s.isBlank()) return null;
            Pattern p = new Pattern(s);
            for (String part : s.split(",")) {
                part = part.trim();
                if (part.isEmpty()) continue;
                int w = 1;
                String bid = part;
                int pct = part.indexOf('%');
                if (pct > 0) {
                    try { w = Math.max(1, Integer.parseInt(part.substring(0, pct).trim())); }
                    catch (NumberFormatException ignored) {}
                    bid = part.substring(pct + 1).trim();
                }
                Block b = resolveBlock(bid);
                if (b == null) continue;
                p.states.add(b.getDefaultState());
                p.weights.add(w);
                p.total += w;
            }
            return p.states.isEmpty() ? null : p;
        }

        public BlockState pick(Random rng) {
            if (states.size() == 1) return states.get(0);
            int r = rng.nextInt(total);
            for (int i = 0; i < states.size(); i++) {
                r -= weights.get(i);
                if (r < 0) return states.get(i);
            }
            return states.get(states.size() - 1);
        }

        public String raw() { return raw; }
    }

    /** résout un id de bloc ("stone", "minecraft:oak_planks", "harbor:grill"). */
    public static Block resolveBlock(String s) {
        if (s == null || s.isBlank()) return null;
        String v = s.trim().toLowerCase();
        if (!v.contains(":")) v = "minecraft:" + v;
        return Registries.BLOCK.getOrEmpty(Identifier.of(v)).orElse(null);
    }

    /** l'état à poser pour une session (motif si présent, sinon bloc courant). */
    private static BlockState material(Session s, Random rng) {
        return s.pattern != null ? s.pattern.pick(rng) : s.currentBlock.getDefaultState();
    }

    // ══════════════════════════════════════════════════════════════════
    // FILE ASYNC (étalement sur plusieurs ticks — modèle Sail.tickOps)
    // ══════════════════════════════════════════════════════════════════

    private static final class Task {
        ServerWorld world;
        List<BlockPos> pos;
        List<BlockState> states;
        Map<BlockPos, NbtCompound> nbt;   // null si aucun BE à restaurer
        int cursor;
        Runnable onDone;
    }

    private static final ArrayDeque<Task> TASKS = new ArrayDeque<>();

    private static void enqueue(ServerWorld world, List<BlockPos> pos, List<BlockState> states,
                                Map<BlockPos, NbtCompound> nbt, Runnable onDone) {
        Task t = new Task();
        t.world = world; t.pos = pos; t.states = states; t.nbt = nbt; t.onDone = onDone;
        TASKS.add(t);
    }

    private static void tickTasks() {
        int budget = BUILD_BUDGET;
        while (budget > 0 && !TASKS.isEmpty()) {
            Task t = TASKS.peek();
            while (budget > 0 && t.cursor < t.pos.size()) {
                BlockPos p = t.pos.get(t.cursor);
                BlockState st = t.states.get(t.cursor);
                t.cursor++;
                budget--;
                if (!t.world.isChunkLoaded(p.getX() >> 4, p.getZ() >> 4)) continue;
                // retirer un éventuel BlockEntity AVANT (sinon onStateReplaced
                // éparpille le contenu des coffres au moment du remplacement)
                t.world.removeBlockEntity(p);
                // flags 2|16 : pas de reconstruction de voisins en cascade (perf),
                // pas de déclenchement d'observers — comme la file de raft.
                t.world.setBlockState(p, st, 2 | 16);
                NbtCompound tag = t.nbt == null ? null : t.nbt.get(p);
                if (tag != null) {
                    BlockEntity be = BlockEntity.createFromNbt(p, st, tag, t.world.getRegistryManager());
                    if (be != null) t.world.addBlockEntity(be);
                }
            }
            if (t.cursor >= t.pos.size()) {
                TASKS.poll();
                if (t.onDone != null) t.onDone.run();
            }
        }
    }

    // ══════════════════════════════════════════════════════════════════
    // MOTEUR D'OPÉRATION : capture undo + pose async
    // ══════════════════════════════════════════════════════════════════

    /** capture l'état+NBT actuel d'une position (pour l'undo / la copie). */
    private static Snap capture(ServerWorld w, BlockPos p) {
        BlockState st = w.getBlockState(p);
        BlockEntity be = w.getBlockEntity(p);
        NbtCompound nbt = be == null ? null : be.createNbtWithIdentifyingData(w.getRegistryManager());
        return new Snap(p.toImmutable(), st, nbt);
    }

    /**
     * applique une pose : capture l'ancien état pour l'undo, empile dans
     * l'historique, puis pose async. {@code positions}/{@code newStates} sont
     * parallèles ; {@code newNbt} facultatif (paste/undo).
     */
    private static void apply(ServerPlayerEntity pl, Session s, ServerWorld w,
                              List<BlockPos> positions, List<BlockState> newStates,
                              Map<BlockPos, NbtCompound> newNbt, boolean recordUndo) {
        if (positions.isEmpty()) { feedback(pl, "harbor.build.msg.nothing"); return; }
        if (positions.size() > MAX_VOLUME) {
            feedback(pl, "harbor.build.msg.too_big", positions.size(), MAX_VOLUME);
            return;
        }
        if (recordUndo) {
            List<Snap> before = new ArrayList<>(positions.size());
            for (BlockPos p : positions) before.add(capture(w, p));
            pushUndo(s, before);
            s.redo.clear();
        }
        int n = positions.size();
        enqueue(w, positions, newStates, newNbt, () ->
                feedback(pl, "harbor.build.msg.done", n));
    }

    private static void pushUndo(Session s, List<Snap> snap) {
        s.undo.push(snap);
        while (s.undo.size() > MAX_HISTORY) s.undo.removeLast();
        // PERF/RAM : le plafond en NOMBRE d'opérations ne borne pas la mémoire —
        // une seule opération peut porter MAX_VOLUME (500 000) Snap. On plafonne
        // aussi en VOLUME cumulé de blocs retenus.
        int blocks = 0;
        for (List<Snap> op : s.undo) blocks += op.size();
        while (blocks > UNDO_BLOCK_BUDGET && s.undo.size() > 1) {
            blocks -= s.undo.removeLast().size();
        }
    }

    /** repose une liste de snapshots (utilisé par undo/redo) ; renvoie le snapshot inverse. */
    private static List<Snap> restore(ServerPlayerEntity pl, ServerWorld w, List<Snap> snaps) {
        List<Snap> inverse = new ArrayList<>(snaps.size());
        List<BlockPos> pos = new ArrayList<>(snaps.size());
        List<BlockState> states = new ArrayList<>(snaps.size());
        Map<BlockPos, NbtCompound> nbt = new HashMap<>();
        for (Snap sn : snaps) {
            inverse.add(capture(w, sn.pos()));     // l'état courant = quoi refaire
            pos.add(sn.pos());
            states.add(sn.state());
            if (sn.nbt() != null) nbt.put(sn.pos(), sn.nbt());
        }
        enqueue(w, pos, states, nbt.isEmpty() ? null : nbt, null);
        return inverse;
    }

    // ══════════════════════════════════════════════════════════════════
    // SÉLECTION
    // ══════════════════════════════════════════════════════════════════

    /** clic GAUCHE avec la baguette = pos1 (sans casser le bloc). */
    public static void setPos1(ServerPlayerEntity pl, BlockPos p) {
        Session s = session(pl);
        s.pos1 = p.toImmutable();
        feedback(pl, "harbor.build.msg.pos1", p.getX(), p.getY(), p.getZ(), volume(s));
        syncSelection(pl, s);
    }

    /** clic DROIT sur un bloc avec la baguette = pos2. */
    public static void setPos2(ServerPlayerEntity pl, BlockPos p) {
        Session s = session(pl);
        s.pos2 = p.toImmutable();
        feedback(pl, "harbor.build.msg.pos2", p.getX(), p.getY(), p.getZ(), volume(s));
        syncSelection(pl, s);
    }

    private static long volume(Session s) {
        if (s.pos1 == null || s.pos2 == null) return 0;
        long dx = Math.abs(s.pos1.getX() - s.pos2.getX()) + 1;
        long dy = Math.abs(s.pos1.getY() - s.pos2.getY()) + 1;
        long dz = Math.abs(s.pos1.getZ() - s.pos2.getZ()) + 1;
        return dx * dy * dz;
    }

    private static boolean hasSelection(ServerPlayerEntity pl, Session s) {
        if (s.pos1 != null && s.pos2 != null) return true;
        feedback(pl, "harbor.build.msg.no_selection");
        return false;
    }

    /** toutes les positions du cuboïde pos1↔pos2. */
    private static List<BlockPos> cuboid(Session s) {
        int x1 = Math.min(s.pos1.getX(), s.pos2.getX()), x2 = Math.max(s.pos1.getX(), s.pos2.getX());
        int y1 = Math.min(s.pos1.getY(), s.pos2.getY()), y2 = Math.max(s.pos1.getY(), s.pos2.getY());
        int z1 = Math.min(s.pos1.getZ(), s.pos2.getZ()), z2 = Math.max(s.pos1.getZ(), s.pos2.getZ());
        List<BlockPos> out = new ArrayList<>();
        for (int x = x1; x <= x2; x++)
            for (int y = y1; y <= y2; y++)
                for (int z = z1; z <= z2; z++)
                    out.add(new BlockPos(x, y, z));
        return out;
    }

    /** le masque de la session laisse-t-il passer cet état existant ? */
    private static boolean maskAllows(Session s, BlockState existing) {
        return switch (s.mask) {
            case 1 -> existing.isAir();
            case 2 -> !existing.isAir();
            default -> true;
        };
    }

    // ══════════════════════════════════════════════════════════════════
    // OPÉRATIONS
    // ══════════════════════════════════════════════════════════════════

    public static void opSet(ServerPlayerEntity pl) {
        Session s = session(pl);
        if (!hasSelection(pl, s)) return;
        ServerWorld w = pl.getServerWorld();
        Random rng = new Random();
        List<BlockPos> pos = new ArrayList<>();
        List<BlockState> states = new ArrayList<>();
        for (BlockPos p : cuboid(s)) {
            if (!maskAllows(s, w.getBlockState(p))) continue;
            pos.add(p);
            states.add(material(s, rng));
        }
        apply(pl, s, w, pos, states, null, true);
    }

    /** //fill : ne remplit que l'air à l'intérieur du cuboïde. */
    public static void opFill(ServerPlayerEntity pl) {
        Session s = session(pl);
        if (!hasSelection(pl, s)) return;
        ServerWorld w = pl.getServerWorld();
        Random rng = new Random();
        List<BlockPos> pos = new ArrayList<>();
        List<BlockState> states = new ArrayList<>();
        for (BlockPos p : cuboid(s)) {
            if (!w.getBlockState(p).isAir()) continue;
            pos.add(p);
            states.add(material(s, rng));
        }
        apply(pl, s, w, pos, states, null, true);
    }

    public static void opReplace(ServerPlayerEntity pl, String fromId, String toId) {
        Session s = session(pl);
        if (!hasSelection(pl, s)) return;
        Block from = resolveBlock(fromId), to = resolveBlock(toId);
        if (from == null || to == null) { feedback(pl, "harbor.build.msg.bad_block"); return; }
        ServerWorld w = pl.getServerWorld();
        List<BlockPos> pos = new ArrayList<>();
        List<BlockState> states = new ArrayList<>();
        BlockState ts = to.getDefaultState();
        for (BlockPos p : cuboid(s)) {
            if (!w.getBlockState(p).isOf(from)) continue;
            pos.add(p);
            states.add(ts);
        }
        apply(pl, s, w, pos, states, null, true);
    }

    /** //walls : les 4 faces verticales du cuboïde. */
    public static void opWalls(ServerPlayerEntity pl) {
        Session s = session(pl);
        if (!hasSelection(pl, s)) return;
        ServerWorld w = pl.getServerWorld();
        Random rng = new Random();
        int x1 = Math.min(s.pos1.getX(), s.pos2.getX()), x2 = Math.max(s.pos1.getX(), s.pos2.getX());
        int y1 = Math.min(s.pos1.getY(), s.pos2.getY()), y2 = Math.max(s.pos1.getY(), s.pos2.getY());
        int z1 = Math.min(s.pos1.getZ(), s.pos2.getZ()), z2 = Math.max(s.pos1.getZ(), s.pos2.getZ());
        List<BlockPos> pos = new ArrayList<>();
        List<BlockState> states = new ArrayList<>();
        for (int x = x1; x <= x2; x++)
            for (int y = y1; y <= y2; y++)
                for (int z = z1; z <= z2; z++) {
                    if (x != x1 && x != x2 && z != z1 && z != z2) continue;   // uniquement le pourtour
                    BlockPos p = new BlockPos(x, y, z);
                    if (!maskAllows(s, w.getBlockState(p))) continue;
                    pos.add(p); states.add(material(s, rng));
                }
        apply(pl, s, w, pos, states, null, true);
    }

    /** //outline : coquille creuse (murs + sol + plafond). */
    public static void opOutline(ServerPlayerEntity pl) {
        Session s = session(pl);
        if (!hasSelection(pl, s)) return;
        ServerWorld w = pl.getServerWorld();
        Random rng = new Random();
        int x1 = Math.min(s.pos1.getX(), s.pos2.getX()), x2 = Math.max(s.pos1.getX(), s.pos2.getX());
        int y1 = Math.min(s.pos1.getY(), s.pos2.getY()), y2 = Math.max(s.pos1.getY(), s.pos2.getY());
        int z1 = Math.min(s.pos1.getZ(), s.pos2.getZ()), z2 = Math.max(s.pos1.getZ(), s.pos2.getZ());
        List<BlockPos> pos = new ArrayList<>();
        List<BlockState> states = new ArrayList<>();
        for (int x = x1; x <= x2; x++)
            for (int y = y1; y <= y2; y++)
                for (int z = z1; z <= z2; z++) {
                    boolean shell = x == x1 || x == x2 || y == y1 || y == y2 || z == z1 || z == z2;
                    if (!shell) continue;
                    BlockPos p = new BlockPos(x, y, z);
                    if (!maskAllows(s, w.getBlockState(p))) continue;
                    pos.add(p); states.add(material(s, rng));
                }
        apply(pl, s, w, pos, states, null, true);
    }

    /** //copy : capture le cuboïde dans le presse-papier (relatif au joueur). */
    public static void opCopy(ServerPlayerEntity pl) {
        Session s = session(pl);
        if (!hasSelection(pl, s)) return;
        if (volume(s) > MAX_VOLUME) { feedback(pl, "harbor.build.msg.too_big", volume(s), MAX_VOLUME); return; }
        ServerWorld w = pl.getServerWorld();
        BlockPos origin = pl.getBlockPos();
        List<Snap> blocks = new ArrayList<>();
        for (BlockPos p : cuboid(s)) {
            BlockState st = w.getBlockState(p);
            if (st.isAir()) continue;   // on ne copie pas l'air (paste non destructif)
            Snap snap = capture(w, p);
            blocks.add(new Snap(p.subtract(origin), snap.state(), snap.nbt()));
        }
        s.clipboard = new Clip(blocks);
        feedback(pl, "harbor.build.msg.copied", blocks.size());
    }

    /** //paste : pose le presse-papier à la position du joueur. */
    public static void opPaste(ServerPlayerEntity pl) {
        Session s = session(pl);
        if (s.clipboard == null || s.clipboard.blocks().isEmpty()) {
            feedback(pl, "harbor.build.msg.clip_empty"); return;
        }
        ServerWorld w = pl.getServerWorld();
        BlockPos origin = pl.getBlockPos();
        List<BlockPos> pos = new ArrayList<>();
        List<BlockState> states = new ArrayList<>();
        Map<BlockPos, NbtCompound> nbt = new HashMap<>();
        for (Snap sn : s.clipboard.blocks()) {
            BlockPos abs = origin.add(sn.pos());
            pos.add(abs);
            states.add(sn.state());
            if (sn.nbt() != null) nbt.put(abs, sn.nbt());
        }
        apply(pl, s, w, pos, states, nbt.isEmpty() ? null : nbt, true);
    }

    public static void opUndo(ServerPlayerEntity pl) {
        Session s = session(pl);
        if (s.undo.isEmpty()) { feedback(pl, "harbor.build.msg.no_undo"); return; }
        List<Snap> snap = s.undo.pop();
        List<Snap> inverse = restore(pl, pl.getServerWorld(), snap);
        s.redo.push(inverse);
        feedback(pl, "harbor.build.msg.undone", snap.size());
    }

    public static void opRedo(ServerPlayerEntity pl) {
        Session s = session(pl);
        if (s.redo.isEmpty()) { feedback(pl, "harbor.build.msg.no_redo"); return; }
        List<Snap> snap = s.redo.pop();
        List<Snap> inverse = restore(pl, pl.getServerWorld(), snap);
        pushUndo(s, inverse);
        feedback(pl, "harbor.build.msg.redone", snap.size());
    }

    // ══════════════════════════════════════════════════════════════════
    // PINCEAUX (clic droit à distance)
    // ══════════════════════════════════════════════════════════════════

    /** applique le pinceau courant centré sur {@code center}. */
    public static void brush(ServerPlayerEntity pl, BlockPos center) {
        Session s = session(pl);
        if (s.brush == 0) return;
        ServerWorld w = pl.getServerWorld();
        switch (s.brush) {
            case 1 -> brushSphere(pl, s, w, center);
            case 2 -> brushCylinder(pl, s, w, center);
            case 3 -> brushSmooth(pl, s, w, center);
        }
    }

    private static void brushSphere(ServerPlayerEntity pl, Session s, ServerWorld w, BlockPos c) {
        int r = Math.min(s.radius, MAX_RADIUS);
        Random rng = new Random();
        List<BlockPos> pos = new ArrayList<>();
        List<BlockState> states = new ArrayList<>();
        int r2 = r * r;
        for (int dx = -r; dx <= r; dx++)
            for (int dy = -r; dy <= r; dy++)
                for (int dz = -r; dz <= r; dz++) {
                    if (dx * dx + dy * dy + dz * dz > r2) continue;
                    BlockPos p = c.add(dx, dy, dz);
                    if (!maskAllows(s, w.getBlockState(p))) continue;
                    pos.add(p); states.add(material(s, rng));
                }
        apply(pl, s, w, pos, states, null, true);
    }

    private static void brushCylinder(ServerPlayerEntity pl, Session s, ServerWorld w, BlockPos c) {
        int r = Math.min(s.radius, MAX_RADIUS);
        int h = Math.max(1, r);
        Random rng = new Random();
        List<BlockPos> pos = new ArrayList<>();
        List<BlockState> states = new ArrayList<>();
        int r2 = r * r;
        for (int dx = -r; dx <= r; dx++)
            for (int dz = -r; dz <= r; dz++) {
                if (dx * dx + dz * dz > r2) continue;
                for (int dy = 0; dy < h; dy++) {
                    BlockPos p = c.add(dx, dy, dz);
                    if (!maskAllows(s, w.getBlockState(p))) continue;
                    pos.add(p); states.add(material(s, rng));
                }
            }
        apply(pl, s, w, pos, states, null, true);
    }

    /**
     * PINCEAU LISSAGE : floute le champ de hauteur du terrain dans le disque de
     * rayon r. Pour chaque colonne on trouve la surface solide, on moyenne avec
     * les voisines, puis on rebâtit la colonne (solide jusqu'à la hauteur lissée,
     * air au-dessus) avec le bloc de surface trouvé. Réimplémentation maison.
     */
    private static void brushSmooth(ServerPlayerEntity pl, Session s, ServerWorld w, BlockPos c) {
        int r = Math.min(s.radius, MAX_RADIUS);
        int span = 2 * r + 1;
        int[][] surf = new int[span][span];       // hauteur relative de surface par colonne
        BlockState[][] top = new BlockState[span][span];
        int r2 = r * r;
        // 1) relève la surface (le plus haut bloc solide dans la bande verticale ±r)
        for (int dx = -r; dx <= r; dx++)
            for (int dz = -r; dz <= r; dz++) {
                int surfY = Integer.MIN_VALUE;
                BlockState st = Blocks.DIRT.getDefaultState();
                for (int dy = r; dy >= -r; dy--) {
                    BlockPos p = c.add(dx, dy, dz);
                    BlockState bs = w.getBlockState(p);
                    if (!bs.isAir() && bs.isSolidBlock(w, p)) { surfY = dy; st = bs; break; }
                }
                surf[dx + r][dz + r] = surfY == Integer.MIN_VALUE ? -r - 1 : surfY;
                top[dx + r][dz + r] = st;
            }
        // 2) floute (moyenne 3x3) puis 3) rebâtit
        Random rng = new Random();
        List<BlockPos> pos = new ArrayList<>();
        List<BlockState> states = new ArrayList<>();
        for (int dx = -r; dx <= r; dx++)
            for (int dz = -r; dz <= r; dz++) {
                if (dx * dx + dz * dz > r2) continue;
                int sum = 0, cnt = 0;
                for (int ox = -1; ox <= 1; ox++)
                    for (int oz = -1; oz <= 1; oz++) {
                        int ix = dx + ox + r, iz = dz + oz + r;
                        if (ix < 0 || iz < 0 || ix >= span || iz >= span) continue;
                        sum += surf[ix][iz]; cnt++;
                    }
                int target = Math.round(sum / (float) cnt);
                BlockState fill = top[dx + r][dz + r];
                for (int dy = -r; dy <= r; dy++) {
                    BlockPos p = c.add(dx, dy, dz);
                    BlockState desired = dy <= target ? fill : Blocks.AIR.getDefaultState();
                    BlockState cur = w.getBlockState(p);
                    // on ne touche que ce qui change, et jamais l'eau (garde la mer)
                    if (cur.isOf(desired.getBlock())) continue;
                    if (!cur.isAir() && !cur.isSolidBlock(w, p)) continue;   // fluides/déco : on laisse
                    pos.add(p); states.add(desired);
                }
            }
        apply(pl, s, w, pos, states, null, true);
    }

    // ══════════════════════════════════════════════════════════════════
    // MODE BUILD (vol confortable)
    // ══════════════════════════════════════════════════════════════════

    public static void toggleFly(ServerPlayerEntity pl) {
        boolean on = !pl.getAbilities().allowFlying;
        pl.getAbilities().allowFlying = on;
        pl.getAbilities().flying = on;
        pl.getAbilities().setFlySpeed(on ? 0.12f : 0.05f);
        if (!on && !pl.isCreative()) pl.getAbilities().allowFlying = false;
        pl.sendAbilitiesUpdate();
        Notices.toast(pl, "🕊", on ? "toast.harbor.build.fly.on" : "toast.harbor.build.fly.off",
                on ? Notices.TEAL : Notices.GOLD);
    }

    // ══════════════════════════════════════════════════════════════════
    // GUI : ouverture, sync d'état, actions
    // ══════════════════════════════════════════════════════════════════

    public static void openGui(ServerPlayerEntity pl) {
        if (!Perms.has(pl, PermNodes.BUILD_USE)) { denied(pl); return; }
        sendUi(pl, true);
    }

    public static void sendUi(ServerPlayerEntity pl, boolean open) {
        Session s = session(pl);
        int dx = 0, dy = 0, dz = 0;
        if (s.pos1 != null && s.pos2 != null) {
            dx = Math.abs(s.pos1.getX() - s.pos2.getX()) + 1;
            dy = Math.abs(s.pos1.getY() - s.pos2.getY()) + 1;
            dz = Math.abs(s.pos1.getZ() - s.pos2.getZ()) + 1;
        }
        String blockId = Registries.BLOCK.getId(s.currentBlock).toString();
        String pat = s.pattern == null ? "" : s.pattern.raw();
        ServerPlayNetworking.send(pl, new BuildUiPayload(open, blockId, s.brush, s.radius,
                maskName(s.mask), pat, dx, dy, dz, volume(s), s.undo.size(), s.redo.size()));
    }

    private static String maskName(int m) {
        return switch (m) { case 1 -> "air"; case 2 -> "solid"; default -> "none"; };
    }

    private static void syncSelection(ServerPlayerEntity pl, Session s) {
        ServerPlayNetworking.send(pl, new SelectionPayload(
                s.pos1 != null, s.pos1 == null ? BlockPos.ORIGIN : s.pos1,
                s.pos2 != null, s.pos2 == null ? BlockPos.ORIGIN : s.pos2));
    }

    private static void handle(ServerPlayerEntity pl, byte op, String arg, int num) {
        if (pl == null) return;
        if (!Perms.has(pl, PermNodes.BUILD_USE)) { denied(pl); return; }
        Session s = session(pl);
        switch (op) {
            case OP_SET -> opSet(pl);
            case OP_WALLS -> opWalls(pl);
            case OP_OUTLINE -> opOutline(pl);
            case OP_FILL -> opFill(pl);
            case OP_COPY -> opCopy(pl);
            case OP_PASTE -> opPaste(pl);
            case OP_UNDO -> opUndo(pl);
            case OP_REDO -> opRedo(pl);
            case OP_SET_BLOCK -> { Block b = resolveBlock(arg); if (b != null) s.currentBlock = b; }
            case OP_SET_BRUSH -> s.brush = Math.max(0, Math.min(3, num));
            case OP_SET_RADIUS -> s.radius = Math.max(1, Math.min(MAX_RADIUS, num));
            case OP_SET_MASK -> s.mask = Math.max(0, Math.min(2, num));
            case OP_SET_PATTERN -> s.pattern = Pattern.parse(arg);
            case OP_FLY -> toggleFly(pl);
            case OP_REFRESH -> {}
            default -> {}
        }
        // renvoyer l'état frais à l'écran (sans forcer sa réouverture)
        sendUi(pl, false);
    }

    // ══════════════════════════════════════════════════════════════════
    // INIT : item, réseau, events, commandes
    // ══════════════════════════════════════════════════════════════════

    public static void init() {
        WAND = Registry.register(Registries.ITEM, id("build_wand"),
                new BuildWandItem(new Item.Settings().maxCount(1).fireproof()));

        PayloadTypeRegistry.playS2C().register(SelectionPayload.ID, SelectionPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(BuildUiPayload.ID, BuildUiPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(BuildActionPayload.ID, BuildActionPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(BuildActionPayload.ID,
                (payload, ctx) -> ctx.server().execute(() ->
                        handle(ctx.player(), payload.op(), payload.arg(), payload.num())));

        // file async vidée à chaque fin de tick serveur (budget par tick)
        ServerTickEvents.END_SERVER_TICK.register(srv -> Perf.time("build-ops", BuildTool::tickTasks));

        // la session (sélection + historique undo/redo, potentiellement énorme)
        // meurt avec le joueur : sans ça, elle vivait jusqu'au redémarrage.
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT.register(
                (handler, srv) -> forget(handler.player.getUuid()));

        // clic GAUCHE sur un bloc avec la baguette = pos1, SANS casser le bloc
        AttackBlockCallback.EVENT.register((player, world, hand, pos, direction) -> {
            if (world.isClient) return net.minecraft.util.ActionResult.PASS;
            if (!(player instanceof ServerPlayerEntity pl)) return net.minecraft.util.ActionResult.PASS;
            if (pl.getStackInHand(hand).getItem() != WAND) return net.minecraft.util.ActionResult.PASS;
            if (!Perms.has(pl, PermNodes.BUILD_USE)) { denied(pl); return net.minecraft.util.ActionResult.FAIL; }
            setPos1(pl, pos);
            return net.minecraft.util.ActionResult.FAIL;   // annule la casse
        });

        registerCommands();
    }

    private static void registerCommands() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            var gate = Perms.req(PermNodes.BUILD_USE);

            // ── racine /build : baguette, gui, mode vol + TOUTES les opérations
            //    en sous-commandes PROPRES (literals sans slash → parse fiable ;
            //    les alias //set etc. plantaient « expected whitespace »).
            dispatcher.register(literal("build").requires(gate)
                    .then(literal("wand").executes(ctx -> giveWand(ctx.getSource())))
                    .then(literal("gui").executes(ctx -> { var pl = ctx.getSource().getPlayer(); if (pl != null) openGui(pl); return 1; }))
                    .then(literal("fly").executes(ctx -> { var pl = ctx.getSource().getPlayer(); if (pl != null) toggleFly(pl); return 1; }))
                    .then(literal("pos1").executes(ctx -> { var pl = ctx.getSource().getPlayer(); if (pl != null) setPos1(pl, pl.getBlockPos()); return 1; }))
                    .then(literal("pos2").executes(ctx -> { var pl = ctx.getSource().getPlayer(); if (pl != null) setPos2(pl, pl.getBlockPos()); return 1; }))
                    .then(literal("set")
                            // BlockStateArgumentType : accepte « harbor:amber_block » (le « : »)
                            // + autocomplete natif + états de bloc. word() cassait sur le « : ».
                            .then(argument("bloc", net.minecraft.command.argument.BlockStateArgumentType.blockState(registry))
                                    .executes(ctx -> { var pl = ctx.getSource().getPlayer();
                                        if (pl != null) { session(pl).currentBlock = net.minecraft.command.argument.BlockStateArgumentType
                                                .getBlockState(ctx, "bloc").getBlockState().getBlock(); opSet(pl); } return 1; }))
                            .executes(ctx -> { var pl = ctx.getSource().getPlayer(); if (pl != null) opSet(pl); return 1; }))
                    .then(literal("replace")
                            .then(argument("de", net.minecraft.command.argument.BlockStateArgumentType.blockState(registry))
                                    .then(argument("vers", net.minecraft.command.argument.BlockStateArgumentType.blockState(registry))
                                            .executes(ctx -> { var pl = ctx.getSource().getPlayer();
                                                if (pl != null) {
                                                    Block bf = net.minecraft.command.argument.BlockStateArgumentType.getBlockState(ctx, "de").getBlockState().getBlock();
                                                    Block bt = net.minecraft.command.argument.BlockStateArgumentType.getBlockState(ctx, "vers").getBlockState().getBlock();
                                                    opReplace(pl, Registries.BLOCK.getId(bf).toString(), Registries.BLOCK.getId(bt).toString());
                                                } return 1; }))))
                    .then(literal("walls").executes(ctx -> { var pl = ctx.getSource().getPlayer(); if (pl != null) opWalls(pl); return 1; }))
                    .then(literal("outline").executes(ctx -> { var pl = ctx.getSource().getPlayer(); if (pl != null) opOutline(pl); return 1; }))
                    .then(literal("fill").executes(ctx -> { var pl = ctx.getSource().getPlayer(); if (pl != null) opFill(pl); return 1; }))
                    .then(literal("copy").executes(ctx -> { var pl = ctx.getSource().getPlayer(); if (pl != null) opCopy(pl); return 1; }))
                    .then(literal("paste").executes(ctx -> { var pl = ctx.getSource().getPlayer(); if (pl != null) opPaste(pl); return 1; }))
                    .then(literal("undo").executes(ctx -> { var pl = ctx.getSource().getPlayer(); if (pl != null) opUndo(pl); return 1; }))
                    .then(literal("redo").executes(ctx -> { var pl = ctx.getSource().getPlayer(); if (pl != null) opRedo(pl); return 1; }))
                    .executes(ctx -> giveWand(ctx.getSource())));

            // ── commandes façon WorldEdit (tapées avec un double slash //x) ──
            dispatcher.register(literal("/set").requires(gate)
                    .then(argument("bloc", StringArgumentType.word())
                            .suggests(Suggest.BLOCKS)
                            .executes(ctx -> { var pl = ctx.getSource().getPlayer();
                                if (pl != null) { Block b = resolveBlock(str(ctx, "bloc"));
                                    if (b != null) session(pl).currentBlock = b; opSet(pl); } return 1; }))
                    .executes(ctx -> { var pl = ctx.getSource().getPlayer(); if (pl != null) opSet(pl); return 1; }));

            dispatcher.register(literal("/replace").requires(gate)
                    .then(argument("de", StringArgumentType.word())
                            .suggests(Suggest.BLOCKS)
                            .then(argument("vers", StringArgumentType.word())
                                    .suggests(Suggest.BLOCKS)
                                    .executes(ctx -> { var pl = ctx.getSource().getPlayer();
                                        if (pl != null) opReplace(pl, str(ctx, "de"), str(ctx, "vers")); return 1; }))));

            dispatcher.register(literal("/walls").requires(gate)
                    .executes(ctx -> { var pl = ctx.getSource().getPlayer(); if (pl != null) opWalls(pl); return 1; }));
            dispatcher.register(literal("/outline").requires(gate)
                    .executes(ctx -> { var pl = ctx.getSource().getPlayer(); if (pl != null) opOutline(pl); return 1; }));
            dispatcher.register(literal("/fill").requires(gate)
                    .executes(ctx -> { var pl = ctx.getSource().getPlayer(); if (pl != null) opFill(pl); return 1; }));
            dispatcher.register(literal("/copy").requires(gate)
                    .executes(ctx -> { var pl = ctx.getSource().getPlayer(); if (pl != null) opCopy(pl); return 1; }));
            dispatcher.register(literal("/paste").requires(gate)
                    .executes(ctx -> { var pl = ctx.getSource().getPlayer(); if (pl != null) opPaste(pl); return 1; }));
            dispatcher.register(literal("/undo").requires(gate)
                    .executes(ctx -> { var pl = ctx.getSource().getPlayer(); if (pl != null) opUndo(pl); return 1; }));
            dispatcher.register(literal("/redo").requires(gate)
                    .executes(ctx -> { var pl = ctx.getSource().getPlayer(); if (pl != null) opRedo(pl); return 1; }));

            dispatcher.register(literal("/pos1").requires(gate)
                    .executes(ctx -> { var pl = ctx.getSource().getPlayer(); if (pl != null) setPos1(pl, pl.getBlockPos()); return 1; }));
            dispatcher.register(literal("/pos2").requires(gate)
                    .executes(ctx -> { var pl = ctx.getSource().getPlayer(); if (pl != null) setPos2(pl, pl.getBlockPos()); return 1; }));

            dispatcher.register(literal("/pattern").requires(gate)
                    .then(argument("motif", StringArgumentType.greedyString())
                            .suggests(Suggest.BLOCKS)
                            .executes(ctx -> { var pl = ctx.getSource().getPlayer();
                                if (pl != null) { session(pl).pattern = Pattern.parse(str(ctx, "motif"));
                                    feedback(pl, "harbor.build.msg.pattern_set"); } return 1; })));

            dispatcher.register(literal("/mask").requires(gate)
                    .then(argument("mode", StringArgumentType.word())
                            .suggests(Suggest.MASK)
                            .executes(ctx -> { var pl = ctx.getSource().getPlayer();
                                if (pl != null) { String m = str(ctx, "mode").toLowerCase();
                                    session(pl).mask = m.startsWith("air") ? 1 : (m.startsWith("solid") || m.startsWith("non")) ? 2 : 0;
                                    feedback(pl, "harbor.build.msg.mask_set"); } return 1; })));

            dispatcher.register(literal("/brush").requires(gate)
                    .then(literal("sphere").then(argument("rayon", IntegerArgumentType.integer(1, MAX_RADIUS))
                            .executes(ctx -> setBrush(ctx.getSource().getPlayer(), 1, IntegerArgumentType.getInteger(ctx, "rayon")))))
                    .then(literal("cylinder").then(argument("rayon", IntegerArgumentType.integer(1, MAX_RADIUS))
                            .executes(ctx -> setBrush(ctx.getSource().getPlayer(), 2, IntegerArgumentType.getInteger(ctx, "rayon")))))
                    .then(literal("smooth").then(argument("rayon", IntegerArgumentType.integer(1, MAX_RADIUS))
                            .executes(ctx -> setBrush(ctx.getSource().getPlayer(), 3, IntegerArgumentType.getInteger(ctx, "rayon")))))
                    .then(literal("none").executes(ctx -> setBrush(ctx.getSource().getPlayer(), 0, 0))));
        });
    }

    private static int setBrush(ServerPlayerEntity pl, int type, int radius) {
        if (pl == null) return 0;
        Session s = session(pl);
        s.brush = type;
        if (radius > 0) s.radius = radius;
        feedback(pl, "harbor.build.msg.brush_set");
        return 1;
    }

    private static int giveWand(ServerCommandSource src) {
        ServerPlayerEntity pl = src.getPlayer();
        if (pl == null) return 0;
        pl.getInventory().insertStack(new net.minecraft.item.ItemStack(WAND));
        feedback(pl, "harbor.build.msg.wand");
        return 1;
    }

    private static String str(com.mojang.brigadier.context.CommandContext<ServerCommandSource> ctx, String n) {
        return StringArgumentType.getString(ctx, n);
    }

    private static void feedback(ServerPlayerEntity pl, String key, Object... args) {
        pl.sendMessage(Text.translatable(key, args), true);
    }

    private static void denied(ServerPlayerEntity pl) {
        pl.sendMessage(Text.translatable("harbor.build.msg.denied"), true);
    }
}
