package gg.echelon.harbor.entity;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.MovementType;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * Requin : rôde en cercle autour des joueurs à l'eau (aileron en surface),
 * fonce par à-coups, mord au contact puis repart tourner. IA manuelle
 * (pas de goals vanilla) — mouvement fluide contrôlé en direct.
 */
public class SharkEntity extends HostileEntity {

    private double orbit = Math.random() * Math.PI * 2;
    private int lungeTimer = 0;
    private int biteCd = 0;
    /** PERF : cible et hardiesse rafraîchies 1 tick sur 5 (cf. tick()). */
    private PlayerEntity cachedTarget;
    private float cachedRage;

    public SharkEntity(EntityType<? extends HostileEntity> type, World world) {
        super(type, world);
        this.experiencePoints = 12;
    }

    @Override protected void initGoals() {}   // IA 100 % manuelle

    /** cuir de requin (armures sharkskin/wetsuit) + viande crue (cuisine). */
    @Override
    public void onDeath(net.minecraft.entity.damage.DamageSource source) {
        super.onDeath(source);
        if (!getWorld().isClient) {
            dropStack(new net.minecraft.item.ItemStack(
                    gg.echelon.harbor.HarborArmor.SHARK_LEATHER, 1 + random.nextInt(2)));
            // viande de requin crue : ingrédient de cooked_shark_meat / sushi…
            dropStack(new net.minecraft.item.ItemStack(
                    gg.echelon.harbor.HarborFoods.RAW_SHARK_MEAT, 1 + random.nextInt(2)));
        }
    }

