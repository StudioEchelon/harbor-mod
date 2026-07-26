package gg.echelon.harbor.entity;

import net.minecraft.block.BlockState;
import net.minecraft.util.collection.DefaultedList;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.MovementType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.inventory.Inventories;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtHelper;
import net.minecraft.nbt.NbtList;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.SimpleNamedScreenHandlerFactory;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Heightmap;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * RAFT-ENTITÉ : pendant la navigation, les blocs du raft quittent le monde et
 * sont portés par cette entité qui GLISSE en continu (mouvement smooth,
 * interpolé côté client — zéro update de bloc, zéro lag). Le pilote s'assoit
 * dessus, le raft suit son regard. Sneak (descendre) ou obstacle → ANCRE :
 * les blocs se reposent dans le monde, coffres intacts.
 */
public class RaftEntity extends Entity {

    // structure portée (serveur : états + NBT COMPLET des BlockEntities ;
    // répliquée au client via payload)
    public final List<BlockPos> rel = new ArrayList<>();
    public final List<BlockState> states = new ArrayList<>();
    public final Map<BlockPos, NbtCompound> beNbt = new HashMap<>();

    /**
     * index position locale → indice dans {@link #rel} / {@link #states}.
     * Sans lui, chaque {@code rel.indexOf(...)} / {@code rel.contains(...)}
     * est un O(n) — anodin à 500 blocs, ruineux à 4000 quand c'est appelé à
     * chaque clic/raycast.
     */
    private final Map<BlockPos, Integer> index = new HashMap<>();

    private float heading;
    /** manœuvre d'ancrage en cours (pose étalée) : on ne tick plus, on ne réancre pas. */
    private boolean anchoring = false;
    private double cachedRadius = -1;
    private Vec3d helmSeat = null;   // siège du pilote (repère local du raft)
    public java.util.UUID owner = null;

    public RaftEntity(EntityType<?> type, World world) {
        super(type, world);
        this.noClip = true;   // la mer est à nous ; la collision = sonde manuelle
    }

    /** rayon SYNCHRONISÉ serveur→client : la hitbox-plateforme (getDimensions)
     *  doit être identique des deux côtés — le mouvement du joueur est calculé
     *  côté client, sans ça il passe à travers le pont (box par défaut 3×1). */
    private static final net.minecraft.entity.data.TrackedData<Float> TRACKED_RADIUS =
            net.minecraft.entity.data.DataTracker.registerData(RaftEntity.class,
                    net.minecraft.entity.data.TrackedDataHandlerRegistry.FLOAT);

    @Override
    protected void initDataTracker(net.minecraft.entity.data.DataTracker.Builder builder) {
        builder.add(TRACKED_RADIUS, 1f);
    }

    @Override
    public void onTrackedDataSet(net.minecraft.entity.data.TrackedData<?> data) {
        super.onTrackedDataSet(data);
        if (TRACKED_RADIUS.equals(data)) calculateDimensions();
    }

    public void setup(List<BlockPos> relPos, List<BlockState> st, Map<BlockPos, NbtCompound> bes, float yaw) {
        rel.addAll(relPos);
        states.addAll(st);
        beNbt.putAll(bes);
        reindex();
        heading = yaw;
        setYaw(yaw);
        computeHelmSeat();
        cachedRadius = -1;
        getDataTracker().set(TRACKED_RADIUS, (float) radius());
        calculateDimensions();
    }

    /** reconstruit l'index (après un chargement NBT ou une casse de bloc). */
    private void reindex() {
        index.clear();
        for (int i = 0; i < rel.size(); i++) index.put(rel.get(i), i);
    }

    /** indice d'une cellule locale, ou -1. O(1). */
    public int indexOfCell(BlockPos local) {
        Integer i = index.get(local);
        return i == null ? -1 : i;
    }

    /** poste de pilotage : derrière le gouvernail s'il y en a un. */
    private void computeHelmSeat() {
        helmSeat = null;
        for (int i = 0; i < states.size(); i++) {
            if (states.get(i).getBlock() instanceof gg.echelon.harbor.block.HelmBlock) {
                var hp = rel.get(i);
                var facing = states.get(i).get(net.minecraft.state.property.Properties.HORIZONTAL_FACING);
                helmSeat = new Vec3d(hp.getX() - facing.getOffsetX() * 0.85,
                        hp.getY(), hp.getZ() - facing.getOffsetZ() * 0.85);
                break;
            }
        }
    }

