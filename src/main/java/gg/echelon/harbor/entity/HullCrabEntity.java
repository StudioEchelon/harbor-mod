package gg.echelon.harbor.entity;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * CRABE DE COQUE — neutre, ÉBOUEUR DU FOND : il marche sur le plancher
 * océanique et RAMASSE les objets tombés à l'eau (un à la fois, rendu sur la
 * pince côté client, restitué à sa mort — le crabe est un coffre sur pattes).
 * L'attaquer le met en colère : il PINCE (4 dégâts, accroche courte) jusqu'à
 * ce qu'on le laisse tranquille.
 */
public class HullCrabEntity extends SeaFaunaEntity {

    private ItemStack carried = ItemStack.EMPTY;
    private PlayerEntity angryAt;
    private int angerTicks = 0;
    private int pinchCd = 0;
    private double walkAngle = Math.random() * Math.PI * 2;

    public HullCrabEntity(EntityType<? extends HullCrabEntity> type, World world) {
        super(type, world);
    }

    public static DefaultAttributeContainer.Builder createCrabAttributes() {
        return MobEntity.createMobAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 20)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.3)
                .add(EntityAttributes.GENERIC_KNOCKBACK_RESISTANCE, 0.5);
    }

    /** l'objet tenu dans la pince (affiché par le renderer). */
    public ItemStack getCarried() { return carried; }

    @Override
    protected void tickSea() {
        if (pinchCd > 0) pinchCd--;

        // gravité marine : il marche AU FOND, il ne nage pas
        setVelocity(getVelocity().add(0, -0.05, 0));

        // COLÈRE : il court pincer l'agresseur
        if (angerTicks > 0 && angryAt != null && angryAt.isAlive()
                && !angryAt.isCreative() && !angryAt.isSpectator()) {
            angerTicks--;
            Vec3d to = angryAt.getPos().subtract(getPos());
            steer(new Vec3d(to.x, Math.min(0.2, to.y * 0.15), to.z), 0.22);
            if (pinchCd == 0 && squaredDistanceTo(angryAt) < 3.0) {
                angryAt.damage(getWorld().getDamageSources().mobAttack(this), 4f);
                // la pince ACCROCHE : elle tire la victime vers le fond un instant
                angryAt.addVelocity(0, -0.25, 0);
                angryAt.velocityModified = true;
                getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_TURTLE_EGG_CRACK,
                        SoundCategory.NEUTRAL, 1f, 0.6f);
                pinchCd = 35;
            }
            faceVelocity();
            return;
        }
        angryAt = null;

        // RAMASSAGE : l'objet flottant le plus proche (un seul à la fois)
        if (carried.isEmpty() && (this.age + getId()) % 20 == 0) {
            var items = getWorld().getEntitiesByClass(ItemEntity.class,
                    getBoundingBox().expand(10, 4, 10), ItemEntity::isAlive);
            if (!items.isEmpty()) {
                ItemEntity nearest = items.get(0);
                double best = Double.MAX_VALUE;
                for (ItemEntity ie : items) {
                    double d = squaredDistanceTo(ie);
                    if (d < best) { best = d; nearest = ie; }
                }
                if (best < 2.5) {
                    carried = nearest.getStack().copy();
                    nearest.discard();
                    getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_ITEM_PICKUP,
                            SoundCategory.NEUTRAL, 0.6f, 0.7f);
                } else {
                    Vec3d to = nearest.getPos().subtract(getPos());
                    steer(new Vec3d(to.x, Math.min(0.15, to.y * 0.1), to.z), 0.14);
                    faceVelocity();
                    return;
                }
            }
        }

        // errance latérale de crabe (petits arcs, pauses)
        if ((this.age / 60) % 2 == 0) {
            walkAngle += 0.01;
            steer(new Vec3d(Math.cos(walkAngle), 0, Math.sin(walkAngle)), 0.06);
        }
        faceVelocity();
    }

    @Override
    public boolean damage(DamageSource source, float amount) {
        boolean hit = super.damage(source, amount);
        if (hit && !getWorld().isClient && source.getAttacker() instanceof PlayerEntity pl) {
            angryAt = pl;
            angerTicks = 300;   // 15 s de rancune
        }
        return hit;
    }

    /** carapace + son butin (il rend TOUT ce qu'il a ramassé). */
    @Override
    public void onDeath(DamageSource source) {
        super.onDeath(source);
        if (!getWorld().isClient) {
            if (!carried.isEmpty()) { dropStack(carried); carried = ItemStack.EMPTY; }
            dropStack(new ItemStack(Items.COD, 1));
            if (random.nextFloat() < 0.15f) dropStack(new ItemStack(Items.NAUTILUS_SHELL));
            grantJobXp(source, gg.echelon.harbor.game.Jobs.Job.CHASSEUR, 6);
        }
    }

    @Override
    public void writeCustomDataToNbt(NbtCompound nbt) {
        super.writeCustomDataToNbt(nbt);
        if (!carried.isEmpty()) {
            nbt.put("HarborCarried", carried.encode(getRegistryManager()));
        }
    }

    @Override
    public void readCustomDataFromNbt(NbtCompound nbt) {
        super.readCustomDataFromNbt(nbt);
        if (nbt.contains("HarborCarried")) {
            carried = ItemStack.fromNbtOrEmpty(getRegistryManager(),
                    nbt.getCompound("HarborCarried"));
        }
    }
}