    public static DefaultAttributeContainer.Builder createSharkAttributes() {
        return HostileEntity.createHostileAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 32)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.6)
                .add(EntityAttributes.GENERIC_FOLLOW_RANGE, 48)
                .add(EntityAttributes.GENERIC_KNOCKBACK_RESISTANCE, 0.6);
    }

    @Override
    public void travel(Vec3d input) {
        if (isTouchingWater()) {
            move(MovementType.SELF, getVelocity());   // on gère tout nous-mêmes
        } else {
            super.travel(input);
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (getWorld().isClient) return;

        if (!isTouchingWater()) {
            // BUG : travel() délègue déjà à super.travel() hors de l'eau, qui
            // applique la gravité vanilla ; ce -0.05 supplémentaire la doublait,
            // un requin échoué tombait deux fois trop vite.
            setVelocity(getVelocity().multiply(0.96));
            return;
        }

        // PERF : getClosestPlayer() balaie tous les joueurs du monde. À 20 Hz,
        // multiplié par le nombre de requins (jusqu'à 3 par joueur), c'était le
        // plus gros consommateur de scans du mod. La cible est rafraîchie tous
        // les 5 ticks (0,25 s) : imperceptible, 5× moins de scans.
        if (this.age % 5 == 0 || cachedRage == 0f) {
            // NUITS VARIABLES : plus la nuit est noire, plus le requin est hardi
            // (détection plus loin, charges plus fréquentes, cercle plus serré).
            cachedRage = gg.echelon.harbor.game.Nights.dangerMul(getWorld());
            cachedTarget = getWorld().getClosestPlayer(this, 28 * cachedRage);
        }
        float rage = cachedRage;
        PlayerEntity target = cachedTarget;
        if (target != null && (!target.isAlive() || target.isRemoved())) target = null;

        boolean targetInWater = target != null
                && (target.isTouchingWater() || (target.hasVehicle() && target.getVehicle().isTouchingWater()));

        // de temps en temps, le requin CROQUE un bloc de radeau en bord d'eau
        if (this.age % 20 == 0 && random.nextFloat() < 1f / 140f) {
            tryBiteRaft();
        }

        Vec3d desired;
        double speed;
        if (!targetInWater) {
            // errance lente ; despawn si plus personne dans le coin
            if (target == null && this.age % 100 == 0
                    && getWorld().getClosestPlayer(this, 64) == null) {
                discard();
                return;
            }
            orbit += 0.012;
            desired = new Vec3d(Math.cos(orbit), 0, Math.sin(orbit));
            speed = 0.10;
        } else if (lungeTimer > 0) {
            // CHARGE : droit sur la proie
            lungeTimer--;
            desired = target.getPos().add(0, -0.3, 0).subtract(getPos());
            speed = 0.52;
        } else {
            // RÔDE : cercle de 6,5 blocs autour de la proie, sous la surface
            orbit += 0.038;
            double ringR = 6.5 / rage;                       // nuit d'encre : il colle
            Vec3d ring = target.getPos().add(Math.cos(orbit) * ringR, -1.0, Math.sin(orbit) * ringR);
            desired = ring.subtract(getPos());
            speed = 0.30 * (0.85f + 0.15f * rage);
            if (this.age % Math.max(60, (int) (150 / rage)) == 0
                    && getWorld().random.nextFloat() < 0.75f) {
                lungeTimer = 34;
                getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_DOLPHIN_ATTACK,
                        SoundCategory.HOSTILE, 0.9f, 0.55f);
            }
        }

        if (desired.lengthSquared() > 0.01) {
            Vec3d v = desired.normalize().multiply(speed);
            setVelocity(getVelocity().multiply(0.72).add(v.multiply(0.28)));
        }

        // orientation dans le sens de la nage
        Vec3d vel = getVelocity();
        if (vel.horizontalLength() > 0.03) {
            float yaw = (float) Math.toDegrees(MathHelper.atan2(-vel.x, vel.z));
            setYaw(yaw); this.bodyYaw = yaw; this.headYaw = yaw;
            setPitch((float) -Math.toDegrees(MathHelper.atan2(vel.y, vel.horizontalLength())));
        }

        // MORSURE au contact
        if (biteCd > 0) biteCd--;
        if (targetInWater && biteCd == 0 && squaredDistanceTo(target) < 3.4) {
            target.damage(getWorld().getDamageSources().mobAttack(this), 7f);
            Vec3d kb = target.getPos().subtract(getPos()).normalize();
            target.addVelocity(kb.x * 0.6, 0.3, kb.z * 0.6);
            target.velocityModified = true;
            getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_FOX_BITE,
                    SoundCategory.HOSTILE, 1f, 0.6f);
            biteCd = 55;
            lungeTimer = 0;
            orbit += Math.PI * 0.8;   // repart tourner de l'autre côté
        }
    }

    /** croque un bloc de radeau en bord d'eau : dégât matériel, bloc droppé. */
    private void tryBiteRaft() {
        var world = getWorld();
        net.minecraft.util.math.BlockPos base = getBlockPos();
        for (int tries = 0; tries < 10; tries++) {
            int dx = random.nextInt(7) - 3, dy = random.nextInt(3) - 1, dz = random.nextInt(7) - 3;
            net.minecraft.util.math.BlockPos p = base.add(dx, dy, dz);
            var state = world.getBlockState(p);
            if (state.isAir() || !state.isSolidBlock(world, p)) continue;
            if (world.getBlockEntity(p) != null) continue;           // jamais les coffres/machines
            if (state.getHardness(world, p) < 0 || state.getHardness(world, p) > 3f) continue;
            // uniquement un bloc qui touche l'eau (bord de radeau)
            boolean nearWater = false;
            for (var d : net.minecraft.util.math.Direction.values()) {
                if (world.getFluidState(p.offset(d)).isIn(net.minecraft.registry.tag.FluidTags.WATER)) {
                    nearWater = true;
                    break;
                }
            }
            if (!nearWater) continue;

            world.breakBlock(p, true, this);   // drop : récupérable
            world.playSound(null, p, SoundEvents.ENTITY_FOX_BITE, SoundCategory.HOSTILE, 1.2f, 0.5f);
            world.playSound(null, p, SoundEvents.ENTITY_GENERIC_SPLASH, SoundCategory.HOSTILE, 1f, 0.7f);
            ((net.minecraft.server.world.ServerWorld) world).spawnParticles(
                    net.minecraft.particle.ParticleTypes.SPLASH,
                    p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5, 25, 0.6, 0.4, 0.6, 0.15);
            PlayerEntity owner = world.getClosestPlayer(p.getX(), p.getY(), p.getZ(), 24, false);
            if (owner != null) {
                owner.sendMessage(net.minecraft.text.Text.literal("§c🦈 Un requin croque ton radeau !"), true);
            }
            return;
        }
    }

    @Override protected SoundEvent getHurtSound(DamageSource source) { return SoundEvents.ENTITY_DOLPHIN_HURT; }
    @Override protected SoundEvent getDeathSound() { return SoundEvents.ENTITY_DOLPHIN_DEATH; }
    @Override public float getSoundPitch() { return 0.55f; }
    @Override
    public boolean isInvulnerableTo(DamageSource source) {
        // un requin ne se noie pas
        return source.isOf(net.minecraft.entity.damage.DamageTypes.DROWN) || super.isInvulnerableTo(source);
    }
}