    private Vec3d rotLocal(Vec3d v, float yawDeg) {
        double r = Math.toRadians(yawDeg);
        double c = Math.cos(r), s = Math.sin(r);
        return new Vec3d(v.x * c - v.z * s, v.y, v.x * s + v.z * c);
    }

    /** rayon horizontal max de la structure (calculé une fois, pas 20×/s). */
    public double radius() {
        if (cachedRadius < 0) {
            double r = 1;
            for (BlockPos p : rel) r = Math.max(r, Math.hypot(p.getX(), p.getZ()));
            cachedRadius = r;
        }
        return cachedRadius;
    }

    @Override
    public void tick() {
        super.tick();
        if (getWorld().isClient || anchoring) return;   // manœuvre d'ancrage : le raft est figé
        ServerWorld world = (ServerWorld) getWorld();

        Entity pilot = getFirstPassenger();
        // LE VENT DÉCIDE : cap verrouillé sur la direction cardinale la plus
        // proche du vent (grille toujours droite → pose de blocs propre)
        Vec3d wind = DriftEntity.current(getWorld());
        float windYaw = (float) Math.toDegrees(MathHelper.atan2(-wind.x, wind.z));
        float cardinal = Math.round(windYaw / 90f) * 90f;
        if (MathHelper.wrapDegrees(cardinal - heading) != 0) {
            heading = cardinal;
            getWorld().playSound(null, getBlockPos(), SoundEvents.ITEM_ELYTRA_FLYING,
                    SoundCategory.AMBIENT, 0.3f, 1.5f);
            for (ServerPlayerEntity pl : world.getPlayers()) {
                if (pl.squaredDistanceTo(this) < 48 * 48) {
                    pl.sendMessage(Text.literal("§b⛵ Le vent tourne — cap "
                            + switch ((int) MathHelper.wrapDegrees(cardinal)) {
                                case 0 -> "au SUD"; case 90, -270 -> "à l'OUEST";
                                case 180, -180 -> "au NORD"; default -> "à l'EST";
                            }), true);
                }
            }
        }
        setYaw(heading);
        double rad = Math.toRadians(heading);
        Vec3d dir = new Vec3d(-Math.sin(rad), 0, Math.cos(rad));

        // collé à la surface de l'eau
        int surf = world.getTopY(Heightmap.Type.MOTION_BLOCKING, getBlockPos().getX(), getBlockPos().getZ());
        // le raft PREND la houle À 100 % : même formule que la nappe GPU → il
        // monte sur chaque vague, redescend dans les creux, grimpe les pentes
        // d'eau (collines de mer). L'inclinaison visuelle est côté client.
        double swell = gg.echelon.harbor.game.Waves.height(world, getX(), getZ());
        double targetY = surf - 0.05 + swell;
        // montée bridée (on grimpe une pente d'eau), mais CHUTE rapide : quand
        // le relief marin tombe (chute d'eau océanique), le raft plonge — et il
        // est INVINCIBLE en chute (fallDistance purgé, pareil pour l'équipage).
        double vy = MathHelper.clamp((targetY - getY()) * 0.30, -1.30, 0.60);
        this.fallDistance = 0f;
        if (this.age % 5 == 0) {
            double rr = radius() + 3;
            for (var pl2 : world.getPlayers()) {
                if (Math.abs(pl2.getX() - getX()) < rr && Math.abs(pl2.getZ() - getZ()) < rr
                        && pl2.getY() > getY() - 3 && pl2.getY() < getY() + 12) {
                    pl2.fallDistance = 0f;
                }
            }
        }

        // SONDE D'OBSTACLE : île droit devant ?
        double probe = radius() + 2.5;
        BlockPos ahead = BlockPos.ofFloored(getX() + dir.x * probe, surf - 0.5, getZ() + dir.z * probe);
        BlockPos ahead2 = ahead.up();
        boolean blocked = world.getBlockState(ahead).isSolidBlock(world, ahead)
                || world.getBlockState(ahead2).isSolidBlock(world, ahead2);
        if (blocked) {
            for (ServerPlayerEntity pl : world.getPlayers()) {
                if (pl.squaredDistanceTo(this) < 40 * 40) {
                    pl.sendMessage(Text.literal("§6⚓ TERRE EN VUE — le raft jette l'ancre !"), false);
                }
            }
            world.playSound(null, getBlockPos(), SoundEvents.BLOCK_ANVIL_LAND, SoundCategory.BLOCKS, 0.5f, 1.6f);
            anchor(pilot);
            return;
        }

        // ~1 b/s de base ; le palier de COQUE (Phase 3) module la vitesse de dérive
        double hull = gg.echelon.harbor.game.HullTiers.sailFactor(owner);
        setVelocity(dir.x * 0.05 * hull, vy, dir.z * 0.05 * hull);
        move(MovementType.SELF, getVelocity());

        // sillage
        if (this.age % 4 == 0) {
            double r2 = radius();
            world.spawnParticles(ParticleTypes.SPLASH,
                    getX() - dir.x * r2, surf + 0.7, getZ() - dir.z * r2, 4, 1.2, 0.1, 1.2, 0.05);
        }
    }

