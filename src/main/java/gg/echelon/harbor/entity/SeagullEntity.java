package gg.echelon.harbor.entity;

import net.minecraft.block.CropBlock;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.MovementType;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.mob.PathAwareEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * MOUETTE PILLEUSE — orbite au-dessus de la mer près des rafts, repère une
 * culture (CropBlock, mûre ou non), pique dessus, la "mange" (breakBlock sans
 * drop), remonte en criant et repart après 2-3 vols. IA 100 % manuelle
 * (vol sans gravité, mouvement contrôlé en direct comme SharkEntity).
 */
public class SeagullEntity extends PathAwareEntity {

    private static final int ST_ORBIT = 0, ST_DIVE = 1, ST_CLIMB = 2, ST_LEAVE = 3, ST_FLEE = 4;

    private int state = ST_ORBIT;
    private double orbit = Math.random() * Math.PI * 2;
    /** point d'ancrage de l'orbite + altitude de croisière. */
    private double anchorX, anchorZ, cruiseY;
    /** l'ancre d'orbite a été fixée (cf. tick() — ne PAS déduire de anchorX==0). */
    private boolean anchorSet;
    /** prochain essai de pique (30-60 s). */
    private int raidCooldown = 600 + random.nextInt(600);
    private int raids = 0;
    private final int maxRaids = 2 + random.nextInt(2);   // 2-3 vols puis départ
    private BlockPos targetCrop = null;
    private int stateTimer = 0;
    private boolean lootDropped = false;
    /** direction de fuite / de départ. */
    private double awayX = 1, awayZ = 0;

    public SeagullEntity(EntityType<? extends PathAwareEntity> type, World world) {
        super(type, world);
        this.setNoGravity(true);
        this.experiencePoints = 2;
    }

    @Override protected void initGoals() {}   // IA 100 % manuelle

