package gg.echelon.harbor.entity;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.passive.SchoolingFishEntity;
import net.minecraft.entity.SpawnReason;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.ServerWorldAccess;
import net.minecraft.world.World;

/**
 * BAUDROIE DES ABYSSES — solitaire, massive, leurre lumineux. Spawn rare,
 * uniquement très profond.
 */
public class AbyssAnglerEntity extends SchoolingFishEntity {

    public static final int DEPTH_BELOW_SEA = 160;

    public AbyssAnglerEntity(EntityType<? extends SchoolingFishEntity> type, World world) {
        super(type, world);
    }

    public static boolean canSpawnVeryDeep(EntityType<? extends SchoolingFishEntity> type,
                                           ServerWorldAccess world, SpawnReason reason,
                                           BlockPos pos, net.minecraft.util.math.random.Random random) {
        return pos.getY() < world.getSeaLevel() - DEPTH_BELOW_SEA && world.getFluidState(pos).isIn(net.minecraft.registry.tag.FluidTags.WATER);
    }

    /** baudroie crue : ingrédient de grilled_anglerfish (souffle long). */
    @Override
    public void onDeath(net.minecraft.entity.damage.DamageSource source) {
        super.onDeath(source);
        if (!getWorld().isClient) {
            dropStack(new ItemStack(
                    gg.echelon.harbor.HarborFoods.RAW_ANGLERFISH, 1 + random.nextInt(2)));
        }
    }

    @Override
    public int getMaxGroupSize() { return 1; }   // solitaire

    @Override
    public ItemStack getBucketItem() { return new ItemStack(Items.COD_BUCKET); }

    @Override
    protected SoundEvent getFlopSound() { return SoundEvents.ENTITY_COD_FLOP; }

    @Override
    protected SoundEvent getAmbientSound() { return SoundEvents.ENTITY_COD_AMBIENT; }

    @Override
    protected SoundEvent getHurtSound(net.minecraft.entity.damage.DamageSource source) {
        return SoundEvents.ENTITY_COD_HURT;
    }

    @Override
    protected SoundEvent getDeathSound() { return SoundEvents.ENTITY_COD_DEATH; }
}