    /**
     * repose les blocs dans le monde à la position arrondie. Pattern
     * BlockSail.moveRaft : blocs porteurs D'ABORD, fragiles (cultures,
     * torches…) ensuite ; BlockEntities restaurés depuis leur NBT complet.
     */
    public void anchor(Entity pilot) {
        if (anchoring) return;
        anchoring = true;
        ServerWorld world = (ServerWorld) getWorld();
        // SNAP SUR LA GRILLE — ARRONDI IDENTIQUE À LA COLLISION.
        // 1) on recale l'entité sur la grille la plus proche (une seule source
        //    de vérité). Horizontal : au ½-bloc le plus proche (comme le centre
        //    de bloc). Vertical : à l'entier le plus proche (+0.5 = arrondi
        //    symétrique, l'ancien +0.2 tirait la structure vers le bas).
        setPosition(Math.floor(getX()) + 0.5,
                Math.floor(getY() + 0.5),
                Math.floor(getZ()) + 0.5);
        // 2) l'origin de pose est DÉRIVÉ de la position snappée avec EXACTEMENT
        //    l'arrondi de RaftCollisions (cube d'une cellule c : coin min à
        //    getX()+c.x-0.5, getZ()+c.z-0.5, bas à getY()+c.y). Les blocs réels
        //    posés à origin+rel occupent donc pile les cubes de collision — plus
        //    aucun décalage d'un demi/plein bloc entre le pont et la structure.
        BlockPos origin = BlockPos.ofFloored(getX() - 0.5, getY(), getZ() - 0.5);

        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < rel.size(); i++) order.add(i);
        order.sort(Comparator.comparingInt(i -> states.get(i).isSolid() ? 0 : 1));

        // POSE ÉTALÉE : porteurs d'abord, fragiles ensuite, ~512 blocs/tick.
        // Sur 4000 blocs on passe d'un pic monolithique à ~8 ticks.
        List<BlockPos> absPos = new ArrayList<>(order.size());
        List<BlockState> absStates = new ArrayList<>(order.size());
        Map<BlockPos, NbtCompound> absNbt = new HashMap<>();
        for (int i : order) {
            BlockPos p = origin.add(rel.get(i));
            absPos.add(p);
            absStates.add(states.get(i));
            NbtCompound nbt = beNbt.get(rel.get(i));
            if (nbt != null) absNbt.put(p, nbt);
        }
        final int total = absPos.size();
        gg.echelon.harbor.game.Sail.enqueuePlace(world, absPos, absStates, absNbt, () -> {
            int lost = 0;
            for (int i = 0; i < absPos.size(); i++) {
                if (!world.getBlockState(absPos.get(i)).equals(absStates.get(i))) lost++;
            }
            if (lost > 0) {
                gg.echelon.harbor.Harbor.LOGGER.warn("voile: {} bloc(s) non posés sur {} (terrain)", lost, total);
            }
            discard();
        });

