package gg.echelon.harbor.entity;

import gg.echelon.harbor.util.PlantGrowth;
import net.minecraft.block.BlockState;
import net.minecraft.block.CropBlock;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.MovementType;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.mob.PathAwareEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.BlockStateParticleEffect;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * CORBEAU — le nuisible du potager de raft. Cycle de vie court et lisible :
 * <ol>
 *   <li><b>ORBITE</b> : tourne à 11 blocs de son point d'arrivée, cherche une
 *       culture MÛRE toutes les secondes ;</li>
 *   <li><b>APPROCHE</b> : plonge vers la culture repérée ;</li>
 *   <li><b>PERCHÉ</b> : se pose dessus et picore {@value #EAT_TICKS} ticks
 *       ({@value #EAT_SECONDS} s) — c'est la fenêtre où le joueur peut le
 *       chasser ;</li>
 *   <li><b>REPAS</b> : la culture RÉTROGRADE de {@value #EAT_STAGES} stades
 *       (et disparaît si elle est déjà au stade 0) ;</li>
 *   <li><b>MONTÉE</b> puis départ après {@value #MAX_MEALS} repas.</li>
 * </ol>
 *
 * <p>Un ÉPOUVANTAIL ({@link gg.echelon.harbor.block.ScarecrowBlockEntity})
 * appelle {@link #scare(Vec3d)} : le corbeau lâche tout et fuit, et il ne peut
 * plus se poser tant qu'il fuit. Le cap de population est tenu par
 * {@link CrowSpawner}.</p>
 *
 * <p>IA 100 % manuelle (vol sans gravité, comme {@link SeagullEntity}) : aucun
 * pathfinding, aucun goal — c'est ce qui rend le vol tenable en essaim.</p>
 */
public class CrowEntity extends PathAwareEntity {

    private static final int ST_ORBIT = 0, ST_APPROACH = 1, ST_PERCH = 2,
            ST_CLIMB = 3, ST_LEAVE = 4, ST_FLEE = 5;

    /** temps de picorage avant que la culture ne trinque. */
    public static final int EAT_TICKS = 70;
    public static final int EAT_SECONDS = EAT_TICKS / 20;
    /** stades perdus par la culture à chaque repas. */
    public static final int EAT_STAGES = 3;
    /** repas avant que le corbeau ne reparte pour de bon. */
    public static final int MAX_MEALS = 2;
    /** durée de vie maximale (ticks) — 5 min, un corbeau ne s'éternise pas. */
    private static final int MAX_AGE = 6000;

    private int state = ST_ORBIT;
    private int stateTimer;
    private double orbit = Math.random() * Math.PI * 2;
    private double anchorX, anchorZ, cruiseY;
    private boolean anchorSet;
    private BlockPos target;
    private int meals;
    private int searchCooldown = 40;
    private double awayX = 1, awayZ = 0;
    private boolean lootDropped;

    public CrowEntity(EntityType<? extends PathAwareEntity> type, World world) {
        super(type, world);
        setNoGravity(true);
        this.experiencePoints = 1;
    }

    @Override protected void initGoals() {}   // IA manuelle

    public static DefaultAttributeContainer.Builder createCrowAttributes() {
        return MobEntity.createMobAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 4)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.3)
                .add(EntityAttributes.GENERIC_FOLLOW_RANGE, 32);
    }

    @Override public void travel(Vec3d input) { move(MovementType.SELF, getVelocity()); }
    @Override public boolean hasNoDrag() { return false; }
    @Override public boolean handleFallDamage(float d, float m, DamageSource s) { return false; }
    @Override protected boolean isDisallowedInPeaceful() { return false; }

    /** vrai quand le corbeau est posé (le renderer replie ses ailes). */
    public boolean isPerched() { return state == ST_PERCH; }

    // ── réaction à l'épouvantail ──────────────────────────────────────

    /**
     * Appelé par un épouvantail dans son rayon : le corbeau abandonne sa cible
     * et s'enfuit dans la direction opposée.
     *
     * @return true s'il vient effectivement d'être repoussé (il ne fuyait pas
     *         déjà) — c'est ce booléen qui coûte un point de durabilité à
     *         l'épouvantail, un corbeau déjà en fuite ne l'abîme pas deux fois.
     */
    public boolean scare(Vec3d from) {
        if (state == ST_FLEE || state == ST_LEAVE) return false;
        Vec3d away = getPos().subtract(from);
        double len = Math.max(0.01, away.horizontalLength());
        awayX = away.x / len;
        awayZ = away.z / len;
        target = null;
        state = ST_FLEE;
        stateTimer = 0;
        caw(1.3f, 0.75f);
        if (getWorld() instanceof ServerWorld sw) {
            sw.spawnParticles(ParticleTypes.ANGRY_VILLAGER, getX(), getY() + 0.4, getZ(),
                    3, 0.2, 0.2, 0.2, 0.0);
        }
        return true;
    }

    // ── boucle ────────────────────────────────────────────────────────

    @Override
    public void tick() {
        super.tick();
        if (getWorld().isClient) return;

        if (!anchorSet) {
            anchorSet = true;
            anchorX = getX();
            anchorZ = getZ();
            cruiseY = getY();
        }
        if (this.age > MAX_AGE && state != ST_LEAVE && state != ST_FLEE) startLeaving();

        stateTimer++;
        Vec3d desired = Vec3d.ZERO;
        double speed = 0.20;

        switch (state) {
            case ST_ORBIT -> {
                orbit += 0.026;
                desired = new Vec3d(anchorX + Math.cos(orbit) * 11,
                        cruiseY + Math.sin(orbit * 0.6) * 1.2,
                        anchorZ + Math.sin(orbit) * 11).subtract(getPos());
                speed = 0.24;

                if (searchCooldown > 0) searchCooldown--;
                else if (this.age % 20 == 0) {
                    searchCooldown = 40;
                    target = findRipeCrop();
                    if (target != null) {
                        state = ST_APPROACH;
                        stateTimer = 0;
                        caw(1.0f, 0.8f);
                        warnNearbyPlayer();
                    }
                }
                if (this.age % 200 == 0 && getWorld().getClosestPlayer(this, 72) == null) startLeaving();
            }
            case ST_APPROACH -> {
                if (target == null || !isRipeStill(target) || stateTimer > 200) {
                    state = ST_CLIMB;
                    stateTimer = 0;
                    break;
                }
                Vec3d aim = Vec3d.ofCenter(target).add(0, 0.35, 0);
                desired = aim.subtract(getPos());
                speed = 0.42;
                if (desired.lengthSquared() < 0.5) {
                    state = ST_PERCH;
                    stateTimer = 0;
                    setPos(aim.x, aim.y, aim.z);
                    setVelocity(Vec3d.ZERO);
                }
            }
            case ST_PERCH -> {
                setVelocity(Vec3d.ZERO);
                if (target == null || !isRipeStill(target)) {
                    state = ST_CLIMB;
                    stateTimer = 0;
                    break;
                }
                if (stateTimer % 14 == 0) peckFx();
                if (stateTimer >= EAT_TICKS) {
                    eat(target);
                    meals++;
                    target = null;
                    state = ST_CLIMB;
                    stateTimer = 0;
                }
                return;   // posé : ni inertie ni réorientation
            }
            case ST_CLIMB -> {
                desired = new Vec3d(anchorX + Math.cos(orbit) * 11, cruiseY,
                        anchorZ + Math.sin(orbit) * 11).subtract(getPos());
                speed = 0.34;
                if (getY() > cruiseY - 2 || stateTimer > 160) {
                    if (meals >= MAX_MEALS) startLeaving();
                    else {
                        state = ST_ORBIT;
                        stateTimer = 0;
                        searchCooldown = 200 + random.nextInt(200);
                    }
                }
            }
            case ST_LEAVE, ST_FLEE -> {
                desired = new Vec3d(awayX, 0.28, awayZ);
                speed = state == ST_FLEE ? 0.52 : 0.38;
                if (stateTimer > (state == ST_FLEE ? 110 : 200)) { discard(); return; }
            }
        }

        if (desired.lengthSquared() > 0.01) {
            Vec3d v = desired.normalize().multiply(speed);
            setVelocity(getVelocity().multiply(0.80).add(v.multiply(0.20)));
        } else {
            setVelocity(getVelocity().multiply(0.85));
        }

        Vec3d vel = getVelocity();
        if (vel.horizontalLength() > 0.02) {
            float yaw = (float) Math.toDegrees(MathHelper.atan2(-vel.x, vel.z));
            setYaw(yaw);
            this.bodyYaw = yaw;
            this.headYaw = yaw;
            setPitch((float) -Math.toDegrees(MathHelper.atan2(vel.y, vel.horizontalLength())));
        }
    }

    private void startLeaving() {
        state = ST_LEAVE;
        stateTimer = 0;
        double a = random.nextDouble() * Math.PI * 2;
        awayX = Math.cos(a);
        awayZ = Math.sin(a);
        caw(0.9f, 0.85f);
    }

    // ── cultures ──────────────────────────────────────────────────────

    /** scan léger : 10 tirages horizontaux ×  colonne -8..+3 sous le corbeau. */
    private BlockPos findRipeCrop() {
        World world = getWorld();
        BlockPos base = getBlockPos();
        for (int tries = 0; tries < 10; tries++) {
            int dx = random.nextInt(33) - 16, dz = random.nextInt(33) - 16;
            for (int dy = -8; dy <= 3; dy++) {
                BlockPos p = base.add(dx, dy, dz);
                if (!world.isChunkLoaded(p.getX() >> 4, p.getZ() >> 4)) break;
                if (PlantGrowth.isRipeCrop(world.getBlockState(p))) return p;
            }
        }
        return null;
    }

    private boolean isRipeStill(BlockPos p) {
        return getWorld().isChunkLoaded(p.getX() >> 4, p.getZ() >> 4)
                && PlantGrowth.isRipeCrop(getWorld().getBlockState(p));
    }

    /** RÉTROGRADE la culture de {@value #EAT_STAGES} stades (ou la casse à 0). */
    private void eat(BlockPos p) {
        World world = getWorld();
        BlockState st = world.getBlockState(p);
        if (!(st.getBlock() instanceof CropBlock crop)) return;

        int age = crop.getAge(st);
        if (age - EAT_STAGES <= 0) {
            world.breakBlock(p, false, this);   // sans drop : la graine est mangée
        } else {
            world.setBlockState(p, crop.withAge(age - EAT_STAGES), 3);
        }
        world.playSound(null, p, SoundEvents.ENTITY_GENERIC_EAT, SoundCategory.NEUTRAL, 0.9f, 1.15f);
        caw(1.1f, 0.7f);

        PlayerEntity owner = world.getClosestPlayer(this, 32);
        if (owner != null) {
            owner.sendMessage(Text.literal("§8🐦 §fUn corbeau a mangé une de tes cultures !"), true);
        }
    }

    private void peckFx() {
        if (!(getWorld() instanceof ServerWorld sw) || target == null) return;
        BlockState st = sw.getBlockState(target);
        if (st.isAir()) return;
        sw.spawnParticles(new BlockStateParticleEffect(ParticleTypes.BLOCK, st),
                target.getX() + 0.5, target.getY() + 0.3, target.getZ() + 0.5,
                3, 0.2, 0.1, 0.2, 0.0);
        sw.playSound(null, target, SoundEvents.BLOCK_CROP_BREAK, SoundCategory.NEUTRAL, 0.3f, 1.4f);
    }

    private void warnNearbyPlayer() {
        if (getWorld().getClosestPlayer(this, 40) instanceof net.minecraft.server.network.ServerPlayerEntity spl) {
            spl.sendMessage(Text.literal("§8🐦 §fUN CORBEAU FOND SUR TES CULTURES !"), true);
        }
    }

    /** croassement : corbeau = perroquet très grave. */
    private void caw(float volume, float pitch) {
        getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_PARROT_IMITATE_RAVAGER,
                SoundCategory.NEUTRAL, volume, pitch);
    }

    // ── dégâts / butin ────────────────────────────────────────────────

    @Override
    public boolean damage(DamageSource source, float amount) {
        boolean hurt = super.damage(source, amount);
        if (hurt && !getWorld().isClient && source.getAttacker() != null) {
            dropFeather();
            scare(source.getAttacker().getPos());
        }
        return hurt;
    }

    @Override
    protected void dropLoot(DamageSource source, boolean causedByPlayer) { dropFeather(); }

    private void dropFeather() {
        if (lootDropped) return;
        lootDropped = true;
        dropStack(new ItemStack(Items.FEATHER, 1 + random.nextInt(2)));
    }

    @Override protected SoundEvent getAmbientSound() { return SoundEvents.ENTITY_PARROT_IMITATE_RAVAGER; }
    @Override protected SoundEvent getHurtSound(DamageSource source) { return SoundEvents.ENTITY_PARROT_HURT; }
    @Override protected SoundEvent getDeathSound() { return SoundEvents.ENTITY_PARROT_DEATH; }
    @Override public float getSoundPitch() { return 0.7f; }
    @Override public int getMinAmbientSoundDelay() { return 200; }

    @Override
    public void writeCustomDataToNbt(NbtCompound nbt) {
        super.writeCustomDataToNbt(nbt);
        nbt.putInt("CrowState", state);
        nbt.putInt("CrowMeals", meals);
    }

    @Override
    public void readCustomDataFromNbt(NbtCompound nbt) {
        super.readCustomDataFromNbt(nbt);
        state = nbt.getInt("CrowState");
        meals = nbt.getInt("CrowMeals");
    }
}
