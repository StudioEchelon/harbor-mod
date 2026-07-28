package gg.echelon.harbor.entity;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.MovementType;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.boss.BossBar;
import net.minecraft.entity.boss.ServerBossBar;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * LE KRAKEN — boss des mers de 15 blocs : dérive vers sa proie à moitié
 * immergé, ASPIRE les joueurs proches, SLAM de tentacules (onde radiale qui
 * balaye), bossbar violette. Loot : cœur de la mer + trésor.
 */
public class KrakenEntity extends HostileEntity {

    /**
     * PLAFOND DUR de population par monde. Le kraken est {@code setPersistent()}
     * et {@link gg.echelon.harbor.game.WorldEvents} refuse EXPLICITEMENT de le
     * supprimer en fin d'événement (« il se nettoie via sa propre mort ») : sans
     * plafond, chaque événement kraken non tué en laisse un de plus, tické à vie.
     */
    private static final int MAX_PER_WORLD = 2;

    /** rayon d'abandon : aucun joueur à moins de ça = plus personne ne le combat. */
    private static final double ABANDON_RADIUS = 160.0;

    /** nombre de vérifications (1 / 100 ticks) sans joueur avant despawn = 30 s. */
    private static final int ABANDON_CHECKS = 6;

    private ServerBossBar bar;
    private int slamTimer = 0;
    private int lonely = 0;

    public KrakenEntity(EntityType<? extends HostileEntity> type, World world) {
        super(type, world);
        this.experiencePoints = 120;
        setPersistent();
    }

    @Override protected void initGoals() {}

