package gg.echelon.harbor.entity;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.boss.BossBar;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.projectile.TridentEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * AMIRAL NOYÉ — mini-boss « mobilité ». Bicorne, trident, il est chez lui dans
 * l'eau et vient chercher le joueur jusque sous son raft.
 *
 * <p>Phase 1 : CHARGE sous-marine toutes les ~10 s (impulsion droite vers la
 * cible, traînée de bulles) + appel de 2 noyés corsaires toutes les ~30 s.<br>
 * Phase 2 (≤ 50 % PV) : charges deux fois plus fréquentes et JET DE TRIDENT à
 * distance — il cesse d'être « esquivable en restant hors de l'eau ».</p>
 *
 * <p>Le cap d'escorte ({@link #ESCORT_CAP}) compte les corsaires vivants dans
 * 48 blocs, toutes provenances confondues : c'est volontaire ici, l'escorte ne
 * doit pas s'ajouter à un banc déjà spawné naturellement.</p>
 */
public class DrownedAdmiralEntity extends UndeadBossEntity {

    private static final int CHARGE_CD_P1 = 200;
    private static final int CHARGE_CD_P2 = 110;
    private static final int CALL_CD = 600;
    private static final int TRIDENT_CD = 140;
    private static final int ESCORT_CAP = 6;

    private int chargeCd = 120;
    private int callCd = 200;
    private int tridentCd = TRIDENT_CD;
    /** ticks restants de la charge en cours (rendu : corps penché). */
    private int charging = 0;

    public DrownedAdmiralEntity(EntityType<? extends HostileEntity> type, World world) {
        super(type, world);
        this.experiencePoints = 160;
        // cf. SeaArcherEntity : la navigation amphibie EXIGE un contrôle de nage
        // assorti, sans quoi l'amiral coule au fond dès qu'il quitte la surface.
        this.moveControl = new net.minecraft.entity.ai.control.AquaticMoveControl(this, 85, 10, 0.14f, 0.7f, true);
        this.setPathfindingPenalty(net.minecraft.entity.ai.pathing.PathNodeType.WATER, 0.0f);
        if (!world.isClient) {
            ItemStack trident = new ItemStack(Items.TRIDENT);
            trident.set(net.minecraft.component.DataComponentTypes.CUSTOM_NAME,
                    Text.literal("§3Trident de l'Amiral"));
            equipStack(EquipmentSlot.MAINHAND, trident);
            setEquipmentDropChance(EquipmentSlot.MAINHAND, 0f);
        }
    }

