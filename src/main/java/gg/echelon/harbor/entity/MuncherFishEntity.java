package gg.echelon.harbor.entity;

import net.minecraft.block.CropBlock;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.passive.SchoolingFishEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * POISSON-GLOUTON — farceur rare : nage au bord des rafts, et si une culture
 * pousse à ≤2 blocs de l'eau (hauteur d'eau ±2), il SAUTE hors de l'eau en
 * arc, la croque au passage (breakBlock sans drop) et replonge dans un splash.
 * Repart après 2 repas ou ~90 s.
 */
public class MuncherFishEntity extends SchoolingFishEntity {

    private int meals = 0;
    private int lifeTicks = 0;
    private int scanCooldown = 40;
    /** culture visée pendant le saut (null = pas en saut). */
    private BlockPos jumpTarget = null;
    private int jumpTicks = 0;
    private boolean wasInWater = true;

    public MuncherFishEntity(EntityType<? extends SchoolingFishEntity> type, World world) {
        super(type, world);
    }

    @Override
    public int getMaxGroupSize() { return 1; }   // solitaire

    @Override
    public ItemStack getBucketItem() { return new ItemStack(Items.COD_BUCKET); }

    @Override
    public void tick() {
        super.tick();
        if (getWorld().isClient) return;

        lifeTicks++;
        // rassasié ou lassé → replonge au large et disparaît
        // BUG : un glouton retombé SUR le pont d'un raft n'est jamais
        // isTouchingWater() → il « return »ait à l'infini : entité immortelle,
        // immobile, qui continue de ticker pour toujours. Garde-fou absolu.
        if (lifeTicks > 3600) { discard(); return; }
        if (meals >= 2 || lifeTicks > 1800) {
            if (isTouchingWater()) {
                splash(0.6f);
                discard();
            }
            return;
        }

        if (jumpTarget != null) {
            tickJump();
            return;
        }

        // repérage périodique d'une culture au bord de l'eau
        if (--scanCooldown <= 0) {
            scanCooldown = 40;
            if (isTouchingWater()) {
                BlockPos crop = findEdgeCrop();
                if (crop != null) startJump(crop);
            }
        }
    }

    /** cherche un CropBlock proche du bord : ≤6 blocs à l'horizontale, y ±2. */
    private BlockPos findEdgeCrop() {
        var world = getWorld();
        BlockPos base = getBlockPos();
        for (int tries = 0; tries < 10; tries++) {
            int dx = random.nextInt(13) - 6, dz = random.nextInt(13) - 6;
            int dy = random.nextInt(5) - 2;
            BlockPos p = base.add(dx, dy, dz);
            if (!world.isChunkLoaded(p.getX() >> 4, p.getZ() >> 4)) continue;
            if (!(world.getBlockState(p).getBlock() instanceof CropBlock)) continue;
            // la culture doit être à ≤2 blocs de l'eau (bord de raft)
            boolean nearWater = false;
            for (int wx = -2; wx <= 2 && !nearWater; wx++) {
                for (int wz = -2; wz <= 2 && !nearWater; wz++) {
                    if (world.getFluidState(p.add(wx, -1, wz))
                            .isIn(net.minecraft.registry.tag.FluidTags.WATER)) nearWater = true;
                }
            }
            if (nearWater) return p;
        }
        return null;
    }

    /** impulsion en arc vers la culture. */
    private void startJump(BlockPos crop) {
        jumpTarget = crop;
        jumpTicks = 0;
        Vec3d to = Vec3d.ofCenter(crop).subtract(getPos());
        double hd = Math.max(0.5, to.horizontalLength());
        double vx = to.x / hd, vz = to.z / hd;
        double hSpeed = Math.min(0.65, 0.22 + hd * 0.11);
        setVelocity(vx * hSpeed, 0.55 + Math.max(0, to.y) * 0.12, vz * hSpeed);
        this.velocityDirty = true;
        splash(1f);
    }

    private void tickJump() {
        jumpTicks++;
        var world = getWorld();

        // croque la culture au passage
        if (world.isChunkLoaded(jumpTarget.getX() >> 4, jumpTarget.getZ() >> 4)
                && world.getBlockState(jumpTarget).getBlock() instanceof CropBlock
                && squaredDistanceTo(Vec3d.ofCenter(jumpTarget)) < 2.6) {
            world.breakBlock(jumpTarget, false, this);   // pas de drop : mangée !
            world.playSound(null, jumpTarget, SoundEvents.ENTITY_GENERIC_EAT,
                    SoundCategory.NEUTRAL, 1f, 0.8f);
            meals++;
            PlayerEntity owner = world.getClosestPlayer(this, 24);
            if (owner != null) {
                owner.sendMessage(net.minecraft.text.Text.literal(
                        "§b🐟 Un poisson glouton dévore tes cultures !"), true);
            }
            jumpTarget = null;
        }

        // retour à l'eau (ou timeout de saut)
        boolean inWater = isTouchingWater();
        if (inWater && !wasInWater) splash(1f);
        wasInWater = inWater;
        if ((inWater && jumpTicks > 10) || jumpTicks > 60) jumpTarget = null;
    }

    private void splash(float volume) {
        getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_GENERIC_SPLASH,
                SoundCategory.NEUTRAL, volume, 0.9f + random.nextFloat() * 0.3f);
        if (getWorld() instanceof net.minecraft.server.world.ServerWorld sw) {
            sw.spawnParticles(net.minecraft.particle.ParticleTypes.SPLASH,
                    getX(), getY() + 0.2, getZ(), 12, 0.4, 0.2, 0.4, 0.12);
        }
    }

    @Override
    protected void dropLoot(DamageSource source, boolean causedByPlayer) {
        dropStack(new ItemStack(Items.COD));
    }

    @Override protected SoundEvent getFlopSound() { return SoundEvents.ENTITY_COD_FLOP; }
    @Override protected SoundEvent getAmbientSound() { return SoundEvents.ENTITY_COD_AMBIENT; }
    @Override protected SoundEvent getHurtSound(DamageSource source) { return SoundEvents.ENTITY_COD_HURT; }
    @Override protected SoundEvent getDeathSound() { return SoundEvents.ENTITY_COD_DEATH; }
}
