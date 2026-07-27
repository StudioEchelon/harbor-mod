package gg.echelon.harbor.entity;

import net.minecraft.block.Blocks;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.mob.ZombieEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Heightmap;
import net.minecraft.world.World;

/**
 * MARCHEUR DE GLACE — l'apparition nocturne rare qui vient CHERCHER le joueur
 * sur son raft. Zombie chaussé de bottes enchantées Frost Walker II : il gèle
 * la mer sous ses pas et traverse à pied.
 *
 * <p>POURQUOI UNE AIDE MANUELLE au gel ({@link #freezeAhead}) : l'enchantement
 * vanilla ne se déclenche que si l'entité est <i>au sol</i>. Un mob lâché en
 * pleine mer nage/coule et ne pose jamais le pied — l'effet ne partirait
 * jamais. On amorce donc le chemin nous-mêmes, au niveau de la surface, avec
 * exactement la même glace éphémère que vanilla ({@code FROSTED_ICE} +
 * {@code scheduleBlockTick}) : ça fond tout seul, aucun terrain permanent
 * n'est modifié.</p>
 */
public class IceWalkerEntity extends ZombieEntity {

    /** rayon du disque gelé sous ses pieds. */
    private static final int FREEZE_RADIUS = 2;
    /** cadence du gel manuel (ticks) — 21 blocs max toutes les 10 ticks. */
    private static final int FREEZE_PERIOD = 10;

    public IceWalkerEntity(EntityType<? extends ZombieEntity> type, World world) {
        super(type, world);
        this.experiencePoints = 11;
        if (!world.isClient) equipFrostBoots();
    }

    public static DefaultAttributeContainer.Builder createIceWalkerAttributes() {
        return ZombieEntity.createZombieAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 26)
                .add(EntityAttributes.GENERIC_ATTACK_DAMAGE, 4.5)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.25)
                .add(EntityAttributes.GENERIC_ARMOR, 4)
                .add(EntityAttributes.GENERIC_FOLLOW_RANGE, 48)   // il vient de LOIN
                .add(EntityAttributes.GENERIC_KNOCKBACK_RESISTANCE, 0.2);
    }

    /** vraies bottes Frost Walker II — l'enchantement fait le reste sur la glace. */
    private void equipFrostBoots() {
        ItemStack boots = new ItemStack(Items.IRON_BOOTS);
        var reg = getWorld().getRegistryManager().get(RegistryKeys.ENCHANTMENT);
        reg.getEntry(net.minecraft.enchantment.Enchantments.FROST_WALKER.getValue())
                .ifPresent(entry -> boots.addEnchantment(entry, 2));
        boots.set(net.minecraft.component.DataComponentTypes.CUSTOM_NAME,
                Text.literal("§bBottes de givre"));
        equipStack(EquipmentSlot.FEET, boots);
        setEquipmentDropChance(EquipmentSlot.FEET, 0.08f);
        setCanPickUpLoot(false);
    }

    /** il ne se transforme pas en noyé : c'est tout l'intérêt, il RESTE en surface. */
    @Override protected boolean canConvertInWater() { return false; }

    @Override
    public void tick() {
        super.tick();
        if (getWorld().isClient) return;
        ServerWorld world = (ServerWorld) getWorld();

        if (this.age % FREEZE_PERIOD == 0) freezeAhead(world);

        if (this.age % 8 == 0) {
            world.spawnParticles(ParticleTypes.SNOWFLAKE, getX(), getY() + 1.2, getZ(),
                    2, 0.3, 0.4, 0.3, 0.01);
        }
        // s'il s'est fait couler, il remonte : sa place est à la surface
        if (isSubmergedInWater()) {
            setVelocity(getVelocity().add(0, 0.035, 0));
            velocityModified = true;
        }
    }

    /** gèle le disque de surface autour de lui (glace éphémère, comme vanilla). */
    private void freezeAhead(ServerWorld world) {
        int surf = world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, getBlockPos().getX(), getBlockPos().getZ()) - 1;
        // ne gèle que s'il est effectivement au niveau de l'eau (pas au fond, pas en l'air)
        if (Math.abs(getY() - surf) > 3.0) return;
        BlockPos.Mutable p = new BlockPos.Mutable();
        for (int dx = -FREEZE_RADIUS; dx <= FREEZE_RADIUS; dx++) {
            for (int dz = -FREEZE_RADIUS; dz <= FREEZE_RADIUS; dz++) {
                if (dx * dx + dz * dz > FREEZE_RADIUS * FREEZE_RADIUS) continue;
                p.set(getBlockPos().getX() + dx, surf, getBlockPos().getZ() + dz);
                var fluid = world.getFluidState(p);
                if (!fluid.isStill() || !fluid.isIn(FluidTags.WATER)) continue;
                if (!world.getBlockState(p.up()).isAir()) continue;
                if (!world.getBlockState(p).getBlock().equals(Blocks.WATER)) continue;
                world.setBlockState(p, Blocks.FROSTED_ICE.getDefaultState());
                world.scheduleBlockTick(p.toImmutable(), Blocks.FROSTED_ICE, 60 + random.nextInt(60));
            }
        }
    }

    @Override
    public void onDeath(DamageSource source) {
        super.onDeath(source);
        if (getWorld().isClient) return;
        dropStack(new ItemStack(Items.ROTTEN_FLESH, 1 + random.nextInt(2)));
        dropStack(new ItemStack(Items.PACKED_ICE, 1 + random.nextInt(2)));
        if (random.nextFloat() < 0.15f) dropStack(new ItemStack(Items.BLUE_ICE));
        if (source.getAttacker() instanceof net.minecraft.server.network.ServerPlayerEntity spl) {
            gg.echelon.harbor.game.Jobs.addXp(spl, gg.echelon.harbor.game.Jobs.Job.CHASSEUR, 16);
        }
    }
}
