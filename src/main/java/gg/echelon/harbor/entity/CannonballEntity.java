package gg.echelon.harbor.entity;

import gg.echelon.harbor.game.Cannons;
import net.minecraft.block.Blocks;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.FlyingItemEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.projectile.thrown.ThrownItemEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * BOULET DE CANON — projectile de l'artillerie de bord, en arc balistique.
 *
 * <p>Le TYPE de munition est porté par l'ItemStack du projectile (déjà
 * synchronisé par {@link ThrownItemEntity}) : le rendu client affiche donc la
 * bonne texture sans un seul paquet en plus, et le serveur relit le type à
 * l'impact via {@link Cannons#typeOf}.
 *
 * <p><b>Anti-sabordage (le point critique)</b> : ce boulet ne casse PLUS de
 * blocs par défaut. L'ancienne version appelait {@code createExplosion(…, TNT)}
 * à chaque impact — un canon posé sur un radeau finissait donc par couler le
 * radeau de son propriétaire. Désormais les dégâts sont appliqués à la main
 * (comme {@link UndeadCannonballEntity}), et seul l'OBUS EXPLOSIF touche au
 * terrain, uniquement là où {@link Cannons#canBreakBlocks} l'autorise (jamais
 * dans un monde-radeau privé, jamais autour du spawn).
 */
public class CannonballEntity extends ThrownItemEntity implements FlyingItemEntity {

    private int wetTicks = 0;

    public CannonballEntity(EntityType<? extends ThrownItemEntity> type, World world) {
        super(type, world);
    }

    @Override protected Item getDefaultItem() { return Items.FIRE_CHARGE; }

    /** plus lourd qu'un projectile jeté : vraie cloche d'artillerie.
     *  DOIT rester égal à {@link Cannons#GRAVITY} — l'aperçu de trajectoire
     *  client intègre cette constante. */
    @Override protected double getGravity() { return Cannons.GRAVITY; }

    /** fixe la munition (et donc le rendu, les dégâts et le rayon). */
    public void setAmmoType(int type) {
        int t = Cannons.clampType(type);
        if (Cannons.AMMO_ITEMS[t] != null) setItem(new ItemStack(Cannons.AMMO_ITEMS[t]));
    }

    /** type de munition relu depuis la pile portée (défaut : boulet standard). */
    public int ammoType() {
        int t = Cannons.typeOf(getStack().getItem());
        return t < 0 ? Cannons.AMMO_ROUND : t;
    }

    @Override
    public void tick() {
        super.tick();
        if (getWorld().isClient) {
            getWorld().addParticle(ParticleTypes.SMOKE, getX(), getY(), getZ(), 0, 0.01, 0);
            return;
        }
        int type = ammoType();
        // la mitraille est une arme de PONT : elle retombe vite et meurt court
        if (type == Cannons.AMMO_GRAPE && this.age > 30) { discard(); return; }
        if (isTouchingWater() && ++wetTicks > 6) burst(null);
        if (this.age > 200) discard();
    }

    @Override
    protected void onCollision(HitResult hitResult) {
        super.onCollision(hitResult);
        if (getWorld().isClient) return;
        Entity direct = hitResult instanceof EntityHitResult ehr ? ehr.getEntity() : null;
        burst(direct);
    }

    private void burst(Entity direct) {
        if (isRemoved()) return;
        ServerWorld world = (ServerWorld) getWorld();
        int type = ammoType();
        Vec3d c = getPos();
        Entity shooter = getOwner();
        discard();

        // ── coup au but ────────────────────────────────────────────────
        if (direct instanceof LivingEntity le && le != shooter) {
            le.damage(world.getDamageSources().explosion(this, shooter), Cannons.DIRECT[type]);
            applyRider(le, type);
        }

        // ── déflagration de zone (dégâts MANUELS : zéro bloc touché) ────
        double radius = Cannons.BLAST_R[type];
        if (radius > 0) {
            for (LivingEntity e : world.getEntitiesByClass(LivingEntity.class,
                    getBoundingBox().expand(radius), LivingEntity::isAlive)) {
                if (e == shooter || e == direct) continue;
                double d = e.getPos().add(0, e.getHeight() * 0.5, 0).distanceTo(c);
                if (d > radius) continue;
                float f = (float) (1.0 - d / radius);
                e.damage(world.getDamageSources().explosion(this, shooter), Cannons.BLAST_D[type] * f);
                Vec3d push = e.getPos().subtract(c).normalize().multiply(0.5 * f);
                e.addVelocity(push.x, 0.3 * f, push.z);
                e.velocityModified = true;
                applyRider(e, type);
            }
        }

        // ── effets de terrain, STRICTEMENT bornés ──────────────────────
        BlockPos at = BlockPos.ofFloored(c);
        if (type == Cannons.AMMO_FIRE && Cannons.canBreakBlocks(world, at)) {
            // le boulet incendiaire ALLUME, il ne casse rien
            for (BlockPos p : BlockPos.iterate(at.add(-1, 0, -1), at.add(1, 1, 1))) {
                if (world.random.nextFloat() > 0.35f) continue;
                if (!world.getBlockState(p).isAir()) continue;
                if (!world.getBlockState(p.down()).isSolidBlock(world, p.down())) continue;
                world.setBlockState(p.toImmutable(), Blocks.FIRE.getDefaultState());
            }
        }
        if (type == Cannons.AMMO_SHELL && Cannons.canBreakBlocks(world, at)) {
            // SEULE munition qui touche au terrain, et jamais sur un radeau privé
            world.createExplosion(this, c.x, c.y, c.z, 2.4f, World.ExplosionSourceType.TNT);
        }

        // ── habillage ──────────────────────────────────────────────────
        world.playSound(null, at, SoundEvents.ENTITY_GENERIC_EXPLODE.value(), SoundCategory.BLOCKS,
                type == Cannons.AMMO_GRAPE ? 0.5f : 1.0f, type == Cannons.AMMO_SHELL ? 0.8f : 1.3f);
        world.spawnParticles(type == Cannons.AMMO_SHELL
                        ? ParticleTypes.EXPLOSION_EMITTER : ParticleTypes.EXPLOSION,
                c.x, c.y, c.z, 1, 0, 0, 0, 0);
        world.spawnParticles(ParticleTypes.LARGE_SMOKE, c.x, c.y, c.z, 16, 0.9, 0.6, 0.9, 0.06);
        if (type == Cannons.AMMO_FIRE) {
            world.spawnParticles(ParticleTypes.FLAME, c.x, c.y, c.z, 30, 1.0, 0.6, 1.0, 0.08);
        }
        if (isTouchingWater()) {
            world.spawnParticles(ParticleTypes.SPLASH, c.x, c.y, c.z, 34, 1.2, 0.5, 1.2, 0.2);
        }
    }

    /** effet secondaire propre à la munition (chaîné = entrave, feu = brûle). */
    private void applyRider(LivingEntity e, int type) {
        if (type == Cannons.AMMO_CHAIN) {
            e.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOWNESS, 120, 2));
            e.addStatusEffect(new StatusEffectInstance(StatusEffects.MINING_FATIGUE, 120, 1));
        } else if (type == Cannons.AMMO_FIRE) {
            e.setOnFireFor(6);
        }
    }
}
