package gg.echelon.harbor.entity;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * TORTUE-COFFRE — passive, RARE. Porte un mini-coffre sur le dos.
 * La NOURRIR (kelp / herbe de mer) ouvre le coffre : elle « offre » un loot
 * (pépites d'or, parfois nautile, très rarement cœur de la mer), puis se
 * referme ~60 s. La TUER ne rapporte RIEN (c'est le principe) — protéger,
 * pas chasser.
 */
public class ChestTurtleEntity extends SeaFaunaEntity {

    private static final int FEED_COOLDOWN = 1200;   // 60 s entre deux cadeaux
    private double wanderAngle = Math.random() * Math.PI * 2;
    private int feedCd = 0;

    public ChestTurtleEntity(EntityType<? extends ChestTurtleEntity> type, World world) {
        super(type, world);
    }

    public static DefaultAttributeContainer.Builder createTurtleAttributes() {
        return MobEntity.createMobAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 24)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.3)
                .add(EntityAttributes.GENERIC_KNOCKBACK_RESISTANCE, 0.8);
    }

    @Override
    protected void tickSea() {
        if (feedCd > 0) feedCd--;
        // errance placide près de la surface, grands arcs lents
        wanderAngle += 0.006;
        double surfY = getWorld() instanceof ServerWorld sw
                && gg.echelon.harbor.game.Rafts.isSeaWorld(sw)
                ? gg.echelon.harbor.game.Rafts.seaSurfaceY(sw) : getY();
        Vec3d aim = new Vec3d(Math.cos(wanderAngle), 0, Math.sin(wanderAngle));
        double dy = (surfY - 2.5) - getY();
        steer(aim.add(0, Math.signum(dy) * 0.25, 0), 0.055);
        faceVelocity();
    }

    @Override
    protected ActionResult interactMob(PlayerEntity player, Hand hand) {
        ItemStack held = player.getStackInHand(hand);
        boolean food = held.isOf(Items.KELP) || held.isOf(Items.SEAGRASS);
        if (!food) return super.interactMob(player, hand);
        if (getWorld().isClient) return ActionResult.SUCCESS;

        ServerWorld world = (ServerWorld) getWorld();
        if (!player.getAbilities().creativeMode) held.decrement(1);
        world.spawnParticles(ParticleTypes.HEART, getX(), getY() + 0.6, getZ(),
                4, 0.3, 0.2, 0.3, 0.02);
        if (feedCd > 0) return ActionResult.CONSUME;   // repue : rien pour l'instant
        feedCd = FEED_COOLDOWN;

        // le coffre s'ouvre : cadeau
        world.playSound(null, getBlockPos(), SoundEvents.BLOCK_CHEST_OPEN,
                SoundCategory.NEUTRAL, 0.8f, 1.3f);
        dropStack(new ItemStack(Items.GOLD_NUGGET, 3 + random.nextInt(6)));
        float r = random.nextFloat();
        if (r < 0.02f) dropStack(new ItemStack(Items.HEART_OF_THE_SEA));
        else if (r < 0.14f) dropStack(new ItemStack(Items.NAUTILUS_SHELL));
        else if (r < 0.30f) dropStack(new ItemStack(Items.EMERALD));
        world.spawnParticles(ParticleTypes.HAPPY_VILLAGER, getX(), getY() + 0.8, getZ(),
                8, 0.4, 0.3, 0.4, 0.05);
        return ActionResult.CONSUME;
    }

    // la tuer ne rapporte RIEN : aucun onDeath, et pas d'XP vanilla non plus
    @Override public boolean shouldDropXp() { return false; }
}
