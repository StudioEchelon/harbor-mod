package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborCrane;
import gg.echelon.harbor.entity.DriftEntity;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.inventory.Inventories;
import net.minecraft.inventory.SidedInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.network.listener.ClientPlayPacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.BlockEntityUpdateS2CPacket;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.ItemScatterer;
import net.minecraft.util.collection.DefaultedList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;

/**
 * Cœur de la GRUE DE RÉCUPÉRATION — collecte PASSIVE de débris flottants,
 * volontairement bien plus lente qu'un joueur au harpon :
 * <ul>
 *   <li>toutes les 20–30 s (tirage à chaque cycle), repère le {@link DriftEntity}
 *       le plus proche dans un rayon de {@link #RADIUS} blocs ;</li>
 *   <li>IGNORE les tonneaux de poudre (variant 6, ça pète) et les bouées
 *       d'echelonium (variant 9, elles « appellent » — trop risqué pour une
 *       machine sans équipage) ;</li>
 *   <li>consomme 1 charge de fuel par récupération (planches = 1, charbon = 4,
 *       réserve max {@link #FUEL_CAP}) ;</li>
 *   <li>le loot ({@link DriftEntity#loot}) part dans 9 slots internes,
 *       extraction par hopper PAR LE BAS uniquement (jamais d'insertion) ;</li>
 *   <li>animation synchronisée au client (yaw du bras + fenêtre temporelle),
 *       interpolée par le BER — le serveur ne fait que poser les bornes.</li>
 * </ul>
 * Tick gaté 1×/s, gros travail uniquement à l'échéance (pattern Hatchery).
 */
public class CraneBlockEntity extends BlockEntity implements SidedInventory {

    public static final int SLOTS = 9;
    public static final int FUEL_CAP = 64;
    /** rayon de repérage des débris (blocs). */
    public static final int RADIUS = 16;
    /** fenêtre entre deux tentatives : 20–30 s (400–600 ticks). */
    public static final int PICK_MIN_TICKS = 400, PICK_MAX_TICKS = 600;
    /** durée de l'animation de récupération : 4 s. */
    public static final int ANIM_TICKS = 80;

    private final DefaultedList<ItemStack> items = DefaultedList.ofSize(SLOTS, ItemStack.EMPTY);
    private int fuel;
    private int timer = PICK_MIN_TICKS;

    // ── état d'animation, SYNCHRONISÉ au client (le BER interpole) ─────
    private float yaw;             // orientation de repos du bras
    private float targetYaw;       // orientation visée pendant l'anim
    private long animStart = -1;   // heure monde du début d'anim, -1 = repos
    private int animLen;
    private double targetX, targetY, targetZ;
    /** id réseau du débris visé — serveur uniquement. */
    private int targetId = -1;

    public CraneBlockEntity(BlockPos pos, BlockState state) {
        super(HarborCrane.CRANE_BE, pos, state);
    }

    // ── accès client (BER) ────────────────────────────────────────────
    public float restYaw()     { return yaw; }
    public float animYaw()     { return targetYaw; }
    public long animStart()    { return animStart; }
    public int animLen()       { return animLen; }
    public double targetX()    { return targetX; }
    public double targetY()    { return targetY; }
    public double targetZ()    { return targetZ; }

    public int fuel()          { return fuel; }
    /** secondes avant la prochaine tentative (affichage sneak). */
    public int etaSeconds()    { return Math.max(0, timer) / 20; }

    /** ajoute des charges de fuel, renvoie le nombre réellement accepté. */
    public int addFuel(int charges) {
        int accepted = Math.min(charges, FUEL_CAP - fuel);
        if (accepted > 0) { fuel += accepted; markDirty(); }
        return accepted;
    }

