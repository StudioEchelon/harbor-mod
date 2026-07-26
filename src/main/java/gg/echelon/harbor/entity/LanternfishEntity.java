package gg.echelon.harbor.entity;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.passive.SchoolingFishEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.ServerWorldAccess;
import net.minecraft.world.World;

/**
 * POISSON-LANTERNE — banc bioluminescent des abysses. Ne spawn que sous
 * DEEP_Y (colonne d'eau profonde de la dimension océan).
 */
public class LanternfishEntity extends SchoolingFishEntity {

    /** au-dessus de cette hauteur, pas de poissons des profondeurs. */
    public static final int DEPTH_BELOW_SEA = 80;

    public LanternfishEntity(EntityType<? extends SchoolingFishEntity> type, World world) {
        super(type, world);
    }

    /** écaille luminescente (armure lanternscale) + chair crue (cuisine). */
    @Override
    public void onDeath(net.minecraft.entity.damage.DamageSource source) {
        super.onDeath(source);
        if (!getWorld().isClient) {
            if (random.nextFloat() < 0.6f) {
                dropStack(new net.minecraft.item.ItemStack(
                        gg.echelon.harbor.HarborArmor.LANTERN_SCALE));
            }
            // poisson-lanterne cru : ingrédient de la chaîne cuisine (cooked_lanternfish…)
            dropStack(new net.minecraft.item.ItemStack(
                    gg.echelon.harbor.HarborFoods.RAW_LANTERNFISH));
        }
    }

    public static boolean canSpawnDeep(EntityType<? extends SchoolingFishEntity> type,
                                       ServerWorldAccess world, SpawnReason reason,
                                       BlockPos pos, net.minecraft.util.math.random.Random random) {
        return pos.getY() < world.getSeaLevel() - DEPTH_BELOW_SEA && world.getFluidState(pos).isIn(net.minecraft.registry.tag.FluidTags.WATER);
    }

    @Override
    public int getMaxGroupSize() { return 8; }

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
