package gg.echelon.harbor.entity;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.mob.DrownedEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.world.World;

/**
 * NOYÉ CORSAIRE — le noyé qui a gardé son sabre. Plus solide et surtout
 * BEAUCOUP plus rapide dans l'eau que le noyé vanilla (efficacité aquatique
 * poussée à fond) : sur un raft, on ne le distance pas à la nage, il faut le
 * combattre ou monter à bord.
 *
 * <p>Il hérite de {@link DrownedEntity} : toute l'IA amphibie (navigation eau /
 * terre, sortie de l'eau la nuit, cible sous l'eau) est celle de vanilla, on ne
 * réécrit que la statistique et l'équipement.</p>
 */
public class CorsairDrownedEntity extends DrownedEntity {

    public CorsairDrownedEntity(EntityType<? extends DrownedEntity> type, World world) {
        super(type, world);
        this.experiencePoints = 9;
        if (!world.isClient) equipCorsair();
    }

    public static DefaultAttributeContainer.Builder createCorsairAttributes() {
        return DrownedEntity.createDrownedAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 30)
                .add(EntityAttributes.GENERIC_ATTACK_DAMAGE, 5.5)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.27)
                .add(EntityAttributes.GENERIC_ARMOR, 3)
                .add(EntityAttributes.GENERIC_FOLLOW_RANGE, 32)
                .add(EntityAttributes.GENERIC_KNOCKBACK_RESISTANCE, 0.15)
                // ← la vraie signature du corsaire : il nage presque comme sur terre
                .add(EntityAttributes.GENERIC_WATER_MOVEMENT_EFFICIENCY, 1.0);
    }

    /** sabre rouillé en main : arme réelle (l'IA vanilla s'en sert), 8 % de drop. */
    private void equipCorsair() {
        ItemStack sabre = new ItemStack(Items.IRON_SWORD);
        sabre.set(net.minecraft.component.DataComponentTypes.CUSTOM_NAME,
                Text.literal("§7Sabre rouillé"));
        equipStack(EquipmentSlot.MAINHAND, sabre);
        setEquipmentDropChance(EquipmentSlot.MAINHAND, 0.08f);
        setCanPickUpLoot(false);
    }

    @Override
    public void tick() {
        super.tick();
        // sillage : on le voit arriver de loin quand il fonce sous la surface
        if (!getWorld().isClient && isTouchingWater() && this.age % 6 == 0
                && getVelocity().horizontalLengthSquared() > 0.01) {
            ((ServerWorld) getWorld()).spawnParticles(ParticleTypes.BUBBLE,
                    getX(), getY() + 1.0, getZ(), 2, 0.25, 0.25, 0.25, 0.02);
        }
    }

    @Override
    public void onDeath(DamageSource source) {
        super.onDeath(source);
        if (getWorld().isClient) return;
        dropStack(new ItemStack(Items.ROTTEN_FLESH, 1 + random.nextInt(2)));
        if (random.nextFloat() < 0.20f) dropStack(new ItemStack(Items.GOLD_NUGGET, 1 + random.nextInt(3)));
        if (random.nextFloat() < 0.06f) dropStack(new ItemStack(Items.NAUTILUS_SHELL));
        if (source.getAttacker() instanceof net.minecraft.server.network.ServerPlayerEntity spl) {
            gg.echelon.harbor.game.Jobs.addXp(spl, gg.echelon.harbor.game.Jobs.Job.CHASSEUR, 12);
        }
    }
}