    void tickServer() {
        ServerWorld world = (ServerWorld) getWorld();
        if (world == null || world.getTime() % 20 != 0) return;   // gate 1×/s

        // ── animation en cours : particules à mi-course, prise à l'échéance ──
        if (animStart >= 0) {
            long elapsed = world.getTime() - animStart;
            if (elapsed >= animLen) {
                finishGrab(world);
            } else if (elapsed >= animLen / 2) {
                // le crochet est dans l'eau : remous discrets sur la cible
                world.spawnParticles(ParticleTypes.SPLASH,
                        targetX, targetY + 0.2, targetZ, 5, 0.3, 0.1, 0.3, 0.03);
                world.playSound(null, pos, SoundEvents.BLOCK_CHAIN_STEP,
                        SoundCategory.BLOCKS, 0.5f, 0.7f);
            }
            return;
        }

        timer -= 20;
        if (timer > 0) return;
        timer = PICK_MIN_TICKS + world.random.nextInt(PICK_MAX_TICKS - PICK_MIN_TICKS + 1);
        markDirty();
        if (fuel <= 0 || isFull()) return;

        // débris le plus proche, hors tonneaux de poudre (6) et bouées (9)
        DriftEntity best = null;
        double bestSq = Double.MAX_VALUE;
        Box box = new Box(pos).expand(RADIUS);
        for (DriftEntity d : world.getEntitiesByClass(DriftEntity.class, box,
                e -> e.isAlive() && e.variant() != 6 && e.variant() != 9)) {
            double sq = d.squaredDistanceTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
            if (sq < bestSq) { bestSq = sq; best = d; }
        }
        if (best == null) return;

        // bornes de l'anim : cap du bras + fenêtre temporelle + cible
        double dx = best.getX() - (pos.getX() + 0.5);
        double dz = best.getZ() - (pos.getZ() + 0.5);
        targetYaw = (float) Math.toDegrees(MathHelper.atan2(dx, dz));
        targetX = best.getX(); targetY = best.getY(); targetZ = best.getZ();
        targetId = best.getId();
        animStart = world.getTime();
        animLen = ANIM_TICKS;
        sync();
        world.playSound(null, pos, SoundEvents.BLOCK_CHAIN_PLACE,
                SoundCategory.BLOCKS, 0.8f, 0.7f);   // la poulie se met en route
    }