    public static DefaultAttributeContainer.Builder createDrownedAdmiralAttributes() {
        return HostileEntity.createHostileAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 220)
                .add(EntityAttributes.GENERIC_ATTACK_DAMAGE, 10)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.31)
                .add(EntityAttributes.GENERIC_ARMOR, 7)
                .add(EntityAttributes.GENERIC_FOLLOW_RANGE, 44)
                .add(EntityAttributes.GENERIC_KNOCKBACK_RESISTANCE, 0.6)
                .add(EntityAttributes.GENERIC_WATER_MOVEMENT_EFFICIENCY, 1.0);
    }

    @Override protected Text bossName() { return Text.literal("☠ L'AMIRAL NOYÉ"); }
    @Override protected BossBar.Color barColor() { return BossBar.Color.BLUE; }
    @Override protected int goldReward() { return 380; }

    @Override
    protected ItemStack trophy() {
        return new ItemStack(gg.echelon.harbor.HarborUndead.ADMIRAL_TRICORNE);
    }

    @Override
    protected net.minecraft.entity.ai.pathing.EntityNavigation createNavigation(World world) {
        return new net.minecraft.entity.ai.pathing.AmphibiousSwimNavigation(this, world);
    }

    @Override public boolean isPushedByFluids() { return false; }

    /** état de charge, lu par le rendu. */
    public boolean isCharging() { return charging > 0; }

    @Override
    protected void onPhase2(ServerWorld world) {
        chargeCd = 30;
        callDrowned(world, 2);
        world.spawnParticles(ParticleTypes.BUBBLE_COLUMN_UP, getX(), getY(), getZ(), 60, 1.2, 1.5, 1.2, 0.1);
    }

    @Override
    protected void tickBoss(ServerWorld world) {
        if (charging > 0) {
            charging--;
            world.spawnParticles(ParticleTypes.BUBBLE, getX(), getY() + 1.0, getZ(), 4, 0.4, 0.4, 0.4, 0.05);
        }
        if (this.age % 10 == 0 && isTouchingWater()) {
            world.spawnParticles(ParticleTypes.BUBBLE_POP, getX(), getY() + 1.6, getZ(), 2, 0.3, 0.3, 0.3, 0.01);
        }

        LivingEntity target = getTarget();
        if (target == null || !target.isAlive()) return;
        double d2 = squaredDistanceTo(target);

        // ── ESCORTE ────────────────────────────────────────────────────
        if (--callCd <= 0 && d2 < 40 * 40) {
            callCd = CALL_CD;
            callDrowned(world, 2 + random.nextInt(2));
        }

        // ── CHARGE : impulsion droite vers la cible ────────────────────
        if (--chargeCd <= 0 && d2 > 9 && d2 < 26 * 26) {
            chargeCd = phase2 ? CHARGE_CD_P2 : CHARGE_CD_P1;
            charging = 24;
            Vec3d dir = target.getPos().add(0, 0.4, 0).subtract(getPos()).normalize();
            double power = phase2 ? 1.35 : 1.05;
            setVelocity(dir.multiply(power));
            velocityModified = true;
            world.playSound(null, getBlockPos(), SoundEvents.ENTITY_DOLPHIN_ATTACK,
                    SoundCategory.HOSTILE, 1.4f, 0.6f);
        }

        // ── JET DE TRIDENT : phase 2 seulement, sur cible hors de portée ──
        if (phase2 && --tridentCd <= 0 && d2 > 25 && d2 < 30 * 30 && getVisibilityCache().canSee(target)) {
            tridentCd = TRIDENT_CD;
            throwTrident(world, target);
        }
    }

    private void throwTrident(ServerWorld world, LivingEntity target) {
        ItemStack stack = new ItemStack(Items.TRIDENT);
        TridentEntity spear = new TridentEntity(world, this, stack);
        spear.setPosition(getX(), getEyeY() - 0.1, getZ());
        spear.setDamage(9.0);
        // pickupType par défaut : DISALLOWED côté PersistentProjectileEntity créé
        // par un mob — pas de trident gratuit à ramasser.
        spear.pickupType = net.minecraft.entity.projectile.PersistentProjectileEntity.PickupPermission.DISALLOWED;
        double dx = target.getX() - getX();
        double dz = target.getZ() - getZ();
        double dy = target.getBodyY(0.4) - spear.getY();
        double flat = Math.sqrt(dx * dx + dz * dz);
        spear.setVelocity(dx, dy + flat * 0.08, dz, 1.5f, 4.0f);
        world.spawnEntity(spear);
        world.playSound(null, getBlockPos(), SoundEvents.ITEM_TRIDENT_THROW.value(),
                SoundCategory.HOSTILE, 1.2f, 0.8f);
    }

    /** appelle une escorte de noyés corsaires — PUBLIC (réutilisable lune de sang). */
    public void callDrowned(ServerWorld world, int count) {
        int alive = world.getEntitiesByClass(CorsairDrownedEntity.class,
                getBoundingBox().expand(48), e -> e.isAlive()).size();
        int room = ESCORT_CAP - alive;
        if (room <= 0) return;
        count = Math.min(count, room);

        world.playSound(null, getBlockPos(), SoundEvents.ENTITY_ELDER_GUARDIAN_CURSE,
                SoundCategory.HOSTILE, 1.0f, 1.4f);
        for (int i = 0; i < count; i++) {
            double a = random.nextDouble() * Math.PI * 2;
            double r = 3.0 + random.nextDouble() * 3.0;
            double x = getX() + Math.cos(a) * r, z = getZ() + Math.sin(a) * r;
            CorsairDrownedEntity mate = gg.echelon.harbor.HarborUndead.CORSAIR_DROWNED.create(world);
            if (mate == null) continue;
            mate.refreshPositionAndAngles(x, getY(), z, random.nextFloat() * 360f, 0);
            mate.setTarget(getTarget());
            world.spawnEntity(mate);
            world.spawnParticles(ParticleTypes.BUBBLE_COLUMN_UP, x, getY(), z, 20, 0.3, 0.6, 0.3, 0.05);
        }
    }

    @Override protected net.minecraft.sound.SoundEvent getAmbientSound() { return SoundEvents.ENTITY_DROWNED_AMBIENT; }
    @Override protected net.minecraft.sound.SoundEvent getHurtSound(net.minecraft.entity.damage.DamageSource s) { return SoundEvents.ENTITY_DROWNED_HURT; }
    @Override protected net.minecraft.sound.SoundEvent getDeathSound() { return SoundEvents.ENTITY_DROWNED_DEATH; }
    @Override public float getSoundPitch() { return 0.6f; }
}
