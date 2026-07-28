package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.item.MasonWandItem;
import gg.echelon.harbor.network.WandModePayload;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * BAGUETTE DU CHARPENTIER — pose (ou retire) des blocs EN MASSE, avec un
 * aperçu client obligatoire avant validation.
 *
 * <p><b>Pourquoi cette classe est dans le sourceset commun</b> : la géométrie
 * ({@link #plan}) est calculée à l'IDENTIQUE par le client (pour dessiner les
 * blocs fantômes, cf. {@code MasonWandFx}) et par le serveur (pour poser). Une
 * seule implémentation = l'aperçu ne peut pas mentir. Le serveur ne fait JAMAIS
 * confiance au client : il recalcule le plan, revérifie les protections, le cap
 * de blocs et le stock d'inventaire.
 *
 * <p><b>Modes</b> (cycle : ⇧ + molette, ou ⇧ + clic droit) :
 * <ol>
 *   <li>{@link #MODE_SURFACE} — <b>extension de surface</b> : prolonge la face
 *       visée sur tous les blocs voisins de MÊME type (façon Building Gadgets) ;</li>
 *   <li>{@link #MODE_LINE} — <b>ligne</b> dans la direction du regard ;</li>
 *   <li>{@link #MODE_WALL} — <b>mur / rectangle</b> {@code taille × taille} ;</li>
 *   <li>{@link #MODE_FILL} — <b>remplissage</b> des trous d'une zone plate ;</li>
 *   <li>{@link #MODE_REMOVE} — <b>retrait (annuler)</b> : enlève la surface
 *       visée et REND les blocs dans l'inventaire.</li>
 * </ol>
 *
 * <p><b>Garde-fous</b> : cap dur de {@value #MAX_BLOCKS} blocs par action,
 * portée ≤ {@value #MAX_REACH} blocs, bordure de monde, protection de zone
 * vanilla ({@code canPlayerModifyAt}), limites de construction, liste noire de
 * blocs (bedrock, blocs à inventaire), et consommation réelle de l'inventaire.
 */
public final class MasonWand {

    private MasonWand() {}

    public static final int MODE_SURFACE = 0, MODE_LINE = 1, MODE_WALL = 2,
            MODE_FILL = 3, MODE_REMOVE = 4;
    public static final int MODE_COUNT = 5;

    /** cap dur par action : au-delà, une baguette devient une machine à lag. */
    public static final int MAX_BLOCKS = 64;
    /** taille réglable (côté du mur, longueur de ligne = 2×, rayon BFS = 2×). */
    public static final int MIN_SIZE = 1, MAX_SIZE = 8;
    /** portée max acceptée par le serveur (le client vise plus loin = refusé). */
    public static final double MAX_REACH = 6.5;

    /** clé du sous-compound NBT porté par la baguette (synchro client gratuite). */
    private static final String TAG = "hwand";

    /** l'item, enregistré par {@link #init()}. */
    public static Item WAND;

    // ══════════════════════════════════════════════════════════════════
    // ÉTAT PORTÉ PAR L'ITEM (donc visible du client sans un seul paquet)
    // ══════════════════════════════════════════════════════════════════

    public static int mode(ItemStack st) {
        NbtCompound t = tag(st);
        int m = t.contains("m") ? t.getInt("m") : MODE_SURFACE;
        return Math.floorMod(m, MODE_COUNT);
    }

    public static int size(ItemStack st) {
        NbtCompound t = tag(st);
        int s = t.contains("s") ? t.getInt("s") : 3;
        return Math.max(MIN_SIZE, Math.min(MAX_SIZE, s));
    }

    private static NbtCompound tag(ItemStack st) {
        NbtComponent nc = st.get(DataComponentTypes.CUSTOM_DATA);
        return nc == null ? new NbtCompound() : nc.copyNbt().getCompound(TAG);
    }

    private static void store(ItemStack st, int mode, int size) {
        NbtComponent nc = st.get(DataComponentTypes.CUSTOM_DATA);
        NbtCompound root = nc == null ? new NbtCompound() : nc.copyNbt();
        NbtCompound t = new NbtCompound();
        t.putInt("m", Math.floorMod(mode, MODE_COUNT));
        t.putInt("s", Math.max(MIN_SIZE, Math.min(MAX_SIZE, size)));
        root.put(TAG, t);
        st.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(root));
    }

    /** clé de lang du mode (utilisée par l'actionbar ET par l'aperçu client). */
    public static String modeKey(int mode) {
        return switch (Math.floorMod(mode, MODE_COUNT)) {
            case MODE_LINE -> "harbor.wand.mode.line";
            case MODE_WALL -> "harbor.wand.mode.wall";
            case MODE_FILL -> "harbor.wand.mode.fill";
            case MODE_REMOVE -> "harbor.wand.mode.remove";
            default -> "harbor.wand.mode.surface";
        };
    }

    // ══════════════════════════════════════════════════════════════════
    // GÉOMÉTRIE — PARTAGÉE CLIENT / SERVEUR (source unique de vérité)
    // ══════════════════════════════════════════════════════════════════

    /**
     * Positions visées par une action, dans l'ordre de pose. En mode
     * {@link #MODE_REMOVE} ce sont des blocs EXISTANTS à retirer ; sinon des
     * emplacements LIBRES à remplir. Jamais plus de {@value #MAX_BLOCKS}.
     *
     * <p>Fonction pure : elle ne lit que le monde, ne mute rien. C'est elle que
     * le client rejoue pour dessiner l'aperçu.
     */
    public static List<BlockPos> plan(World world, PlayerEntity player,
                                      BlockPos anchor, Direction face, int mode, int size) {
        List<BlockPos> out = new ArrayList<>();
        if (world == null || anchor == null || face == null) return out;
        BlockState base = world.getBlockState(anchor);
        if (base.isAir()) return out;
        size = Math.max(MIN_SIZE, Math.min(MAX_SIZE, size));

        switch (Math.floorMod(mode, MODE_COUNT)) {
            case MODE_LINE -> line(world, player, anchor, face, size, out);
            case MODE_WALL -> wall(world, player, anchor, face, size, out);
            case MODE_FILL -> fill(world, anchor, face, size, out);
            case MODE_REMOVE -> surface(world, anchor, face, size, out, true);
            default -> surface(world, anchor, face, size, out, false);
        }
        return out;
    }

    /**
     * EXTENSION DE SURFACE : parcours en largeur des blocs de même type que
     * l'ancre, DANS LE PLAN de la face visée, dont la face est libre. Renvoie
     * les emplacements devant cette face (ou les blocs eux-mêmes si
     * {@code removal}).
     */
    private static void surface(World world, BlockPos anchor, Direction face, int size,
                                List<BlockPos> out, boolean removal) {
        Block want = world.getBlockState(anchor).getBlock();
        int radius = size * 2;
        Direction[] axes = planeAxes(face);
        Set<BlockPos> seen = new HashSet<>();
        Deque<BlockPos> queue = new ArrayDeque<>();
        seen.add(anchor);
        queue.add(anchor);

        while (!queue.isEmpty() && out.size() < MAX_BLOCKS) {
            BlockPos p = queue.poll();
            if (world.getBlockState(p).getBlock() != want) continue;
            BlockPos front = p.offset(face);
            if (!world.getBlockState(front).isReplaceable()) continue;
            out.add(removal ? p : front);
            for (Direction d : axes) {
                BlockPos n = p.offset(d);
                if (Math.abs(n.getX() - anchor.getX()) > radius
                        || Math.abs(n.getY() - anchor.getY()) > radius
                        || Math.abs(n.getZ() - anchor.getZ()) > radius) continue;
                if (seen.add(n)) queue.add(n);
            }
        }
    }

    /** LIGNE : {@code 2×taille} blocs depuis la face, dans la direction du regard. */
    private static void line(World world, PlayerEntity player, BlockPos anchor, Direction face,
                             int size, List<BlockPos> out) {
        Direction dir;
        float pitch = player == null ? 0f : player.getPitch();
        if (pitch > 50f) dir = Direction.DOWN;
        else if (pitch < -50f) dir = Direction.UP;
        else {
            Direction h = player == null ? Direction.NORTH : player.getHorizontalFacing();
            // face murale regardée de front : on monte un pilier plutôt que de
            // tirer une ligne DANS le mur (comportement documenté, prévisible)
            dir = (h == face.getOpposite()) ? Direction.UP : h;
        }
        BlockPos p = anchor.offset(face);
        int len = Math.min(MAX_BLOCKS, size * 2);
        for (int i = 0; i < len; i++) {
            if (!world.getBlockState(p).isReplaceable()) break;
            out.add(p);
            p = p.offset(dir);
        }
    }

    /** MUR : carré {@code taille × taille} dans le plan de la face visée. */
    private static void wall(World world, PlayerEntity player, BlockPos anchor, Direction face,
                             int size, List<BlockPos> out) {
        Direction u, v;
        if (face.getAxis().isVertical()) {
            u = player == null ? Direction.NORTH : player.getHorizontalFacing();
            v = u.rotateYClockwise();
        } else {
            u = Direction.UP;
            v = face.rotateYClockwise();
        }
        BlockPos origin = anchor.offset(face);
        int half = size / 2;
        for (int i = 0; i < size && out.size() < MAX_BLOCKS; i++) {
            for (int j = 0; j < size && out.size() < MAX_BLOCKS; j++) {
                BlockPos p = origin.offset(u, i).offset(v, j - half);
                if (world.getBlockState(p).isReplaceable()) out.add(p);
            }
        }
    }

    /**
     * REMPLISSAGE D'UNE ZONE PLATE : comble les trous du plancher/pont visé.
     * BFS dans le PLAN de l'ancre (même niveau), sur les emplacements libres
     * qui touchent au moins un bloc plein du même plan.
     */
    private static void fill(World world, BlockPos anchor, Direction face, int size, List<BlockPos> out) {
        Direction[] axes = planeAxes(face);
        int radius = size * 2;
        Set<BlockPos> seen = new HashSet<>();
        Deque<BlockPos> queue = new ArrayDeque<>();
        seen.add(anchor);
        queue.add(anchor);

        while (!queue.isEmpty() && out.size() < MAX_BLOCKS) {
            BlockPos p = queue.poll();
            boolean hole = world.getBlockState(p).isReplaceable();
            if (hole) out.add(p);
            for (Direction d : axes) {
                BlockPos n = p.offset(d);
                if (Math.abs(n.getX() - anchor.getX()) > radius
                        || Math.abs(n.getY() - anchor.getY()) > radius
                        || Math.abs(n.getZ() - anchor.getZ()) > radius) continue;
                if (seen.add(n)) queue.add(n);
            }
        }
    }

    /** les 4 directions du plan perpendiculaire à {@code face}. */
    private static Direction[] planeAxes(Direction face) {
        if (face.getAxis().isVertical()) {
            return new Direction[]{Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};
        }
        Direction side = face.rotateYClockwise();
        return new Direction[]{Direction.UP, Direction.DOWN, side, side.getOpposite()};
    }

    /** matériau posé : le bloc VISÉ (pas de sélecteur, pas de GUI — on copie). */
    public static Block material(World world, BlockPos anchor) {
        return world.getBlockState(anchor).getBlock();
    }

    // ══════════════════════════════════════════════════════════════════
    // PROTECTIONS — revérifiées côté serveur pour CHAQUE position
    // ══════════════════════════════════════════════════════════════════

    /** blocs qu'on ne clone ni ne casse jamais (indestructibles / conteneurs). */
    private static boolean blacklisted(BlockState st) {
        Block b = st.getBlock();
        return st.isAir()
                || b == Blocks.BEDROCK || b == Blocks.BARRIER || b == Blocks.END_PORTAL_FRAME
                || b == Blocks.COMMAND_BLOCK || b == Blocks.STRUCTURE_BLOCK
                || b == Blocks.OBSIDIAN || b == Blocks.SPAWNER
                || b instanceof net.minecraft.block.BlockWithEntity;
    }

    /**
     * Vrai si {@code pos} est modifiable par ce joueur : dans la bordure du
     * monde (les mondes-radeau en ont une, proportionnelle au temps de jeu),
     * dans les limites de construction, hors zone protégée vanilla, et pas au
     * ras du spawn de la Haute Mer.
     */
    public static boolean canBuildAt(World world, PlayerEntity player, BlockPos pos) {
        if (!world.isInBuildLimit(pos)) return false;
        if (!world.getWorldBorder().contains(pos)) return false;
        if (!world.canPlayerModifyAt(player, pos)) return false;
        // ponton d'arrivée de la Haute Mer : intouchable (sinon on peut noyer
        // le point de spawn de tout le serveur avec une seule action)
        if (world.getRegistryKey() == Rafts.HAUTEMER
                && pos.isWithinDistance(Spawn.SPAWN_POS, 20)) return false;
        return true;
    }

    // ══════════════════════════════════════════════════════════════════
    // EXÉCUTION SERVEUR
    // ══════════════════════════════════════════════════════════════════

    /** applique l'action de la baguette. Renvoie le nombre de blocs traités. */
    public static int apply(ServerPlayerEntity pl, ItemStack wand, BlockPos anchor, Direction face) {
        ServerWorld world = pl.getServerWorld();
        // ── portée : le client peut mentir sur la cible, pas sur la distance
        if (Vec3d.ofCenter(anchor).distanceTo(pl.getEyePos()) > MAX_REACH + 1.0) {
            actionbar(pl, Text.translatable("harbor.wand.msg.far"));
            return 0;
        }
        BlockState baseState = world.getBlockState(anchor);
        if (blacklisted(baseState)) {
            actionbar(pl, Text.translatable("harbor.wand.msg.material"));
            return 0;
        }
        int mode = mode(wand), size = size(wand);
        List<BlockPos> plan = plan(world, pl, anchor, face, mode, size);
        if (plan.isEmpty()) {
            actionbar(pl, Text.translatable("harbor.wand.msg.empty"));
            return 0;
        }

        return mode == MODE_REMOVE
                ? remove(pl, world, plan)
                : place(pl, world, baseState.getBlock(), plan);
    }

    private static int place(ServerPlayerEntity pl, ServerWorld world, Block block, List<BlockPos> plan) {
        Item item = block.asItem();
        if (item == net.minecraft.item.Items.AIR) {
            actionbar(pl, Text.translatable("harbor.wand.msg.material"));
            return 0;
        }
        boolean free = pl.isCreative();
        int stock = free ? MAX_BLOCKS : count(pl, item);
        if (stock <= 0) {
            actionbar(pl, Text.translatable("harbor.wand.msg.stock", item.getName().getString()));
            return 0;
        }
        BlockState st = block.getDefaultState();
        int done = 0;
        for (BlockPos p : plan) {
            if (done >= stock || done >= MAX_BLOCKS) break;
            if (!canBuildAt(world, pl, p)) continue;
            if (!world.getBlockState(p).isReplaceable()) continue;
            if (!st.canPlaceAt(world, p)) continue;
            if (!world.setBlockState(p, st, Block.NOTIFY_ALL)) continue;
            done++;
        }
        if (done > 0) {
            if (!free) consume(pl, item, done);
            world.playSound(null, plan.get(0), st.getSoundGroup().getPlaceSound(),
                    SoundCategory.BLOCKS, 1f, 0.9f);
            actionbar(pl, Text.translatable("harbor.wand.msg.placed", done, item.getName()));
        } else {
            actionbar(pl, Text.translatable("harbor.wand.msg.blocked"));
        }
        return done;
    }

    private static int remove(ServerPlayerEntity pl, ServerWorld world, List<BlockPos> plan) {
        int done = 0;
        Item last = null;
        for (BlockPos p : plan) {
            if (done >= MAX_BLOCKS) break;
            BlockState st = world.getBlockState(p);
            if (blacklisted(st)) continue;
            if (!canBuildAt(world, pl, p)) continue;
            Item drop = st.getBlock().asItem();
            world.setBlockState(p, Blocks.AIR.getDefaultState(), Block.NOTIFY_ALL);
            if (drop != net.minecraft.item.Items.AIR && !pl.isCreative()) {
                // les blocs REVIENNENT dans l'inventaire (le mode « annuler »)
                pl.getInventory().offerOrDrop(new ItemStack(drop));
                last = drop;
            }
            done++;
        }
        if (done > 0) {
            world.playSound(null, plan.get(0), SoundEvents.BLOCK_WOOD_BREAK, SoundCategory.BLOCKS, 1f, 1.1f);
            actionbar(pl, Text.translatable("harbor.wand.msg.removed", done,
                    last == null ? Text.empty() : last.getName()));
        } else {
            actionbar(pl, Text.translatable("harbor.wand.msg.blocked"));
        }
        return done;
    }

    /** total d'un item dans l'inventaire principal (hors armure/offhand). */
    private static int count(PlayerEntity pl, Item item) {
        int n = 0;
        for (int i = 0; i < pl.getInventory().size(); i++) {
            ItemStack s = pl.getInventory().getStack(i);
            if (s.getItem() == item) n += s.getCount();
        }
        return n;
    }

    private static void consume(PlayerEntity pl, Item item, int amount) {
        for (int i = 0; i < pl.getInventory().size() && amount > 0; i++) {
            ItemStack s = pl.getInventory().getStack(i);
            if (s.getItem() != item) continue;
            int take = Math.min(amount, s.getCount());
            s.decrement(take);
            amount -= take;
        }
    }

    private static void actionbar(ServerPlayerEntity pl, Text t) { pl.sendMessage(t, true); }

    // ══════════════════════════════════════════════════════════════════
    // RÉGLAGES (mode / taille) — toujours appliqués côté serveur
    // ══════════════════════════════════════════════════════════════════

    public static void cycleMode(ServerPlayerEntity pl, int dir) {
        ItemStack st = held(pl);
        if (st == null) return;
        int m = Math.floorMod(mode(st) + (dir >= 0 ? 1 : -1), MODE_COUNT);
        store(st, m, size(st));
        feedback(pl, st);
    }

    public static void cycleSize(ServerPlayerEntity pl, int dir) {
        ItemStack st = held(pl);
        if (st == null) return;
        int s = size(st) + (dir >= 0 ? 1 : -1);
        if (s > MAX_SIZE) s = MIN_SIZE;
        if (s < MIN_SIZE) s = MAX_SIZE;
        store(st, mode(st), s);
        feedback(pl, st);
    }

    private static void feedback(ServerPlayerEntity pl, ItemStack st) {
        pl.sendMessage(Text.translatable("harbor.wand.msg.mode",
                Text.translatable(modeKey(mode(st))), size(st)), true);
        pl.getServerWorld().playSound(null, pl.getBlockPos(), SoundEvents.UI_BUTTON_CLICK.value(),
                SoundCategory.PLAYERS, 0.4f, 1.5f);
    }

    /** la baguette tenue (main principale d'abord), ou null. */
    private static ItemStack held(ServerPlayerEntity pl) {
        if (pl.getMainHandStack().getItem() == WAND) return pl.getMainHandStack();
        if (pl.getOffHandStack().getItem() == WAND) return pl.getOffHandStack();
        return null;
    }

    // ══════════════════════════════════════════════════════════════════
    // INIT
    // ══════════════════════════════════════════════════════════════════

    public static void init() {
        WAND = Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, "mason_wand"),
                new MasonWandItem(new Item.Settings().maxCount(1).fireproof()));

        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"))).register(e -> e.add(WAND));

        PayloadTypeRegistry.playC2S().register(WandModePayload.ID, WandModePayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(WandModePayload.ID, (payload, ctx) ->
                ctx.server().execute(() -> {
                    if (payload.op() == WandModePayload.OP_SIZE) cycleSize(ctx.player(), payload.dir());
                    else cycleMode(ctx.player(), payload.dir());
                }));

        // clic GAUCHE avec la baguette = change la TAILLE, sans casser le bloc
        AttackBlockCallback.EVENT.register((player, world, hand, pos, direction) -> {
            if (world.isClient) return ActionResult.PASS;
            if (!(player instanceof ServerPlayerEntity pl)) return ActionResult.PASS;
            if (pl.getStackInHand(hand).getItem() != WAND) return ActionResult.PASS;
            cycleSize(pl, 1);
            return ActionResult.FAIL;   // annule la casse
        });
    }
}