    public static DefaultAttributeContainer.Builder createKrakenAttributes() {
        return HostileEntity.createHostileAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 320)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.3)
                .add(EntityAttributes.GENERIC_FOLLOW_RANGE, 64)
                .add(EntityAttributes.GENERIC_KNOCKBACK_RESISTANCE, 1.0);
    }

    @Override
    public void travel(Vec3d input) {
        move(MovementType.SELF, getVelocity());
    }

    @Override
    public void tick() {
        super.tick();
        if (getWorld().isClient) return;
        ServerWorld world = (ServerWorld) getWorld();

        // PLAFOND DE POPULATION : une seule requête d'index d'entités, au premier
        // tick serveur de la bête. Au-delà du plafond, le nouveau venu s'efface.
        if (this.age == 1) {
            int others = world.getEntitiesByClass(KrakenEntity.class,
                    getBoundingBox().expand(512), e -> e != this && e.isAlive()).size();
            if (others >= MAX_PER_WORLD) { discard(); return; }
        }

        // DESPAWN D'ABANDON : plus aucun joueur à portée pendant 30 s → il s'efface.
        // C'est le SEUL garde-fou : setPersistent() bloque le despawn vanilla et
        // aucun système ne nettoie un kraken d'événement expiré.
        if (this.age > 600 && this.age % 100 == 0) {
            if (world.getClosestPlayer(this, ABANDON_RADIUS) == null) {
                if (++lonely >= ABANDON_CHECKS) { discard(); return; }
            } else {
                lonely = 0;
            }
        }

        if (bar == null) {
            bar = new ServerBossBar(Text.literal("🐙 LE KRAKEN"), BossBar.Color.PURPLE, BossBar.Style.NOTCHED_12);
        }
        bar.setPercent(Math.max(0f, getHealth() / getMaxHealth()));
        if (this.age % 20 == 0) {
            for (ServerPlayerEntity pl : world.getPlayers()) {
                if (pl.squaredDistanceTo(this) < 70 * 70) bar.addPlayer(pl);
                else bar.removePlayer(pl);
            }
            // BUG : un joueur qui QUITTE la dimension (TP raft/spawn) n'est plus
            // dans world.getPlayers() → jamais retiré → bossbar collée à l'écran
            // tant que le kraken vit. On purge quiconque n'est plus dans ce monde.
            for (ServerPlayerEntity pl : java.util.List.copyOf(bar.getPlayers())) {
                if (pl.isDisconnected() || pl.getServerWorld() != world) bar.removePlayer(pl);
            }
        }

        // maintien à la surface : le corps reste aux 2/3 immergé.
        // PERF : getTopY() + getClosestPlayer() étaient faits à 20 Hz. Le kraken
        // se déplace à 0,055 b/tick : un rafraîchissement tous les 10 ticks est
        // imperceptible et divise par 10 le coût de ces deux accès.
        if (this.age % 10 == 0 || cachedSurf == Integer.MIN_VALUE) {
            cachedSurf = world.getTopY(net.minecraft.world.Heightmap.Type.MOTION_BLOCKING,
                    getBlockPos().getX(), getBlockPos().getZ());
            cachedTarget = world.getClosestPlayer(this, 40);
        }
        int surf = cachedSurf;
        double targetY = surf - 10.5;
        double vy = (targetY - getY()) * 0.04;

        PlayerEntity target = cachedTarget;
        if (target != null && (!target.isAlive() || target.isRemoved())) target = null;
        double vx = 0, vz = 0;
        if (target != null) {
            Vec3d to = target.getPos().subtract(getPos());
            double d = to.horizontalLength();
            if (d > 10) {   // dérive lente vers la proie
                vx = to.x / d * 0.055;
                vz = to.z / d * 0.055;
            }
        }
        setVelocity(new Vec3d(vx, MathHelper.clamp(vy, -0.1, 0.1), vz));

        if (target == null) return;

        // ASPIRATION : les tentacules ramènent tout vers lui.
        // PERF : squaredDistanceTo évite un Math.sqrt par joueur et par tick ;
        // la vraie distance n'est calculée que pour les joueurs réellement dans
        // le rayon (rare).
        for (ServerPlayerEntity pl : world.getPlayers()) {
            double d2 = pl.squaredDistanceTo(this);
            if (d2 >= 17 * 17 || d2 <= 4 * 4) continue;
            double d = Math.sqrt(d2);
            if (d < 17 && d > 4
                    && (pl.isTouchingWater() || (pl.hasVehicle() && pl.getVehicle().isTouchingWater()))) {
                Vec3d pull = getPos().subtract(pl.getPos()).normalize().multiply(0.045 * (1 - d / 17));
                var ride = pl.hasVehicle() ? pl.getVehicle() : pl;
                ride.addVelocity(pull.x, 0, pull.z);
                ride.velocityModified = true;
            }
        }

        // SLAM DE TENTACULES : onde radiale toutes les ~8 s
        slamTimer++;
        if (slamTimer == 140) {   // télégraphe
            world.playSound(null, getBlockPos(), SoundEvents.ENTITY_ELDER_GUARDIAN_AMBIENT,
                    SoundCategory.HOSTILE, 1.2f, 0.5f);
        }
        if (slamTimer >= 160) {
            slamTimer = 0;
            world.playSound(null, getBlockPos(), SoundEvents.ENTITY_GENERIC_EXPLODE.value(),
                    SoundCategory.HOSTILE, 1f, 0.55f);
            world.spawnParticles(ParticleTypes.SPLASH, getX(), surf + 0.5, getZ(),
                    120, 7, 0.6, 7, 0.2);
            // FX client : anneau qui déferle (réutilise le rendu d'onde du boss)
            var payload = new gg.echelon.harbor.network.BossWavePayload(getX(), surf, getZ(), (byte) 2);
            // PERF : une seule passe sur les joueurs au lieu de deux.
            for (ServerPlayerEntity pl : world.getPlayers()) {
                double d2 = pl.squaredDistanceTo(this);
                if (d2 < 80 * 80) ServerPlayNetworking.send(pl, payload);
                if (d2 < 13 * 13 && (pl.isTouchingWater() || (pl.hasVehicle() && pl.getVehicle().isTouchingWater()))) {
                    pl.damage(world.getDamageSources().mobAttack(this), 8f);
                    Vec3d away = pl.getPos().subtract(getPos()).normalize();
                    var ride = pl.hasVehicle() ? pl.getVehicle() : pl;
                    ride.addVelocity(away.x * 1.4, 0.8, away.z * 1.4);
                    ride.velocityModified = true;
                }
            }
        }
    }

    /** PERF : surface et cible rafraîchies 1 tick sur 10 (cf. tick()). */
    private int cachedSurf = Integer.MIN_VALUE;
    private PlayerEntity cachedTarget;

    @Override
    public void onDeath(DamageSource source) {
        super.onDeath(source);
        if (getWorld().isClient) return;
        ServerWorld world = (ServerWorld) getWorld();
        world.spawnParticles(ParticleTypes.EXPLOSION_EMITTER, getX(), getY() + 6, getZ(), 6, 4, 4, 4, 0);
        world.playSound(null, getBlockPos(), SoundEvents.ENTITY_ELDER_GUARDIAN_DEATH,
                SoundCategory.HOSTILE, 1.4f, 0.5f);
        if (source.getAttacker() instanceof net.minecraft.entity.player.PlayerEntity killer) {
            gg.echelon.harbor.game.ClanEvents.krakenKilled(killer, world.getServer());
        }
        dropStack(new ItemStack(Items.HEART_OF_THE_SEA));
        dropStack(new ItemStack(Items.EMERALD, 24));
        dropStack(new ItemStack(Items.TRIDENT));
        dropStack(new ItemStack(gg.echelon.harbor.HarborArmor.KRAKEN_PLATE, 4 + random.nextInt(3)));
        for (ServerPlayerEntity pl : world.getPlayers()) {
            if (pl.squaredDistanceTo(this) < 90 * 90) {
                gg.echelon.harbor.game.Notify.info(pl, Text.literal("§5🐙 §fLE KRAKEN EST TOMBÉ !"));
            }
        }
        if (bar != null) { bar.clearPlayers(); bar.setVisible(false); }
    }

    @Override
    public void remove(RemovalReason reason) {
        if (bar != null) { bar.clearPlayers(); bar.setVisible(false); }
        super.remove(reason);
    }

    @Override
    public boolean isInvulnerableTo(DamageSource source) {
        return source.isOf(net.minecraft.entity.damage.DamageTypes.DROWN)
                || source.isOf(net.minecraft.entity.damage.DamageTypes.IN_WALL)
                || super.isInvulnerableTo(source);
    }

    @Override protected SoundEvent getAmbientSound() { return SoundEvents.ENTITY_ELDER_GUARDIAN_AMBIENT; }
    @Override protected SoundEvent getHurtSound(DamageSource s) { return SoundEvents.ENTITY_ELDER_GUARDIAN_HURT; }
    @Override protected SoundEvent getDeathSound() { return SoundEvents.ENTITY_ELDER_GUARDIAN_DEATH; }
    @Override public float getSoundPitch() { return 0.45f; }
}
