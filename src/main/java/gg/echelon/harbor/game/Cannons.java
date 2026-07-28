package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.block.CannonBlockEntity;
import gg.echelon.harbor.entity.CannonballEntity;
import gg.echelon.harbor.network.CannonActionPayload;
import gg.echelon.harbor.network.CannonAimPayload;
import gg.echelon.harbor.network.CannonUiPayload;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.block.BlockState;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * ARTILLERIE DE BORD — visée libre, soute à munitions, GUI de canon.
 *
 * <h3>Avant / après</h3>
 * L'ancien canon tirait un boulet unique, dans un angle qu'on réglait au clic
 * droit par crans de 15°, et son explosion cassait les blocs sans le moindre
 * garde-fou (donc : le radeau du joueur). Désormais :
 * <ul>
 *   <li><b>Poste de tir</b> : clic droit main vide → le joueur « monte » au
 *       canon ; sa souris devient la visée (cap + élévation), le client affiche
 *       la parabole. Re-clic droit = FEU, ⇧ = quitter le poste.</li>
 *   <li><b>5 munitions</b> ({@link #AMMO_ROUND} … {@link #AMMO_SHELL}), chacune
 *       avec sa vitesse, ses dégâts, son rayon et son temps de rechargement.</li>
 *   <li><b>Rechargement lent</b> : {@link #RELOAD}, 4 à 8 s selon la munition —
 *       le canon est une arme de position, pas un fusil.</li>
 *   <li><b>Anti-sabordage</b> : {@link #canBreakBlocks} interdit toute casse de
 *       bloc dans un monde-radeau privé et autour du spawn. Seul l'obus
 *       explosif casse quoi que ce soit, et seulement en mer partagée.</li>
 * </ul>
 */
public final class Cannons {

    private Cannons() {}

    // ── types de munitions ─────────────────────────────────────────────
    public static final int AMMO_ROUND = 0;   // boulet standard
    public static final int AMMO_CHAIN = 1;   // boulet chaîné (zone + ralentissement)
    public static final int AMMO_FIRE = 2;    // boulet incendiaire
    public static final int AMMO_GRAPE = 3;   // mitraille (gerbe, courte portée)
    public static final int AMMO_SHELL = 4;   // obus explosif (rare, casse des blocs)
    public static final int AMMO_COUNT = 5;

    public static final String[] AMMO_IDS = {
            "shot_round", "shot_chain", "shot_fire", "shot_grape", "shot_shell"};

    /** vitesse initiale (blocs/tick) — la mitraille part mou et court. */
    public static final double[] POWER = {1.90, 1.60, 1.80, 1.45, 1.70};
    /** dégâts au contact direct. */
    public static final float[] DIRECT = {10f, 7f, 8f, 3f, 14f};
    /** rayon de déflagration (0 = pas de zone). */
    public static final double[] BLAST_R = {2.2, 3.6, 2.6, 0.0, 4.5};
    /** dégâts au centre de la déflagration (dégressifs jusqu'au bord). */
    public static final float[] BLAST_D = {6f, 5f, 6f, 0f, 12f};
    /** rechargement en ticks (20 = 1 s). */
    public static final int[] RELOAD = {100, 120, 110, 80, 160};
    /** clés de lang des noms de munitions. */
    public static final String[] NAME_KEY = {
            "item.harbor.shot_round", "item.harbor.shot_chain", "item.harbor.shot_fire",
            "item.harbor.shot_grape", "item.harbor.shot_shell"};

    /** nombre de plombs crachés par une charge de mitraille. */
    public static final int GRAPE_PELLETS = 8;

    /** capacité de la soute, par type. */
    public static final int MAX_PER_TYPE = 16;
    /** capacité en poudre (1 charge consommée par tir). */
    public static final int MAX_POWDER = 32;
    /** distance max entre le canonnier et sa pièce. */
    public static final double POST_RANGE = 4.0;

    // ── physique du boulet (PARTAGÉE avec l'aperçu de trajectoire client) ──
    /** gravité par tick — doit rester égale à {@code CannonballEntity#getGravity}. */
    public static final double GRAVITY = 0.055;
    /** traînée par tick, identique à {@code ThrownEntity} hors de l'eau. */
    public static final double DRAG = 0.99;

    public static Item[] AMMO_ITEMS = new Item[AMMO_COUNT];

    /** joueurs actuellement au poste de tir → position de leur canon. */
    private static final Map<UUID, BlockPos> POSTS = new HashMap<>();

    // ══════════════════════════════════════════════════════════════════
    // BALISTIQUE — même code des deux côtés, l'aperçu ne peut pas mentir
    // ══════════════════════════════════════════════════════════════════

    /** vecteur unitaire du tube pour un cap/élévation donnés. */
    public static Vec3d direction(float yawDeg, float pitchDeg) {
        float yawRad = yawDeg * MathHelper.RADIANS_PER_DEGREE;
        float pitchRad = pitchDeg * MathHelper.RADIANS_PER_DEGREE;
        double cosP = MathHelper.cos(pitchRad), sinP = MathHelper.sin(pitchRad);
        return new Vec3d(-MathHelper.sin(yawRad) * cosP, sinP, MathHelper.cos(yawRad) * cosP);
    }

    /** point de sortie du tube (bouche), en coordonnées monde. */
    public static Vec3d muzzle(BlockPos pos, float yawDeg, float pitchDeg) {
        Vec3d d = direction(yawDeg, pitchDeg);
        return Vec3d.ofCenter(pos).add(d.x * 1.0, 0.35 + d.y * 0.9, d.z * 1.0);
    }

    /**
     * Parabole prévisionnelle : reproduit EXACTEMENT l'intégration de
     * {@code ThrownEntity#tick} (pos += v ; v *= 0.99 ; v.y −= g). S'arrête au
     * premier bloc plein ou à la surface d'un fluide.
     */
    public static List<Vec3d> trajectory(World world, BlockPos cannon, float yaw, float pitch,
                                         int type, int maxSteps) {
        List<Vec3d> pts = new ArrayList<>(maxSteps);
        Vec3d p = muzzle(cannon, yaw, pitch);
        Vec3d v = direction(yaw, pitch).multiply(POWER[clampType(type)]);
        BlockPos.Mutable bp = new BlockPos.Mutable();
        for (int i = 0; i < maxSteps; i++) {
            p = p.add(v);
            v = v.multiply(DRAG);
            v = new Vec3d(v.x, v.y - GRAVITY, v.z);
            pts.add(p);
            bp.set(MathHelper.floor(p.x), MathHelper.floor(p.y), MathHelper.floor(p.z));
            if (!world.isInBuildLimit(bp)) break;
            BlockState st = world.getBlockState(bp);
            if (!st.getFluidState().isEmpty()) break;
            if (!st.isReplaceable()) break;
        }
        return pts;
    }

    /** portée estimée (distance horizontale bouche → point de chute), en blocs. */
    public static int estimatedRange(World world, BlockPos cannon, float yaw, float pitch, int type) {
        List<Vec3d> t = trajectory(world, cannon, yaw, pitch, type, 200);
        if (t.isEmpty()) return 0;
        Vec3d m = muzzle(cannon, yaw, pitch), e = t.get(t.size() - 1);
        double dx = e.x - m.x, dz = e.z - m.z;
        return (int) Math.round(Math.sqrt(dx * dx + dz * dz));
    }

    public static int clampType(int t) { return Math.max(0, Math.min(AMMO_COUNT - 1, t)); }

    /** index du type pour un item de munition, ou −1. */
    public static int typeOf(Item item) {
        for (int i = 0; i < AMMO_COUNT; i++) if (AMMO_ITEMS[i] == item) return i;
        return -1;
    }

    // ══════════════════════════════════════════════════════════════════
    // ANTI-SABORDAGE : où un boulet a-t-il le droit de casser des blocs ?
    // ══════════════════════════════════════════════════════════════════

    /**
     * Faux dans un monde-radeau privé ({@code harbor:raft/<uuid>}) et autour du
     * spawn de la Haute Mer. Autrement dit : <b>un canon ne peut pas couler le
     * radeau sur lequel il est posé</b>, ni raser le ponton d'arrivée. En mer
     * partagée, seul l'obus explosif casse — c'est le PvP naval assumé.
     */
    public static boolean canBreakBlocks(ServerWorld world, BlockPos pos) {
        Identifier id = world.getRegistryKey().getValue();
        if (id.getNamespace().equals("harbor") && id.getPath().startsWith("raft/")) return false;
        if (world.getRegistryKey() == Rafts.HAUTEMER && pos.isWithinDistance(Spawn.SPAWN_POS, 48)) return false;
        return world.getWorldBorder().contains(pos);
    }

    // ══════════════════════════════════════════════════════════════════
    // POSTE DE TIR
    // ══════════════════════════════════════════════════════════════════

    public static boolean isManning(ServerPlayerEntity pl, BlockPos pos) {
        return pos.equals(POSTS.get(pl.getUuid()));
    }

    public static BlockPos post(ServerPlayerEntity pl) { return POSTS.get(pl.getUuid()); }

    public static void takePost(ServerPlayerEntity pl, BlockPos pos) {
        POSTS.put(pl.getUuid(), pos.toImmutable());
        pl.sendMessage(Text.translatable("harbor.cannon.msg.post"), true);
        sync(pl, pos, CannonUiPayload.MODE_MAN_ON);
    }

    public static void leavePost(ServerPlayerEntity pl) {
        BlockPos p = POSTS.remove(pl.getUuid());
        if (p == null) return;
        pl.sendMessage(Text.translatable("harbor.cannon.msg.leave"), true);
        sync(pl, p, CannonUiPayload.MODE_MAN_OFF);
    }

    /** le canon tenu par ce joueur, s'il est toujours à portée. */
    private static CannonBlockEntity manned(ServerPlayerEntity pl) {
        BlockPos p = POSTS.get(pl.getUuid());
        if (p == null) return null;
        if (!pl.getBlockPos().isWithinDistance(p, POST_RANGE + 2)) { leavePost(pl); return null; }
        return pl.getServerWorld().getBlockEntity(p) instanceof CannonBlockEntity be ? be : null;
    }

    // ══════════════════════════════════════════════════════════════════
    // SYNCHRO D'ÉTAT (S2C)
    // ══════════════════════════════════════════════════════════════════

    public static void sync(ServerPlayerEntity pl, BlockPos pos, byte mode) {
        if (!(pl.getServerWorld().getBlockEntity(pos) instanceof CannonBlockEntity be)) {
            ServerPlayNetworking.send(pl, new CannonUiPayload(CannonUiPayload.MODE_MAN_OFF, pos,
                    new int[AMMO_COUNT], 0, 0, 0f, 0f, 0, 0));
            return;
        }
        ServerPlayNetworking.send(pl, new CannonUiPayload(mode, pos, be.ammo().clone(),
                be.selected(), be.powder(), be.getYaw(), be.getPitch(), be.reloadLeft(),
                estimatedRange(pl.getServerWorld(), pos, be.getYaw(), be.getPitch(), be.selected())));
    }

    /** ouvre la GUI de soute : rattache aussi le joueur à CE canon (les actions
     *  de l'écran ne peuvent donc viser aucune autre pièce). */
    public static void openGui(ServerPlayerEntity pl, BlockPos pos) {
        POSTS.put(pl.getUuid(), pos.toImmutable());
        sync(pl, pos, CannonUiPayload.MODE_OPEN);
    }

    // ══════════════════════════════════════════════════════════════════
    // ACTIONS (C2S) — tout est revérifié ici, le client ne décide de rien
    // ══════════════════════════════════════════════════════════════════

    private static void handle(ServerPlayerEntity pl, byte op, byte arg, int extra) {
        if (pl == null) return;
        if (op == CannonActionPayload.OP_LEAVE) { leavePost(pl); return; }
        // TOUTE opération vise le canon auquel le joueur est rattaché (poste de
        // tir ou GUI ouverte) — jamais une position envoyée par le client.
        BlockPos pos = POSTS.get(pl.getUuid());
        if (pos == null) return;
        if (!pl.getBlockPos().isWithinDistance(pos, POST_RANGE + 3)) { leavePost(pl); return; }
        if (!(pl.getServerWorld().getBlockEntity(pos) instanceof CannonBlockEntity be)) {
            leavePost(pl);
            return;
        }
        switch (op) {
            case CannonActionPayload.OP_SELECT -> { be.setSelected(extra); sync(pl, pos, CannonUiPayload.MODE_STATE); }
            case CannonActionPayload.OP_CYCLE_AMMO -> {
                int t = Math.floorMod(be.selected() + (arg >= 0 ? 1 : -1), AMMO_COUNT);
                be.setSelected(t);
                pl.sendMessage(Text.translatable("harbor.cannon.msg.ammo",
                        Text.translatable(NAME_KEY[t]), be.ammo(t)), true);
                sync(pl, pos, CannonUiPayload.MODE_STATE);
            }
            case CannonActionPayload.OP_LOAD -> { load(pl, be, clampType(extra)); sync(pl, pos, CannonUiPayload.MODE_STATE); }
            case CannonActionPayload.OP_UNLOAD -> { unload(pl, be, clampType(extra)); sync(pl, pos, CannonUiPayload.MODE_STATE); }
            case CannonActionPayload.OP_POWDER -> { loadPowder(pl, be); sync(pl, pos, CannonUiPayload.MODE_STATE); }
            case CannonActionPayload.OP_FIRE -> { fire(pl, be, pos); sync(pl, pos, CannonUiPayload.MODE_STATE); }
            default -> sync(pl, pos, CannonUiPayload.MODE_STATE);
        }
    }

    /** range TOUTES les munitions de ce type trouvées dans l'inventaire. */
    private static void load(ServerPlayerEntity pl, CannonBlockEntity be, int type) {
        Item item = AMMO_ITEMS[type];
        int moved = 0;
        for (int i = 0; i < pl.getInventory().size(); i++) {
            ItemStack s = pl.getInventory().getStack(i);
            if (s.getItem() != item) continue;
            int put = be.addAmmo(type, s.getCount());
            s.decrement(put);
            moved += put;
            if (be.ammo(type) >= MAX_PER_TYPE) break;
        }
        pl.sendMessage(moved > 0
                ? Text.translatable("harbor.cannon.msg.loaded", moved, Text.translatable(NAME_KEY[type]))
                : Text.translatable("harbor.cannon.msg.noammo", Text.translatable(NAME_KEY[type])), true);
    }

    private static void unload(ServerPlayerEntity pl, CannonBlockEntity be, int type) {
        int got = be.takeAmmo(type, MAX_PER_TYPE);
        if (got <= 0) return;
        pl.getInventory().offerOrDrop(new ItemStack(AMMO_ITEMS[type], got));
        pl.sendMessage(Text.translatable("harbor.cannon.msg.unloaded", got,
                Text.translatable(NAME_KEY[type])), true);
    }

    private static void loadPowder(ServerPlayerEntity pl, CannonBlockEntity be) {
        int moved = 0;
        for (int i = 0; i < pl.getInventory().size(); i++) {
            ItemStack s = pl.getInventory().getStack(i);
            if (!s.isOf(Items.GUNPOWDER)) continue;
            int put = be.addPowder(s.getCount());
            s.decrement(put);
            moved += put;
            if (be.powder() >= MAX_POWDER) break;
        }
        pl.sendMessage(Text.translatable("harbor.cannon.msg.powder", moved, be.powder()), true);
    }

    // ══════════════════════════════════════════════════════════════════
    // TIR
    // ══════════════════════════════════════════════════════════════════

    public static void fire(ServerPlayerEntity pl, CannonBlockEntity be, BlockPos pos) {
        ServerWorld world = pl.getServerWorld();
        int left = be.reloadLeft();
        if (left > 0) {
            pl.sendMessage(Text.translatable("harbor.cannon.msg.reloading", left / 20 + 1), true);
            return;
        }
        int type = be.selected();
        if (be.ammo(type) <= 0) {
            pl.sendMessage(Text.translatable("harbor.cannon.msg.empty",
                    Text.translatable(NAME_KEY[type])), true);
            return;
        }
        if (be.powder() <= 0) {
            pl.sendMessage(Text.translatable("harbor.cannon.msg.nopowder"), true);
            return;
        }
        be.takeAmmo(type, 1);
        be.takePowder(1);
        be.startReload(RELOAD[type]);

        float yaw = be.getYaw(), pitch = be.getPitch();
        Vec3d dir = direction(yaw, pitch);
        Vec3d m = muzzle(pos, yaw, pitch);
        int shots = type == AMMO_GRAPE ? GRAPE_PELLETS : 1;
        for (int i = 0; i < shots; i++) {
            Vec3d v = dir.multiply(POWER[type]);
            if (shots > 1) {   // gerbe : dispersion conique
                v = v.add((world.random.nextDouble() - 0.5) * 0.26,
                        (world.random.nextDouble() - 0.5) * 0.18,
                        (world.random.nextDouble() - 0.5) * 0.26);
            }
            CannonballEntity ball = new CannonballEntity(Harbor.CANNONBALL, world);
            ball.setOwner(pl);
            ball.setAmmoType(type);
            ball.setPosition(m);
            ball.setVelocity(v.x, v.y, v.z);
            world.spawnEntity(ball);
        }

        world.spawnParticles(ParticleTypes.LARGE_SMOKE, m.x, m.y, m.z, 18, 0.25, 0.2, 0.25, 0.05);
        world.spawnParticles(ParticleTypes.FLAME, m.x, m.y, m.z, 10, 0.12, 0.12, 0.12, 0.06);
        world.spawnParticles(ParticleTypes.FLASH, m.x, m.y, m.z, 1, 0, 0, 0, 0);
        world.playSound(null, pos, SoundEvents.ENTITY_GENERIC_EXPLODE.value(), SoundCategory.BLOCKS, 1.4f, 0.7f);
        world.playSound(null, pos, SoundEvents.BLOCK_PISTON_EXTEND, SoundCategory.BLOCKS, 1f, 0.4f);
    }

    // ══════════════════════════════════════════════════════════════════
    // INIT
    // ══════════════════════════════════════════════════════════════════

    public static void init() {
        for (int i = 0; i < AMMO_COUNT; i++) {
            AMMO_ITEMS[i] = Registry.register(Registries.ITEM,
                    Identifier.of(Harbor.MOD_ID, AMMO_IDS[i]),
                    new Item(new Item.Settings().maxCount(16)));
        }
        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"))).register(e -> {
            for (Item it : AMMO_ITEMS) e.add(it);
        });

        PayloadTypeRegistry.playS2C().register(CannonUiPayload.ID, CannonUiPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(CannonActionPayload.ID, CannonActionPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(CannonAimPayload.ID, CannonAimPayload.CODEC);

        ServerPlayNetworking.registerGlobalReceiver(CannonActionPayload.ID, (payload, ctx) ->
                ctx.server().execute(() -> handle(ctx.player(), payload.op(), payload.arg(), payload.extra())));

        // VISÉE LIBRE : le client pousse son cap/élévation, le serveur les
        // BORNE et les applique. Un client qui triche ne peut que viser ce
        // qu'un joueur légitime pourrait viser depuis le même poste.
        ServerPlayNetworking.registerGlobalReceiver(CannonAimPayload.ID, (payload, ctx) ->
                ctx.server().execute(() -> {
                    ServerPlayerEntity pl = ctx.player();
                    CannonBlockEntity be = manned(pl);
                    if (be == null) return;
                    // l'élévation du canon = l'inverse du pitch écran (regarder
                    // en l'air lève le tube), bornée par le berceau de la pièce
                    be.aim(payload.yaw(), MathHelper.clamp(-payload.pitch(),
                            CannonBlockEntity.PITCH_MIN, CannonBlockEntity.PITCH_MAX));
                }));

        ServerPlayConnectionEvents.DISCONNECT.register((handler, srv) ->
                POSTS.remove(handler.player.getUuid()));

        // le canon ne sert à rien sans son bloc : garde-fou de cohérence
        if (HarborBlocks.CANNON == null) {
            Harbor.LOGGER.warn("Harbor — Cannons.init() appelé avant HarborBlocks.init()");
        }
    }
}
