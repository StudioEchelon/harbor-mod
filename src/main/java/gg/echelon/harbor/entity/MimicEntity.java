package gg.echelon.harbor.entity;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.ai.goal.ActiveTargetGoal;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.data.DataTracker;
import net.minecraft.entity.data.TrackedData;
import net.minecraft.entity.data.TrackedDataHandlerRegistry;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Heightmap;
import net.minecraft.world.World;

/**
 * MIMIC — le baril qui mord. Il naît DORMANT depuis un
 * {@link DriftEntity} de variante {@value DriftEntity#V_MIMIC} : tant qu'il
 * dort, c'est un {@code DriftEntity} strictement identique à un baril normal
 * (même modèle, même texture — cf. {@code DriftProps.barrel}). Dès qu'un
 * joueur s'approche à ~3 blocs ou le harponne, le débris se supprime et CETTE
 * entité prend sa place, couvercle grand ouvert sur deux rangées de dents.
 *
 * <p><b>Grue / automates :</b> le piège vise le JOUEUR, jamais les machines.
 * La grue ({@code CraneBlockEntity}) scanne {@code DriftEntity.class} en
 * excluant les variantes dangereuses (6, 9) ; le mimic dormant applique la
 * même convention de son côté (cf. {@link DriftEntity#MACHINE_EXCLUDED} et la
 * garde de {@code DriftEntity.discard()}), et une fois réveillé il n'est plus
 * un {@code DriftEntity} du tout : aucun automate ne peut donc l'aspirer.</p>
 *
 * <p>Déplacement fait main (pas de navigation vanilla) : un mob de terre ne
 * sait pas suivre un joueur POSÉ SUR UN RADEAU au milieu de l'eau. Le mimic
 * nage à la surface et se cale sur la hauteur de vague, comme un débris.</p>
 */
public class MimicEntity extends HostileEntity {

    /** 0 = fermé, 20 = gueule grande ouverte (animation de révélation, client). */
    public static final TrackedData<Integer> OPEN =
            DataTracker.registerData(MimicEntity.class, TrackedDataHandlerRegistry.INTEGER);

    /** portée de morsure et cadence. */
    private static final double BITE_SQ = 4.6;
    private static final int BITE_CD = 22;

    private int biteCd;
    private int cachedSurf = Integer.MIN_VALUE;
    /** variante de débris imitée : conditionne le butin bonus. */
    private int mimicked = DriftEntity.V_BARREL;

    public MimicEntity(EntityType<? extends HostileEntity> type, World world) {
        super(type, world);
        this.experiencePoints = 12;
        setNoGravity(true);
        setPersistent();
    }