    public static DefaultAttributeContainer.Builder createSeagullAttributes() {
        return MobEntity.createMobAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 6)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.35)
                .add(EntityAttributes.GENERIC_FOLLOW_RANGE, 48);
    }

    @Override
    public void travel(Vec3d input) {
        // vol libre : on gère tout nous-mêmes (pas de gravité, pas de pathfinding)
        move(MovementType.SELF, getVelocity());
    }

    @Override
    public boolean hasNoDrag() { return false; }

    @Override
    public boolean handleFallDamage(float distance, float multiplier, DamageSource source) { return false; }

    @Override
    public void tick() {
        super.tick();
        if (getWorld().isClient) return;

        // BUG : le test « anchorX == 0 && anchorZ == 0 » servait de « pas encore
        // initialisé », mais il est VRAI en permanence pour une mouette dont
        // l'orbite passe par x=0/z=0 (la zone de spawn !) → l'ancre et l'altitude
        // de croisière étaient réinitialisées à chaque tick, orbite figée.
        if (!anchorSet) {
            anchorSet = true;
            anchorX = getX(); anchorZ = getZ();
            cruiseY = getY();
        }

        // durée de vie globale : une mouette coincée dans un état autre que
        // ST_ORBIT n'avait AUCUNE condition de sortie (cf. despawn ligne ~116).
        if (this.age > 6000) startLeaving();

        stateTimer++;
        Vec3d desired = Vec3d.ZERO;
        double speed = 0.20;

        switch (state) {
            case ST_ORBIT -> {
                // cercle de 14 blocs autour de l'ancre, à l'altitude de croisière
                orbit += 0.022;
                Vec3d ring = new Vec3d(anchorX + Math.cos(orbit) * 14, cruiseY + Math.sin(orbit * 0.5) * 1.5,
                        anchorZ + Math.sin(orbit) * 14);
                desired = ring.subtract(getPos());
                speed = 0.22;

                if (raidCooldown > 0) raidCooldown--;
                else if (this.age % 20 == 0) {
                    targetCrop = findCrop();
                    if (targetCrop != null) {
                        state = ST_DIVE;
                        stateTimer = 0;
                        cry(0.9f);
                        // ALERTE LISIBLE : le joueur doit pouvoir réagir, pas
                        // découvrir des cultures disparues mystérieusement
                        var near = getWorld().getClosestPlayer(this, 48);
                        if (near instanceof net.minecraft.server.network.ServerPlayerEntity spl) {
                            spl.sendMessage(net.minecraft.text.Text.literal(
                                    "§e🐦 §fUNE MOUETTE PIQUE SUR TES CULTURES !"), true);
                            getWorld().playSound(null, getBlockPos(),
                                    SoundEvents.ENTITY_PARROT_HURT,
                                    net.minecraft.sound.SoundCategory.NEUTRAL, 1.4f, 0.55f);
                        }
                    }
                }
                // plus personne dans le coin → elle s'en va
                if (this.age % 200 == 0 && getWorld().getClosestPlayer(this, 80) == null) {
                    startLeaving();
                }
            }
            case ST_DIVE -> {
                if (targetCrop == null || !isCropStill(targetCrop) || stateTimer > 200) {
                    state = ST_CLIMB; stateTimer = 0;
                    break;
                }
                Vec3d aim = Vec3d.ofCenter(targetCrop);
                desired = aim.subtract(getPos());
                speed = 0.55;
                if (desired.lengthSquared() < 2.2) {
                    // MIAM : casse la culture SANS drop (la graine est mangée)
                    getWorld().breakBlock(targetCrop, false, this);
                    getWorld().playSound(null, targetCrop, SoundEvents.ENTITY_GENERIC_EAT,
                            SoundCategory.NEUTRAL, 1f, 1.2f);
                    cry(1.2f);
                    PlayerEntity owner = getWorld().getClosestPlayer(this, 24);
                    if (owner != null) {
                        owner.sendMessage(net.minecraft.text.Text.literal(
                                "§f🕊 Une mouette pille tes cultures !"), true);
                    }
                    raids++;
                    targetCrop = null;
                    state = ST_CLIMB; stateTimer = 0;
                }
            }
            case ST_CLIMB -> {
                desired = new Vec3d(anchorX + Math.cos(orbit) * 14, cruiseY, anchorZ + Math.sin(orbit) * 14)
                        .subtract(getPos());
                speed = 0.35;
                if (getY() > cruiseY - 2 || stateTimer > 160) {
                    if (raids >= maxRaids) startLeaving();
                    else {
                        state = ST_ORBIT; stateTimer = 0;
                        raidCooldown = 600 + random.nextInt(600);
                    }
                }
            }
            case ST_LEAVE, ST_FLEE -> {
                desired = new Vec3d(awayX, 0.25, awayZ);
                speed = state == ST_FLEE ? 0.55 : 0.40;
                int limit = state == ST_FLEE ? 90 : 200;
                if (stateTimer > limit) { discard(); return; }
            }
        }

        if (desired.lengthSquared() > 0.01) {
            Vec3d v = desired.normalize().multiply(speed);
            setVelocity(getVelocity().multiply(0.80).add(v.multiply(0.20)));
        } else {
            setVelocity(getVelocity().multiply(0.85));
        }

        // orientation dans le sens du vol
        Vec3d vel = getVelocity();
        if (vel.horizontalLength() > 0.02) {
            float yaw = (float) Math.toDegrees(MathHelper.atan2(-vel.x, vel.z));
            setYaw(yaw); this.bodyYaw = yaw; this.headYaw = yaw;
            setPitch((float) -Math.toDegrees(MathHelper.atan2(vel.y, vel.horizontalLength())));
        }
    }

    private void startLeaving() {
        state = ST_LEAVE;
        stateTimer = 0;
        double a = random.nextDouble() * Math.PI * 2;
        awayX = Math.cos(a); awayZ = Math.sin(a);
        cry(1f);
    }

    /** cherche une culture (semée ou mûre) dans un rayon de 24 — scan léger. */
    private BlockPos findCrop() {
        var world = getWorld();
        BlockPos base = getBlockPos();
        // PERF : la plage verticale allait de -40 à +4, soit 45 getBlockState par
        // tirage × 12 tirages = 540 accès monde PAR APPEL, relancé toutes les
        // 20 ticks tant qu'aucune culture n'est trouvée (donc en permanence en
        // pleine mer). Une ferme de raft est juste sous la mouette : -12 suffit.
        for (int tries = 0; tries < 12; tries++) {
            int dx = random.nextInt(49) - 24, dz = random.nextInt(49) - 24;
            for (int dy = -12; dy <= 4; dy += 1) {
                BlockPos p = base.add(dx, dy, dz);
                if (!world.isChunkLoaded(p.getX() >> 4, p.getZ() >> 4)) break;
                if (world.getBlockState(p).getBlock() instanceof CropBlock) return p;
            }
        }
        return null;
    }

    private boolean isCropStill(BlockPos p) {
        return getWorld().isChunkLoaded(p.getX() >> 4, p.getZ() >> 4)
                && getWorld().getBlockState(p).getBlock() instanceof CropBlock;
    }

    /** cri de mouette : perroquet pitché bas, étonnamment crédible. */
    private void cry(float volume) {
        getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_PARROT_AMBIENT,
                SoundCategory.NEUTRAL, volume, 0.6f);
    }

    @Override
    public boolean damage(DamageSource source, float amount) {
        boolean hurt = super.damage(source, amount);
        if (hurt && !getWorld().isClient && source.getAttacker() instanceof PlayerEntity) {
            // elle lâche 1-2 plumes de panique, fuit et despawn
            if (!lootDropped) {
                lootDropped = true;
                dropStack(new ItemStack(Items.FEATHER, 1 + random.nextInt(2)));
            }
            if (state != ST_FLEE) {
                state = ST_FLEE;
                stateTimer = 0;
                Vec3d away = getPos().subtract(source.getAttacker().getPos());
                double len = Math.max(0.01, away.horizontalLength());
                awayX = away.x / len; awayZ = away.z / len;
                cry(1.2f);
            }
        }
        return hurt;
    }

    @Override
    protected void dropLoot(DamageSource source, boolean causedByPlayer) {
        if (!lootDropped) {
            lootDropped = true;
            dropStack(new ItemStack(Items.FEATHER, 1 + random.nextInt(2)));
        }
    }

    @Override protected SoundEvent getAmbientSound() { return SoundEvents.ENTITY_PARROT_AMBIENT; }
    @Override protected SoundEvent getHurtSound(DamageSource source) { return SoundEvents.ENTITY_PARROT_HURT; }
    @Override protected SoundEvent getDeathSound() { return SoundEvents.ENTITY_PARROT_DEATH; }
    @Override public float getSoundPitch() { return 0.6f; }
    @Override public int getMinAmbientSoundDelay() { return 140; }
}
