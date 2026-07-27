package gg.echelon.harbor.entity;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.damage.DamageTypes;
import net.minecraft.entity.mob.SkeletonEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.world.World;

/**
 * SQUELETTE D'ÉQUIPAGE — l'archer de l'épave. Tire des flèches comme un
 * squelette vanilla (IA d'arc héritée), mais la mer ne le gêne pas :
 * il ne se noie pas, il nage correctement, et le soleil ne le consume PAS
 * tant qu'il a la tête sous l'eau (l'eau fait écran).
 *
 * <p>C'est aussi le sbire invoqué par la {@link ReefWitchEntity} et le
 * {@link SkeletonKingEntity} — d'où le compteur d'invocation
 * {@link #summonedBy} qui permet aux invocateurs de plafonner leur meute.</p>
 */
public class CrewSkeletonEntity extends SkeletonEntity {

    /** id de l'invocateur (0 = spawn naturel) — sert au cap de meute. */
    private int summonedBy = 0;
    /** durée de vie des sbires invoqués (ticks) ; ≤ 0 = illimitée. */
    private int summonLife = 0;

    public CrewSkeletonEntity(EntityType<? extends SkeletonEntity> type, World world) {
        super(type, world);
        this.experiencePoints = 7;
        // même attelage que SeaArcherEntity : navigation amphibie SANS contrôle
        // de nage assorti = un mob qui path dans l'eau puis coule au fond.
        this.moveControl = new net.minecraft.entity.ai.control.AquaticMoveControl(this, 85, 10, 0.12f, 0.6f, true);
        this.setPathfindingPenalty(net.minecraft.entity.ai.pathing.PathNodeType.WATER, 0.0f);
        if (!world.isClient) {
            ItemStack bow = new ItemStack(Items.BOW);
            equipStack(EquipmentSlot.MAINHAND, bow);   // (re)déclenche updateAttackType()
            setEquipmentDropChance(EquipmentSlot.MAINHAND, 0.06f);
            setCanPickUpLoot(false);
        }
    }

    public static DefaultAttributeContainer.Builder createCrewSkeletonAttributes() {
        return SkeletonEntity.createAbstractSkeletonAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 22)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.26)
                .add(EntityAttributes.GENERIC_ARMOR, 2)
                .add(EntityAttributes.GENERIC_FOLLOW_RANGE, 28)
                .add(EntityAttributes.GENERIC_WATER_MOVEMENT_EFFICIENCY, 0.8);
    }

    /** marque ce squelette comme sbire de {@code ownerId}, mortel après {@code lifeTicks}. */
    public void markSummoned(int ownerId, int lifeTicks) {
        this.summonedBy = ownerId;
        this.summonLife = lifeTicks;
    }

    public int summonedBy() { return summonedBy; }

    @Override
    protected net.minecraft.entity.ai.pathing.EntityNavigation createNavigation(World world) {
        return new net.minecraft.entity.ai.pathing.AmphibiousSwimNavigation(this, world);
    }

    @Override public boolean isPushedByFluids() { return false; }

    @Override
    public boolean isInvulnerableTo(DamageSource source) {
        return source.isOf(DamageTypes.DROWN) || super.isInvulnerableTo(source);
    }

    /** l'eau fait écran au soleil : immergé, il ne brûle pas. */
    @Override
    public boolean isAffectedByDaylight() {
        return !isTouchingWater() && super.isAffectedByDaylight();
    }

    @Override
    public void tick() {
        super.tick();
        if (getWorld().isClient) return;
        if (summonLife > 0 && --summonLife == 0) {
            ((ServerWorld) getWorld()).spawnParticles(ParticleTypes.SOUL,
                    getX(), getY() + 0.8, getZ(), 12, 0.3, 0.5, 0.3, 0.02);
            discard();
        }
    }

    @Override
    public void onDeath(DamageSource source) {
        super.onDeath(source);
        if (getWorld().isClient || summonedBy != 0) return;   // les sbires ne loot pas
        dropStack(new ItemStack(Items.BONE, 1 + random.nextInt(2)));
        dropStack(new ItemStack(Items.ARROW, random.nextInt(3)));
        if (random.nextFloat() < 0.08f) dropStack(new ItemStack(Items.PRISMARINE_SHARD));
        if (source.getAttacker() instanceof net.minecraft.server.network.ServerPlayerEntity spl) {
            gg.echelon.harbor.game.Jobs.addXp(spl, gg.echelon.harbor.game.Jobs.Job.CHASSEUR, 8);
        }
    }
}