    public static DefaultAttributeContainer.Builder createMimicAttributes() {
        return HostileEntity.createHostileAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 30)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.26)   // vitesse MODÉRÉE : on peut fuir
                .add(EntityAttributes.GENERIC_ATTACK_DAMAGE, 5)
                .add(EntityAttributes.GENERIC_ARMOR, 3)
                .add(EntityAttributes.GENERIC_FOLLOW_RANGE, 24)
                .add(EntityAttributes.GENERIC_KNOCKBACK_RESISTANCE, 0.45);
    }

    @Override
    protected void initGoals() {
        this.targetSelector.add(1, new ActiveTargetGoal<>(this, PlayerEntity.class, true));
    }

    @Override
    protected void initDataTracker(DataTracker.Builder builder) {
        super.initDataTracker(builder);
        builder.add(OPEN, 0);
    }

    /** ouverture 0..1 pour le renderer (interpolée côté client). */
    public float openFraction() { return dataTracker.get(OPEN) / 20f; }

    public void setMimicked(int variant) { this.mimicked = variant; }

    /** effet de scène de la révélation — appelé une fois, au spawn. */
    public void playReveal(ServerWorld world) {
        world.playSound(null, getBlockPos(), SoundEvents.BLOCK_CHEST_OPEN, SoundCategory.HOSTILE, 1.1f, 0.55f);
        world.playSound(null, getBlockPos(), SoundEvents.ENTITY_RAVAGER_ROAR, SoundCategory.HOSTILE, 0.9f, 1.5f);
        world.spawnParticles(ParticleTypes.CRIT, getX(), getY() + 0.7, getZ(), 25, 0.4, 0.3, 0.4, 0.2);
        world.spawnParticles(ParticleTypes.SPLASH, getX(), getY() + 0.2, getZ(), 20, 0.5, 0.1, 0.5, 0.1);
        PlayerEntity near = world.getClosestPlayer(this, 24);
        if (near != null) {
            near.sendMessage(net.minecraft.text.Text.literal(
                    "§c🦷 §7Ce baril avait des DENTS."), true);
        }
    }

    @Override
    public void tick() {
        super.tick();

        // ouverture progressive du couvercle (répliquée au client par le tracker)
        int open = dataTracker.get(OPEN);
        if (!getWorld().isClient && open < 20) dataTracker.set(OPEN, open + 2);

        if (getWorld().isClient) return;
        if (biteCd > 0) biteCd--;

        // ── flottaison : même calcul qu'un débris (surface relue 1 tick sur 10) ──
        if (this.age % 10 == 0 || cachedSurf == Integer.MIN_VALUE) {
            cachedSurf = getWorld().getTopY(Heightmap.Type.MOTION_BLOCKING,
                    getBlockPos().getX(), getBlockPos().getZ());
        }
        double targetY = cachedSurf - 0.35
                + gg.echelon.harbor.game.Waves.height(getWorld(), getX(), getZ()) * 0.6;
        double vy = MathHelper.clamp((targetY - getY()) * 0.14, -0.12, 0.12);

        LivingEntity target = getTarget();
        if (target == null || !target.isAlive()) {
            // pas de proie : il repart à la dérive et fait le mort
            Vec3d cur = DriftEntity.current(getWorld()).multiply(0.03);
            setVelocity(cur.x, vy, cur.z);
        } else {
            Vec3d to = target.getPos().subtract(getPos());
            double h = Math.sqrt(to.x * to.x + to.z * to.z);
            double sp = getAttributeValue(EntityAttributes.GENERIC_MOVEMENT_SPEED) * 0.62;
            if (h > 0.01) setVelocity(to.x / h * sp, vy + Math.min(0.12, Math.max(0, to.y) * 0.08), to.z / h * sp);
            setYaw((float) (MathHelper.atan2(to.z, to.x) * 57.2957795 - 90));
            this.bodyYaw = getYaw();
            this.headYaw = getYaw();

            if (biteCd == 0 && squaredDistanceTo(target) < BITE_SQ) {
                biteCd = BITE_CD;
                target.damage(getDamageSources().mobAttack(this),
                        (float) getAttributeValue(EntityAttributes.GENERIC_ATTACK_DAMAGE));
                getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_GENERIC_EAT,
                        SoundCategory.HOSTILE, 1f, 0.5f);
                ((ServerWorld) getWorld()).spawnParticles(ParticleTypes.CRIT,
                        target.getX(), target.getY() + 1, target.getZ(), 6, 0.2, 0.2, 0.2, 0.1);
            }
        }
        move(net.minecraft.entity.MovementType.SELF, getVelocity());

        // grincement de bois humide pendant la traque
        if (this.age % 45 == 0 && getTarget() != null) {
            getWorld().playSound(null, getBlockPos(), SoundEvents.BLOCK_WOOD_STEP,
                    SoundCategory.HOSTILE, 0.9f, 0.55f);
        }
    }

    /** BUTIN BONUS : nettement au-dessus du baril qu'il imitait (c'était le prix du risque). */
    @Override
    public void onDeath(DamageSource source) {
        super.onDeath(source);
        if (getWorld().isClient) return;
        var rnd = getWorld().random;
        // le loot du débris imité, DOUBLÉ…
        for (int i = 0; i < 2; i++) {
            for (ItemStack s : DriftEntity.loot(mimicked, rnd)) dropStack(s);
        }
        // …plus la prime « tu as vaincu le piège »
        dropStack(new ItemStack(gg.echelon.harbor.HarborBlocks.ECHELONIUM, 2 + rnd.nextInt(3)));
        dropStack(new ItemStack(Items.IRON_INGOT, 2 + rnd.nextInt(3)));
        if (rnd.nextFloat() < 0.30f) dropStack(new ItemStack(gg.echelon.harbor.item.HarborKeys.RUSTY_KEY, 1));
        if (rnd.nextFloat() < 0.15f) dropStack(new ItemStack(gg.echelon.harbor.HarborNewItems.LAB_TOKEN, 1));
        if (source.getAttacker() instanceof net.minecraft.server.network.ServerPlayerEntity pl) {
            gg.echelon.harbor.game.Gold.add(pl.getUuid(), 60 + rnd.nextInt(90));
            pl.sendMessage(net.minecraft.text.Text.literal(
                    "§6🦷 §7Mimic terrassé — §fbutin bonus§7 récupéré."), true);
        }
    }

    @Override public boolean canImmediatelyDespawn(double d) { return false; }
    @Override protected boolean isDisallowedInPeaceful() { return false; }
    @Override public boolean isPushable() { return false; }
    @Override protected net.minecraft.sound.SoundEvent getAmbientSound() { return null; }

    @Override
    public void writeCustomDataToNbt(NbtCompound nbt) {
        super.writeCustomDataToNbt(nbt);
        nbt.putByte("HarborMimicked", (byte) mimicked);
        nbt.putInt("HarborOpen", dataTracker.get(OPEN));
    }

    @Override
    public void readCustomDataFromNbt(NbtCompound nbt) {
        super.readCustomDataFromNbt(nbt);
        if (nbt.contains("HarborMimicked")) mimicked = nbt.getByte("HarborMimicked");
        if (nbt.contains("HarborOpen")) dataTracker.set(OPEN, nbt.getInt("HarborOpen"));
    }
}
