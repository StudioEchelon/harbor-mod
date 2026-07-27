package gg.echelon.harbor.entity;

import gg.echelon.harbor.HarborAgriculture;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.FarmlandBlock;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.MovementType;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.damage.DamageTypes;
import net.minecraft.entity.data.DataTracker;
import net.minecraft.entity.data.TrackedData;
import net.minecraft.entity.data.TrackedDataHandlerRegistry;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.ScreenHandlerType;
import net.minecraft.screen.SimpleNamedScreenHandlerFactory;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * TRACTEUR — véhicule agricole 1 place, conduite « voiture » (pas « bateau
 * qui suit le regard ») :
 * <ul>
 *   <li><b>Z / S</b> : accélérer / reculer (marche arrière à mi-vitesse) ;</li>
 *   <li><b>Q / D</b> : braquer — le cap du tracteur tourne, pas la caméra ;</li>
 *   <li><b>Shift</b> : descendre ; <b>clic droit</b> : monter ;
 *       <b>Shift + clic droit</b> : ouvrir la trémie de graines (9 slots).</li>
 * </ul>
 *
 * <p><b>Travail du sol</b> : en roulant, il laboure une bande de
 * {@value #SWATH} blocs de large devant lui (terre / herbe / chemin →
 * {@link Blocks#FARMLAND}) et, si sa trémie contient des graines, il SÈME dans
 * la foulée. Cadence gatée à 1 passe tous les {@value #WORK_PERIOD} ticks, et
 * seulement s'il roule vraiment.</p>
 *
 * <p>Il ne nage pas : dès que l'eau lui monte au-dessus de
 * {@value #DROWN_DEPTH} bloc, le moteur cale et il ne fait que flotter
 * mollement — un raft, ça se laboure, ça ne se traverse pas.</p>
 */
public class TractorEntity extends Entity {

    /** vitesse de pointe (blocs/tick) — modérée, ~4 blocs/s. */
    public static final double MAX_SPEED = 0.22;
    /** braquage (degrés/tick à pleine vitesse). */
    private static final float TURN_RATE = 3.4f;
    /** largeur de la bande travaillée (blocs). */
    public static final int SWATH = 3;
    /** une passe de labour tous les N ticks. */
    public static final int WORK_PERIOD = 3;
    /** profondeur d'eau au-delà de laquelle le moteur cale (blocs). */
    public static final double DROWN_DEPTH = 0.6;
    /** slots de la trémie à graines. */
    public static final int SLOTS = 9;

    /** distance parcourue, sert au renderer pour faire tourner les roues. */
    private static final TrackedData<Float> ODOMETER =
            DataTracker.registerData(TractorEntity.class, TrackedDataHandlerRegistry.FLOAT);

    private final SimpleInventory hopper = new SimpleInventory(SLOTS);
    private int tilled;

    public TractorEntity(EntityType<?> type, World world) {
        super(type, world);
    }

    @Override
    protected void initDataTracker(DataTracker.Builder builder) {
        builder.add(ODOMETER, 0f);
    }

    /** distance cumulée (blocs) — le renderer en déduit l'angle des roues. */
    public float odometer() { return getDataTracker().get(ODOMETER); }

    public SimpleInventory hopper() { return hopper; }

    // ── conduite ──────────────────────────────────────────────────────

    @Override
    public void tick() {
        super.tick();
        World world = getWorld();
        this.prevYaw = getYaw();   // AVANT tout braquage : le renderer interpole dessus

        double depth = getFluidHeight(FluidTags.WATER);
        boolean stalled = depth > DROWN_DEPTH;

        Vec3d vel = getVelocity();
        double throttle = 0;

        if (getControllingPassenger() instanceof PlayerEntity pilot && !stalled) {
            // braquage : Q/D font tourner le CAP du tracteur
            float side = pilot.sidewaysSpeed;
            if (Math.abs(side) > 0.02f) {
                setYaw(getYaw() - Math.signum(side) * TURN_RATE);
            }
            // le pilote regarde où il veut, mais le tracteur va où il pointe
            float fwd = pilot.forwardSpeed;
            if (fwd > 0.02f) throttle = MAX_SPEED;
            else if (fwd < -0.02f) throttle = -MAX_SPEED * 0.5;
        }

        double yawRad = Math.toRadians(getYaw());
        Vec3d heading = new Vec3d(-Math.sin(yawRad), 0, Math.cos(yawRad));
        Vec3d drive = heading.multiply(throttle);

        // inertie : lourd à lancer, lourd à arrêter
        double vx = vel.x * 0.82 + drive.x * 0.18;
        double vz = vel.z * 0.82 + drive.z * 0.18;
        double vy = stalled ? Math.min(0.05, vel.y + 0.04) : vel.y - 0.08;   // flotte / tombe

        setVelocity(vx, vy, vz);
        move(MovementType.SELF, getVelocity());
        if (this.horizontalCollision) setVelocity(getVelocity().multiply(0.3, 1, 0.3));
        if (this.verticalCollision && vy < 0) setVelocity(getVelocity().x, 0, getVelocity().z);

        if (world.isClient) return;

        double travelled = Math.sqrt(vx * vx + vz * vz);
        getDataTracker().set(ODOMETER, odometer() + (float) travelled);

        if (stalled) {
            if (this.age % 40 == 0 && hasPassengers()) {
                world.playSound(null, getBlockPos(), SoundEvents.BLOCK_FIRE_EXTINGUISH,
                        SoundCategory.NEUTRAL, 0.5f, 0.6f);
            }
            return;
        }

        if (travelled > 0.02) {
            engineFx((ServerWorld) world, travelled);
            if (this.age % WORK_PERIOD == 0) work((ServerWorld) world, heading);
        }
    }

    private void engineFx(ServerWorld world, double speed) {
        if (this.age % 6 == 0) {
            // fumée au pot d'échappement (sur le capot, à l'avant)
            Vec3d front = getPos().add(new Vec3d(-Math.sin(Math.toRadians(getYaw())), 0,
                    Math.cos(Math.toRadians(getYaw()))).multiply(0.7));
            world.spawnParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE,
                    front.x, getY() + 1.45, front.z, 1, 0.04, 0.02, 0.04, 0.005);
        }
        if (this.age % 10 == 0) {
            world.playSound(null, getBlockPos(), SoundEvents.BLOCK_PISTON_CONTRACT,
                    SoundCategory.NEUTRAL, 0.28f, 0.42f + (float) speed);
        }
    }

    // ── labour + semis ────────────────────────────────────────────────

    /** une passe : {@value #SWATH} colonnes en travers, juste devant l'essieu. */
    private void work(ServerWorld world, Vec3d heading) {
        Vec3d right = new Vec3d(-heading.z, 0, heading.x);
        Vec3d front = getPos().add(heading.multiply(0.9));

        for (int i = 0; i < SWATH; i++) {
            double off = (i - (SWATH - 1) / 2.0) * 0.9;
            Vec3d spot = front.add(right.multiply(off));
            BlockPos ground = BlockPos.ofFloored(spot.x, getY() - 0.15, spot.z);
            BlockState state = world.getBlockState(ground);
            BlockPos above = ground.up();

            if (isTillable(state) && world.getBlockState(above).isAir()) {
                world.setBlockState(ground, Blocks.FARMLAND.getDefaultState(), 3);
                world.playSound(null, ground, SoundEvents.ITEM_HOE_TILL, SoundCategory.BLOCKS, 0.7f, 1.0f);
                world.spawnParticles(ParticleTypes.CLOUD,
                        ground.getX() + 0.5, ground.getY() + 1.05, ground.getZ() + 0.5,
                        2, 0.25, 0.02, 0.25, 0.0);
                tilled++;
                continue;
            }

            if (state.getBlock() instanceof FarmlandBlock && world.getBlockState(above).isAir()) {
                sow(world, above);
            }
        }
    }

    private static boolean isTillable(BlockState state) {
        return state.isOf(Blocks.DIRT) || state.isOf(Blocks.GRASS_BLOCK)
                || state.isOf(Blocks.COARSE_DIRT) || state.isOf(Blocks.ROOTED_DIRT)
                || state.isOf(Blocks.DIRT_PATH);
    }

    /** sème la première graine trouvée dans la trémie. */
    private void sow(ServerWorld world, BlockPos pos) {
        for (int i = 0; i < hopper.size(); i++) {
            ItemStack stack = hopper.getStack(i);
            if (stack.isEmpty()) continue;
            Block crop = cropFor(stack.getItem());
            if (crop == null) continue;

            world.setBlockState(pos, crop.getDefaultState(), 3);
            stack.decrement(1);
            hopper.markDirty();
            world.playSound(null, pos, SoundEvents.ITEM_CROP_PLANT, SoundCategory.BLOCKS, 0.6f, 1.1f);
            return;
        }
    }

    /** graine → culture semée. */
    private static Block cropFor(Item item) {
        if (item == Items.WHEAT_SEEDS) return Blocks.WHEAT;
        if (item == Items.CARROT) return Blocks.CARROTS;
        if (item == Items.POTATO) return Blocks.POTATOES;
        if (item == Items.BEETROOT_SEEDS) return Blocks.BEETROOTS;
        if (item == Items.TORCHFLOWER_SEEDS) return Blocks.TORCHFLOWER_CROP;
        if (item == Items.PUMPKIN_SEEDS) return Blocks.PUMPKIN_STEM;
        if (item == Items.MELON_SEEDS) return Blocks.MELON_STEM;
        return null;
    }

    // ── interactions ──────────────────────────────────────────────────

    @Override
    public ActionResult interact(PlayerEntity player, Hand hand) {
        if (getWorld().isClient) return ActionResult.SUCCESS;

        if (player.isSneaking()) {   // trémie à graines
            player.openHandledScreen(new SimpleNamedScreenHandlerFactory(
                    (syncId, inv, p) -> new GenericContainerScreenHandler(
                            ScreenHandlerType.GENERIC_9X1, syncId, inv, hopper, 1),
                    Text.translatable("entity.harbor.tractor")));
            return ActionResult.CONSUME;
        }

        if (getFirstPassenger() == null && !player.hasVehicle()) {
            player.startRiding(this);
            player.sendMessage(Text.literal("§6🚜 §fZ/S §7accélérer · §fQ/D §7braquer · "
                    + "§fShift §7descendre · §fShift+clic §7trémie"), true);
        }
        return ActionResult.SUCCESS;
    }

    @Override
    public boolean damage(DamageSource source, float amount) {
        if (getWorld().isClient || isRemoved()) return false;
        if (source.isOf(DamageTypes.DROWN) || source.isOf(DamageTypes.IN_WALL)) return false;

        // sneak + coup, tracteur vide : on le remballe proprement
        if (source.getAttacker() instanceof PlayerEntity p && p.isSneaking()
                && getFirstPassenger() == null) {
            dropAll();
            discard();
            return true;
        }
        return true;   // encaisse sans broncher (c'est de la tôle)
    }

    private void dropAll() {
        ServerWorld world = (ServerWorld) getWorld();
        world.spawnEntity(new ItemEntity(world, getX(), getY() + 0.5, getZ(),
                new ItemStack(HarborAgriculture.TRACTOR_ITEM)));
        for (int i = 0; i < hopper.size(); i++) {
            ItemStack stack = hopper.getStack(i);
            if (!stack.isEmpty()) {
                world.spawnEntity(new ItemEntity(world, getX(), getY() + 0.6, getZ(), stack.copy()));
            }
        }
        hopper.clear();
        world.playSound(null, getBlockPos(), SoundEvents.ENTITY_ITEM_PICKUP,
                SoundCategory.PLAYERS, 1f, 0.85f);
    }

    @Override
    public void remove(RemovalReason reason) {
        // le tracteur détruit autrement (commande, /kill) ne mange pas les graines
        if (!getWorld().isClient && reason == RemovalReason.KILLED) {
            for (int i = 0; i < hopper.size(); i++) {
                ItemStack stack = hopper.getStack(i);
                if (!stack.isEmpty()) dropStack(stack.copy());
            }
            hopper.clear();
        }
        super.remove(reason);
    }

    // ── passager ──────────────────────────────────────────────────────

    @Override
    public LivingEntity getControllingPassenger() {
        return getFirstPassenger() instanceof LivingEntity le ? le : null;
    }

    @Override
    protected void updatePassengerPosition(Entity passenger, PositionUpdater updater) {
        // assis sur le siège, légèrement en arrière du centre
        double yawRad = Math.toRadians(getYaw());
        Vec3d back = new Vec3d(Math.sin(yawRad), 0, -Math.cos(yawRad)).multiply(0.25);
        updater.accept(passenger, getX() + back.x, getY() + 0.92, getZ() + back.z);
    }

    @Override
    public Vec3d updatePassengerForDismount(LivingEntity passenger) {
        double yawRad = Math.toRadians(getYaw() + 90);
        return new Vec3d(getX() + Math.cos(yawRad) * 1.2, getY() + 0.4, getZ() + Math.sin(yawRad) * 1.2);
    }

    @Override public boolean isCollidable() { return true; }
    @Override public boolean canHit() { return true; }
    @Override public boolean isPushable() { return false; }
    @Override public float getStepHeight() { return 1.0f; }
    @Override public boolean shouldRender(double distance) { return distance < 96 * 96; }
    @Override protected boolean canAddPassenger(Entity passenger) { return getPassengerList().isEmpty(); }

    // ── persistance ───────────────────────────────────────────────────

    @Override
    protected void readCustomDataFromNbt(NbtCompound nbt) {
        tilled = nbt.getInt("Tilled");
        if (nbt.contains("Hopper")) {
            hopper.readNbtList(nbt.getList("Hopper", NbtElement.COMPOUND_TYPE),
                    getWorld().getRegistryManager());
        }
    }

    @Override
    protected void writeCustomDataToNbt(NbtCompound nbt) {
        nbt.putInt("Tilled", tilled);
        nbt.put("Hopper", hopper.toNbtList(getWorld().getRegistryManager()));
    }
}