        world.playSound(null, origin, SoundEvents.BLOCK_WOOD_PLACE, SoundCategory.BLOCKS, 1f, 0.8f);
        if (owner != null) gg.echelon.harbor.game.Rafts.setHome(owner, origin.up());
        if (pilot != null) pilot.stopRiding();
        // le pilote sur le pont, pas dans l'eau
        if (pilot != null) pilot.requestTeleport(origin.getX() + 0.5, origin.getY() + 1.2, origin.getZ() + 0.5);
    }

    @Override
    public ActionResult interact(PlayerEntity player, Hand hand) {
        if (!getWorld().isClient && getFirstPassenger() == null) {
            player.startRiding(this);
        }
        return ActionResult.SUCCESS;
    }

    @Override
    public Vec3d updatePassengerForDismount(net.minecraft.entity.LivingEntity passenger) {
        return new Vec3d(getX(), getY() + 1.6, getZ());
    }

    @Override
    protected void updatePassengerPosition(Entity passenger, PositionUpdater updater) {
        if (helmSeat != null) {
            Vec3d seat = rotLocal(helmSeat, getYaw());
            updater.accept(passenger, getX() + seat.x, getY() + helmSeat.y + 0.35, getZ() + seat.z);
        } else {
            updater.accept(passenger, getX(), getY() + 1.35, getZ());
        }
    }

    /** pose un bloc virtuel (édition en mer). */
    public boolean placeVirtual(BlockPos local, BlockState state) {
        if (rel.size() >= gg.echelon.harbor.game.Rafts.MAX_RAFT_BLOCKS || index.containsKey(local)) return false;
        // borne dure : les offsets voyagent en short dans le payload, et une
        // structure plus large que ça n'a plus aucun sens en mer.
        if (Math.abs(local.getX()) > 120 || Math.abs(local.getZ()) > 120 || Math.abs(local.getY()) > 120) return false;
        index.put(local, rel.size());
        rel.add(local);
        states.add(state);
        cachedRadius = -1;
        return true;
    }

    /** casse un bloc virtuel, renvoie son état (null si absent). */
    public BlockState breakVirtual(BlockPos local) {
        int idx = indexOfCell(local);
        if (idx < 0 || rel.size() <= 1) return null;
        BlockState st = states.remove(idx);
        rel.remove(idx);
        beNbt.remove(local);
        reindex();          // les indices suivants ont glissé
        cachedRadius = -1;
        return st;
    }

    // ── INTERACTION EN MER : coffres et planteurs restent utilisables ──

    /** clic droit sur une cellule virtuelle : coffre → écran branché sur le NBT embarqué. */
    public void interactVirtual(ServerPlayerEntity pl, BlockPos local) {
        int idx = indexOfCell(local);
        if (idx < 0) return;
        BlockState st = states.get(idx);

        // planteur : plant/récolte directement dans son NBT embarqué
        if (st.getBlock() instanceof gg.echelon.harbor.block.SeaPlanterBlock) {
            NbtCompound nbt = beNbt.computeIfAbsent(local, k -> new NbtCompound());
            gg.echelon.harbor.block.SeaPlanterBlock.interactNbt(pl, nbt);
            return;
        }

        NbtCompound nbt = beNbt.get(local);
        if (nbt == null || !nbt.contains("Items", NbtElement.LIST_TYPE)) return;   // pas un conteneur capturé

        // taille : plus grand slot du NBT, arrondi au multiple de 9 (27 par défaut)
        NbtList items = nbt.getList("Items", NbtElement.COMPOUND_TYPE);
        int size = 27;
        for (int i = 0; i < items.size(); i++) {
            size = Math.max(size, ((items.getCompound(i).getByte("Slot") & 255) / 9 + 1) * 9);
        }
        int rows = size / 9;

        DefaultedList<ItemStack> stacks = DefaultedList.ofSize(size, ItemStack.EMPTY);
        Inventories.readNbt(nbt, stacks, pl.getServerWorld().getRegistryManager());

        final NbtCompound target = nbt;
        SimpleInventory inv = new SimpleInventory(size) {
            @Override
            public void onClose(PlayerEntity player) {
                // resauve dans le NBT embarqué → rematérialisé fidèlement à l'ancre
                DefaultedList<ItemStack> out = DefaultedList.ofSize(size(), ItemStack.EMPTY);
                for (int i = 0; i < size(); i++) out.set(i, getStack(i));
                target.remove("Items");
                Inventories.writeNbt(target, out, player.getWorld().getRegistryManager());
            }
        };
        for (int i = 0; i < size; i++) inv.setStack(i, stacks.get(i));

        pl.openHandledScreen(new SimpleNamedScreenHandlerFactory(
                (syncId, playerInv, p) -> new GenericContainerScreenHandler(
                        switch (rows) {
                            case 1 -> net.minecraft.screen.ScreenHandlerType.GENERIC_9X1;
                            case 2 -> net.minecraft.screen.ScreenHandlerType.GENERIC_9X2;
                            case 4 -> net.minecraft.screen.ScreenHandlerType.GENERIC_9X4;
                            case 5 -> net.minecraft.screen.ScreenHandlerType.GENERIC_9X5;
                            case 6 -> net.minecraft.screen.ScreenHandlerType.GENERIC_9X6;
                            default -> net.minecraft.screen.ScreenHandlerType.GENERIC_9X3;
                        }, syncId, playerInv, inv, rows),
                st.getBlock().getName()));
    }

    // PAS de box d'entité : la collision du raft est PAR BLOC, injectée dans le
    // moteur de collision (RaftCollisions + EntityRaftCollisionMixin) — chaque
    // bloc de la structure est un cube solide qui bouge avec l'entité. Le
    // deck-carry client (HarborClient) complète en TRANSPORTANT les joueurs.
    @Override public boolean isCollidable() { return false; }
    @Override public boolean canHit() { return true; }

    /** cellules côté CLIENT (rel n'est pas sync par NBT — il arrive par le
     *  payload RaftData, HarborClient nous les pose ici). */
    private List<BlockPos> clientCells = null;

    public void setClientCells(List<BlockPos> cells) { this.clientCells = cells; }

    /** cellules de collision : rel côté serveur, la copie payload côté client. */
    public List<BlockPos> collisionCells() {
        return !rel.isEmpty() ? rel : (clientCells != null ? clientCells : java.util.List.of());
    }
    @Override public boolean shouldRender(double distance) { return distance < 96 * 96; }

    // ── PERSISTANCE : un raft en mer survit au déco/reco et au redémarrage ──

    @Override
    protected void writeCustomDataToNbt(NbtCompound nbt) {
        // ancrage en cours : les blocs sont DÉJÀ en train d'être reposés dans
        // le monde. Sauvegarder la structure ici la dupliquerait au reload —
        // on écrit une coquille vide, que readCustomDataFromNbt discard.
        if (anchoring) { nbt.putFloat("Heading", heading); return; }
        NbtList list = new NbtList();
        for (int i = 0; i < rel.size(); i++) {
            NbtCompound c = new NbtCompound();
            BlockPos p = rel.get(i);
            c.putIntArray("Pos", new int[]{p.getX(), p.getY(), p.getZ()});
            c.put("State", NbtHelper.fromBlockState(states.get(i)));
            NbtCompound be = beNbt.get(p);
            if (be != null) c.put("BE", be);
            list.add(c);
        }
        nbt.put("Blocks", list);
        nbt.putFloat("Heading", heading);
        if (owner != null) nbt.putUuid("Owner", owner);
    }

    @Override
    protected void readCustomDataFromNbt(NbtCompound nbt) {
        rel.clear(); states.clear(); beNbt.clear();
        var blockLookup = getWorld().createCommandRegistryWrapper(RegistryKeys.BLOCK);
        NbtList list = nbt.getList("Blocks", NbtElement.COMPOUND_TYPE);
        for (int i = 0; i < list.size(); i++) {
            NbtCompound c = list.getCompound(i);
            int[] p = c.getIntArray("Pos");
            if (p.length != 3) continue;
            BlockPos pos = new BlockPos(p[0], p[1], p[2]);
            rel.add(pos);
            states.add(NbtHelper.toBlockState(blockLookup, c.getCompound("State")));
            if (c.contains("BE", NbtElement.COMPOUND_TYPE)) beNbt.put(pos, c.getCompound("BE"));
        }
        reindex();
        heading = nbt.getFloat("Heading");
        if (nbt.containsUuid("Owner")) owner = nbt.getUuid("Owner");
        setYaw(heading);
        cachedRadius = -1;
        computeHelmSeat();
        // structure vide (vieux save d'avant la persistance) : rien à porter
        if (rel.isEmpty()) { discard(); return; }
        getDataTracker().set(TRACKED_RADIUS, (float) radius());
        calculateDimensions();
    }
}