    /** fin d'animation : si le débris est toujours là, il est consommé. */
    private void finishGrab(ServerWorld world) {
        Entity e = world.getEntityById(targetId);
        yaw = targetYaw;                 // le bras reste orienté vers sa dernière prise
        animStart = -1;
        targetId = -1;
        if (e instanceof DriftEntity d && d.isAlive()
                && d.squaredDistanceTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5)
                   <= (double) (RADIUS + 6) * (RADIUS + 6)
                && d.variant() != 6 && d.variant() != 9) {
            for (ItemStack s : DriftEntity.loot(d.variant(), world.random)) insertOrDrop(world, s);
            fuel--;
            world.spawnParticles(ParticleTypes.SPLASH,
                    d.getX(), d.getY() + 0.3, d.getZ(), 12, 0.4, 0.2, 0.4, 0.08);
            world.playSound(null, pos, SoundEvents.ENTITY_ITEM_PICKUP,
                    SoundCategory.BLOCKS, 0.8f, 0.8f);
            world.playSound(null, pos, SoundEvents.BLOCK_CHAIN_BREAK,
                    SoundCategory.BLOCKS, 0.7f, 0.9f);
            d.discard();
        } else {
            // le débris a coulé / a été ramassé pendant les 4 s de descente :
            // la grue ne consomme rien et retente vite au lieu de perdre 20-30 s.
            timer = Math.min(timer, 60);
        }
        sync();
    }

    /** fusionne dans les 9 slots ; le surplus tombe au pied de la grue. */
    private void insertOrDrop(ServerWorld world, ItemStack stack) {
        for (int i = 0; i < SLOTS && !stack.isEmpty(); i++) {
            ItemStack cur = items.get(i);
            if (cur.isEmpty()) {
                items.set(i, stack.copy());
                stack.setCount(0);
            } else if (ItemStack.areItemsAndComponentsEqual(cur, stack)) {
                int move = Math.min(cur.getMaxCount() - cur.getCount(), stack.getCount());
                cur.increment(move);
                stack.decrement(move);
            }
        }
        markDirty();
        if (!stack.isEmpty()) {
            ItemScatterer.spawn(world, pos.getX() + 0.5, pos.getY() + 1.1, pos.getZ() + 0.5, stack);
        }
    }

    private boolean isFull() {
        for (ItemStack s : items) if (s.isEmpty() || s.getCount() < s.getMaxCount()) return false;
        return true;
    }

    private void sync() {
        markDirty();
        if (world != null && !world.isClient) {
            world.updateListeners(pos, getCachedState(), getCachedState(), 3);
        }
    }

    // ── SidedInventory : extraction hopper PAR LE BAS uniquement ──────
    @Override public int[] getAvailableSlots(Direction side) {
        if (side != Direction.DOWN) return new int[0];
        int[] all = new int[SLOTS];
        for (int i = 0; i < SLOTS; i++) all[i] = i;
        return all;
    }
    @Override public boolean canInsert(int slot, ItemStack stack, Direction dir) { return false; }
    @Override public boolean canExtract(int slot, ItemStack stack, Direction dir) {
        return dir == Direction.DOWN;
    }

    @Override public int size() { return SLOTS; }
    @Override public boolean isEmpty() {
        for (ItemStack s : items) if (!s.isEmpty()) return false;
        return true;
    }
    @Override public ItemStack getStack(int slot) { return items.get(slot); }
    @Override public ItemStack removeStack(int slot, int amount) {
        ItemStack r = Inventories.splitStack(items, slot, amount);
        if (!r.isEmpty()) markDirty();
        return r;
    }
    @Override public ItemStack removeStack(int slot) { return Inventories.removeStack(items, slot); }
    @Override public void setStack(int slot, ItemStack stack) {
        items.set(slot, stack);
        markDirty();
    }
    @Override public boolean canPlayerUse(PlayerEntity player) {
        return world != null && world.getBlockEntity(pos) == this
                && player.squaredDistanceTo(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) <= 64;
    }
    @Override public void clear() { items.clear(); }

    // ── persistance + synchro client ──────────────────────────────────
    @Override
    protected void writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.writeNbt(nbt, registries);
        Inventories.writeNbt(nbt, items, registries);
        nbt.putInt("Fuel", fuel);
        nbt.putInt("Timer", timer);
        nbt.putFloat("Yaw", yaw);
        nbt.putFloat("TargetYaw", targetYaw);
        nbt.putLong("AnimStart", animStart);
        nbt.putInt("AnimLen", animLen);
        nbt.putDouble("Tx", targetX);
        nbt.putDouble("Ty", targetY);
        nbt.putDouble("Tz", targetZ);
    }

    @Override
    protected void readNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.readNbt(nbt, registries);
        items.clear();
        Inventories.readNbt(nbt, items, registries);
        fuel = Math.max(0, Math.min(FUEL_CAP, nbt.getInt("Fuel")));
        if (nbt.contains("Timer")) {
            timer = Math.max(20, Math.min(PICK_MAX_TICKS, nbt.getInt("Timer")));
        }
        yaw = nbt.getFloat("Yaw");
        targetYaw = nbt.getFloat("TargetYaw");
        animStart = nbt.contains("AnimStart") ? nbt.getLong("AnimStart") : -1;
        animLen = nbt.getInt("AnimLen");
        targetX = nbt.getDouble("Tx");
        targetY = nbt.getDouble("Ty");
        targetZ = nbt.getDouble("Tz");
    }

    @Override
    public Packet<ClientPlayPacketListener> toUpdatePacket() {
        return BlockEntityUpdateS2CPacket.create(this);
    }

    @Override
    public NbtCompound toInitialChunkDataNbt(RegistryWrapper.WrapperLookup registries) {
        return createNbt(registries);
    }
}
