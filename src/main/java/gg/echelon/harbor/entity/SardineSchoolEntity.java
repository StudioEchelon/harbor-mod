package gg.echelon.harbor.entity;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * BANC DE SARDINES — UNE seule entité qui rend un banc entier (7 corps dans
 * le même modèle, phases décalées : un seul tick d'IA, zéro coût de nuée).
 * Passif : il FUIT en groupe dès qu'un joueur approche à moins de 8 blocs
 * (pointe de vitesse, zigzag), sinon il ondule tranquillement.
 * Le « tuer » disperse le banc : 2-4 sardines (cod) + XP pêcheur.
 */
public class SardineSchoolEntity extends SeaFaunaEntity {

    private double wanderAngle = Math.random() * Math.PI * 2;
    private int panicTicks = 0;
    private Vec3d fleeDir = Vec3d.ZERO;

    public SardineSchoolEntity(EntityType<? extends SardineSchoolEntity> type, World world) {
        super(type, world);
    }

    public static DefaultAttributeContainer.Builder createSardineAttributes() {
        return MobEntity.createMobAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 6)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.7);
    }

    /** vrai si le banc panique (le client accélère l'anim). */
    public boolean isPanicking() { return panicTicks > 0; }

    @Override
    protected void tickSea() {
        PlayerEntity threat = (this.age + getId()) % 5 == 0
                ? getWorld().getClosestPlayer(this, 8) : null;
        if (threat != null && !threat.isCreative() && !threat.isSpectator()) {
            panicTicks = 50;
            fleeDir = getPos().subtract(threat.getPos()).normalize();
        }
        if (panicTicks > 0) {
            panicTicks--;
            // fuite en zigzag serré, tout le banc d'un bloc
            double zig = Math.sin(this.age * 0.55) * 0.55;
            Vec3d side = new Vec3d(-fleeDir.z, 0, fleeDir.x).multiply(zig);
            steer(fleeDir.add(side).add(0, -0.05, 0), 0.34);
        } else {
            wanderAngle += 0.010 + Math.sin(this.age * 0.02) * 0.004;
            steer(new Vec3d(Math.cos(wanderAngle), Math.sin(this.age * 0.03) * 0.12,
                    Math.sin(wanderAngle)), 0.07);
        }
        faceVelocity();
    }

    /** le banc se disperse : 2-4 sardines. */
    @Override
    public void onDeath(DamageSource source) {
        super.onDeath(source);
        if (!getWorld().isClient) {
            dropStack(new ItemStack(Items.COD, 2 + random.nextInt(3)));
            grantJobXp(source, gg.echelon.harbor.game.Jobs.Job.PECHEUR, 6);
        }
    }
}
