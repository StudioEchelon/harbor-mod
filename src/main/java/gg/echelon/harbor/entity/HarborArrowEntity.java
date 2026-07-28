package gg.echelon.harbor.entity;

import gg.echelon.harbor.game.HarborArrows;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.LightningEntity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.data.DataTracker;
import net.minecraft.entity.data.TrackedData;
import net.minecraft.entity.data.TrackedDataHandlerRegistry;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.mob.Monster;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.PersistentProjectileEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * FLÈCHE HARBOR — <b>une seule</b> classe d'entité pour les 15 munitions, le
 * comportement étant choisi par le {@link Kind} porté en donnée suivie (donc UN
 * seul renderer client, une texture par type).
 *
 * <p>C'est une vraie {@link PersistentProjectileEntity} : la physique, les
 * dégâts, les critiques, les enchantements de l'arc et le ramassage restent
 * ceux de la flèche vanilla. Chaque type n'ajoute qu'un effet — les dégâts de
 * base restent ceux d'une flèche normale (2.0), la valeur est dans l'effet.</p>
 *
 * <p>Deux points d'accroche : {@link #onHit(LivingEntity)} pour ce qui frappe
 * une CIBLE (poison, saignée, harpon…) et {@link #impact(Vec3d)} pour ce qui
 * frappe un LIEU (déflagration, foudre, fumigène, aimant, téléportation),
 * déclenché une seule fois quel que soit le type de collision.</p>
 */
public class HarborArrowEntity extends PersistentProjectileEntity {

    /** les 15 munitions. L'ordre est figé : il sert d'index réseau ET de texture. */
    public enum Kind {
        EXPLOSIVE, FIRE, FROST, VENOM, STORM, PIERCING, RICOCHET, HARPOON,
        WEIGHTED, SMOKE, MENDING, WARP, MAGNET, MARKING, LURE
    }

    private static final Kind[] KINDS = Kind.values();

    private static final TrackedData<Byte> KIND =
            DataTracker.registerData(HarborArrowEntity.class, TrackedDataHandlerRegistry.BYTE);

    // ── réglages (tous chiffrés ici, un seul endroit à retoucher) ──
    /** rayon de la déflagration de la flèche explosive (aucun bloc cassé). */
    private static final float EXPLOSION_POWER = 1.7f;
    /** secondes d'incendie de la flèche incendiaire. */
    private static final int FIRE_SECONDS = 6;
    /** Lenteur III + Fatigue I, 6 s. */
    private static final int FROST_TICKS = 120;
    /** Poison II, 8 s. */
    private static final int VENOM_TICKS = 160;
    /** cibles traversées par la flèche perçante. */
    private static final int PIERCE_TARGETS = 3;
    /** rebonds de la flèche à ricochet. */
    private static final int RICOCHET_BOUNCES = 2;
    /** rayon d'aveuglement du fumigène. */
    private static final double SMOKE_RADIUS = 4.5;
    private static final int SMOKE_BLIND_TICKS = 120;
    /** points de vie rendus par la flèche de soin. */
    private static final float MENDING_HEAL = 6.0f;
    /** rayon d'aspiration de la flèche aimant. */
    private static final double MAGNET_RADIUS = 12.0;
    /** Lueur + majoration de dégâts reçus, 15 s. */
    private static final int MARK_TICKS = 300;
    /** durée d'appel de la flèche appât et son rayon. */
    private static final int LURE_TICKS = 260;
    private static final double LURE_RADIUS = 26.0;
    /** dégâts de plongée max de la flèche lestée. */
    private static final float WEIGHTED_MAX_BONUS = 9.0f;

    /** cibles déjà touchées (flèche perçante) : jamais deux fois la même. */
    private final Set<Integer> pierced = new HashSet<>();
    private int pierceLeft;
    private int bounces;
    /** hauteur cumulée de chute (flèche lestée). */
    private double dropped;
    /** l'effet de lieu n'est joué qu'une fois. */
    private boolean impacted;
    /** compte à rebours d'appel de la flèche appât, une fois plantée. */
    private int lureLeft;

    public HarborArrowEntity(EntityType<? extends HarborArrowEntity> type, World world) {
        super(type, world);
    }

    /** tir par un joueur / un mob (arc vanilla comme arcs Harbor). */
    public HarborArrowEntity(World world, LivingEntity owner, ItemStack stack, ItemStack weapon, Kind kind) {
        super(HarborArrows.ARROW_ENTITY, owner, world, stack, weapon);
        applyKind(kind);
    }

    /** tir par un distributeur. */
    public HarborArrowEntity(World world, double x, double y, double z, ItemStack stack, Kind kind) {
        super(HarborArrows.ARROW_ENTITY, x, y, z, world, stack, null);
        applyKind(kind);
    }

    private void applyKind(Kind kind) {
        dataTracker.set(KIND, (byte) kind.ordinal());
        this.pierceLeft = kind == Kind.PIERCING ? PIERCE_TARGETS : 0;
        this.bounces = kind == Kind.RICOCHET ? RICOCHET_BOUNCES : 0;
    }

    @Override
    protected void initDataTracker(DataTracker.Builder builder) {
        super.initDataTracker(builder);
        builder.add(KIND, (byte) 0);
    }

    public Kind kind() {
        byte b = dataTracker.get(KIND);
        return KINDS[b >= 0 && b < KINDS.length ? b : 0];
    }

    @Override
    protected ItemStack getDefaultItemStack() {
        return new ItemStack(HarborArrows.itemOf(kind()));
    }

    /** la lestée tombe deux fois plus vite qu'une flèche ; les autres sont normales. */
    @Override
    protected double getGravity() {
        return kind() == Kind.WEIGHTED ? 0.11 : super.getGravity();
    }

    @Override
    public void writeCustomDataToNbt(NbtCompound nbt) {
        super.writeCustomDataToNbt(nbt);
        nbt.putByte("harbor_kind", dataTracker.get(KIND));
        nbt.putInt("harbor_pierce", pierceLeft);
        nbt.putInt("harbor_bounce", bounces);
        nbt.putInt("harbor_lure", lureLeft);
    }

    @Override
    public void readCustomDataFromNbt(NbtCompound nbt) {
        super.readCustomDataFromNbt(nbt);
        if (nbt.contains("harbor_kind")) dataTracker.set(KIND, nbt.getByte("harbor_kind"));
        pierceLeft = nbt.getInt("harbor_pierce");
        bounces = nbt.getInt("harbor_bounce");
        lureLeft = nbt.getInt("harbor_lure");
    }

    // ═════════════════════════════ vol ════════════════════════════════════════

    @Override
    public void tick() {
        double yBefore = getY();
        super.tick();
        if (getWorld().isClient) return;

        if (kind() == Kind.WEIGHTED && !inGround) {
            double d = yBefore - getY();
            if (d > 0) dropped += d;
        }
        if (!(getWorld() instanceof ServerWorld sw)) return;

        if (!inGround && age % 2 == 0) trail(sw);
        if (kind() == Kind.LURE && inGround && lureLeft > 0) lureTick(sw);
    }

    /** panache de vol : chaque munition se reconnaît en l'air. */
    private void trail(ServerWorld sw) {
        double x = getX(), y = getY(), z = getZ();
        switch (kind()) {
            case FIRE -> sw.spawnParticles(ParticleTypes.FLAME, x, y, z, 1, 0.01, 0.01, 0.01, 0.0);
            case FROST -> sw.spawnParticles(ParticleTypes.SNOWFLAKE, x, y, z, 1, 0.02, 0.02, 0.02, 0.0);
            case VENOM -> sw.spawnParticles(ParticleTypes.ITEM_SLIME, x, y, z, 1, 0.02, 0.02, 0.02, 0.0);
            case STORM -> sw.spawnParticles(ParticleTypes.ELECTRIC_SPARK, x, y, z, 2, 0.03, 0.03, 0.03, 0.0);
            case SMOKE -> sw.spawnParticles(ParticleTypes.SMOKE, x, y, z, 1, 0.03, 0.03, 0.03, 0.0);
            case MENDING -> sw.spawnParticles(ParticleTypes.HEART, x, y, z, 1, 0.05, 0.05, 0.05, 0.0);
            case WARP -> sw.spawnParticles(ParticleTypes.PORTAL, x, y, z, 2, 0.05, 0.05, 0.05, 0.0);
            case MAGNET -> sw.spawnParticles(ParticleTypes.CRIT, x, y, z, 1, 0.03, 0.03, 0.03, 0.0);
            case MARKING -> sw.spawnParticles(ParticleTypes.END_ROD, x, y, z, 1, 0.01, 0.01, 0.01, 0.0);
            case EXPLOSIVE -> sw.spawnParticles(ParticleTypes.LAVA, x, y, z, 1, 0.0, 0.0, 0.0, 0.0);
            case WEIGHTED -> sw.spawnParticles(ParticleTypes.ASH, x, y, z, 2, 0.02, 0.02, 0.02, 0.0);
            case LURE -> sw.spawnParticles(ParticleTypes.COMPOSTER, x, y, z, 1, 0.02, 0.02, 0.02, 0.0);
            default -> { /* perçante / ricochet / harpon : trait net, pas de panache */ }
        }
    }

    /** flèche appât plantée : rappelle les mobs vers elle toutes les secondes. */
    private void lureTick(ServerWorld sw) {
        lureLeft--;
        if (lureLeft % 20 != 0) return;
        sw.spawnParticles(ParticleTypes.NOTE, getX(), getY() + 0.4, getZ(), 6, 0.4, 0.2, 0.4, 0.02);
        sw.playSound(null, getBlockPos(), SoundEvents.BLOCK_NOTE_BLOCK_BELL.value(),
                SoundCategory.NEUTRAL, 0.5f, 1.7f);
        for (MobEntity mob : sw.getEntitiesByClass(MobEntity.class,
                getBoundingBox().expand(LURE_RADIUS), m -> m.isAlive() && m.getNavigation() != null)) {
            mob.getNavigation().startMovingTo(getX(), getY(), getZ(), 1.15);
        }
        if (lureLeft <= 0) discard();
    }

    // ═════════════════════════════ collisions ═════════════════════════════════

    /** la perçante ne re-frappe jamais une cible déjà traversée. */
    @Override
    protected boolean canHit(Entity entity) {
        return super.canHit(entity) && !pierced.contains(entity.getId());
    }

    @Override
    protected void onEntityHit(EntityHitResult hit) {
        Entity target = hit.getEntity();

        // ── SOIN : ne blesse pas un allié, il le rafistole ──
        if (kind() == Kind.MENDING && target instanceof LivingEntity le && !(target instanceof Monster)) {
            if (!getWorld().isClient) {
                le.heal(MENDING_HEAL);
                if (getWorld() instanceof ServerWorld sw) {
                    sw.spawnParticles(ParticleTypes.HEART, le.getX(), le.getBodyY(1.0), le.getZ(),
                            10, 0.35, 0.35, 0.35, 0.02);
                    sw.playSound(null, le.getBlockPos(), SoundEvents.ENTITY_PLAYER_LEVELUP,
                            SoundCategory.PLAYERS, 0.5f, 1.9f);
                }
                discard();
            }
            return;
        }

        // ── PERÇANTE : dégâts directs, la flèche continue sa route ──
        if (kind() == Kind.PIERCING && pierceLeft > 0) {
            if (getWorld().isClient) return;
            if (pierced.add(target.getId())) {
                pierceLeft--;
                float dmg = (float) Math.max(2.0, getDamage() * getVelocity().length());
                if (target instanceof LivingEntity le) le.timeUntilRegen = 0;
                target.damage(getDamageSources().arrow(this, getOwner()), dmg);
                if (target instanceof LivingEntity le2) onHit(le2);
                if (getWorld() instanceof ServerWorld sw) {
                    sw.spawnParticles(ParticleTypes.CRIT, target.getX(), target.getBodyY(0.7), target.getZ(),
                            8, 0.2, 0.2, 0.2, 0.05);
                }
            }
            return;
        }

        super.onEntityHit(hit);
        impact(target.getPos().add(0, target.getHeight() * 0.5, 0));
    }

    @Override
    protected void onBlockHit(BlockHitResult hit) {
        // ── RICOCHET : rebondit au lieu de se planter ──
        if (kind() == Kind.RICOCHET && bounces > 0 && !getWorld().isClient) {
            bounces--;
            Direction side = hit.getSide();
            Vec3d v = getVelocity();
            double bx = side.getAxis() == Direction.Axis.X ? -v.x : v.x;
            double by = side.getAxis() == Direction.Axis.Y ? -v.y : v.y;
            double bz = side.getAxis() == Direction.Axis.Z ? -v.z : v.z;
            setVelocity(bx * 0.82, by * 0.82, bz * 0.82);
            velocityModified = true;
            Vec3d p = hit.getPos().add(Vec3d.of(side.getVector()).multiply(0.18));
            setPosition(p.x, p.y, p.z);
            if (getWorld() instanceof ServerWorld sw) {
                sw.spawnParticles(ParticleTypes.CRIT, p.x, p.y, p.z, 6, 0.1, 0.1, 0.1, 0.06);
                sw.playSound(null, BlockPos.ofFloored(p), SoundEvents.BLOCK_SLIME_BLOCK_HIT,
                        SoundCategory.PLAYERS, 0.7f, 1.5f);
            }
            return;
        }
        super.onBlockHit(hit);
        impact(hit.getPos());
        if (kind() == Kind.LURE && lureLeft == 0) lureLeft = LURE_TICKS;
    }

    // ═════════════════════════ effets sur une CIBLE ═══════════════════════════

    @Override
    protected void onHit(LivingEntity target) {
        super.onHit(target);
        if (getWorld().isClient) return;
        ServerWorld sw = getWorld() instanceof ServerWorld s ? s : null;

        switch (kind()) {
            case FIRE -> target.setOnFireFor(FIRE_SECONDS);
            case FROST -> {
                target.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOWNESS, FROST_TICKS, 2));
                target.addStatusEffect(new StatusEffectInstance(StatusEffects.MINING_FATIGUE, FROST_TICKS, 0));
                if (sw != null) sw.spawnParticles(ParticleTypes.SNOWFLAKE,
                        target.getX(), target.getBodyY(0.6), target.getZ(), 16, 0.3, 0.4, 0.3, 0.02);
            }
            case VENOM -> target.addStatusEffect(new StatusEffectInstance(StatusEffects.POISON, VENOM_TICKS, 1));
            case HARPOON -> {
                Entity owner = getOwner();
                if (owner != null) {
                    Vec3d pull = owner.getPos().subtract(target.getPos()).normalize().multiply(1.35);
                    target.setVelocity(pull.x, 0.42, pull.z);
                    target.velocityModified = true;
                    if (sw != null) sw.playSound(null, target.getBlockPos(),
                            SoundEvents.ENTITY_FISHING_BOBBER_RETRIEVE, SoundCategory.PLAYERS, 0.9f, 0.7f);
                }
            }
            case MARKING -> {
                target.addStatusEffect(new StatusEffectInstance(StatusEffects.GLOWING, MARK_TICKS, 0));
                HarborArrows.mark(target, MARK_TICKS);
                if (getOwner() instanceof ServerPlayerEntity sp) {
                    sp.sendMessage(Text.literal("§e🎯 Cible marquée §7(+"
                            + Math.round(HarborArrows.MARK_BONUS * 100) + " % de dégâts reçus)"), true);
                }
            }
            case WEIGHTED -> {
                float bonus = (float) Math.min(WEIGHTED_MAX_BONUS, dropped * 0.42);
                if (bonus >= 0.5f) {
                    target.timeUntilRegen = 0;
                    target.damage(getDamageSources().arrow(this, getOwner()), bonus);
                    if (sw != null) sw.spawnParticles(ParticleTypes.CRIT,
                            target.getX(), target.getBodyY(0.5), target.getZ(), 14, 0.3, 0.2, 0.3, 0.2);
                }
            }
            default -> { /* effet de lieu ou aucun effet de cible */ }
        }
    }

    // ═════════════════════════ effets de LIEU (une fois) ══════════════════════

    private void impact(Vec3d at) {
        if (impacted || getWorld().isClient) return;
        impacted = true;
        if (!(getWorld() instanceof ServerWorld sw)) return;
        double x = at.x, y = at.y, z = at.z;

        switch (kind()) {
            case EXPLOSIVE -> {
                sw.createExplosion(this, null, null, x, y, z, EXPLOSION_POWER,
                        false, World.ExplosionSourceType.NONE);
                discard();
            }
            case FIRE -> {
                sw.spawnParticles(ParticleTypes.FLAME, x, y, z, 20, 0.4, 0.3, 0.4, 0.03);
                sw.playSound(null, BlockPos.ofFloored(at), SoundEvents.ITEM_FIRECHARGE_USE,
                        SoundCategory.PLAYERS, 0.8f, 1.2f);
                for (LivingEntity le : sw.getEntitiesByClass(LivingEntity.class,
                        new Box(x - 1.6, y - 1.6, z - 1.6, x + 1.6, y + 1.6, z + 1.6),
                        e -> e.isAlive() && e != getOwner())) {
                    le.setOnFireFor(3);
                }
            }
            case STORM -> {
                LightningEntity bolt = EntityType.LIGHTNING_BOLT.create(sw);
                if (bolt != null) {
                    bolt.refreshPositionAfterTeleport(x, y, z);
                    if (getOwner() instanceof ServerPlayerEntity sp) bolt.setChanneler(sp);
                    sw.spawnEntity(bolt);
                }
                discard();
            }
            case SMOKE -> {
                sw.spawnParticles(ParticleTypes.LARGE_SMOKE, x, y + 0.5, z, 120, 1.6, 1.0, 1.6, 0.02);
                sw.playSound(null, BlockPos.ofFloored(at), SoundEvents.ENTITY_GENERIC_EXTINGUISH_FIRE,
                        SoundCategory.PLAYERS, 1.0f, 0.8f);
                for (LivingEntity le : sw.getEntitiesByClass(LivingEntity.class,
                        new Box(x, y, z, x, y, z).expand(SMOKE_RADIUS),
                        e -> e.isAlive() && e != getOwner())) {
                    le.addStatusEffect(new StatusEffectInstance(StatusEffects.BLINDNESS, SMOKE_BLIND_TICKS, 0));
                    le.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOWNESS, SMOKE_BLIND_TICKS, 0));
                }
                discard();
            }
            case WARP -> {
                if (getOwner() instanceof ServerPlayerEntity sp) {
                    sw.playSound(null, sp.getBlockPos(), SoundEvents.ENTITY_ENDERMAN_TELEPORT,
                            SoundCategory.PLAYERS, 0.9f, 1.0f);
                    sp.requestTeleport(x, y + 0.2, z);
                    sp.fallDistance = 0f;
                    sw.playSound(null, BlockPos.ofFloored(at), SoundEvents.ENTITY_ENDERMAN_TELEPORT,
                            SoundCategory.PLAYERS, 0.9f, 1.0f);
                    sw.spawnParticles(ParticleTypes.PORTAL, x, y + 0.5, z, 40, 0.4, 0.8, 0.4, 0.1);
                }
                discard();
            }
            case MAGNET -> {
                int n = 0;
                for (ItemEntity item : sw.getEntitiesByClass(ItemEntity.class,
                        new Box(x, y, z, x, y, z).expand(MAGNET_RADIUS), e -> e.isAlive())) {
                    item.refreshPositionAfterTeleport(x, y + 0.3, z);
                    item.setVelocity(Vec3d.ZERO);
                    n++;
                }
                sw.spawnParticles(ParticleTypes.ENCHANT, x, y + 0.6, z, 60, 1.2, 0.6, 1.2, 0.6);
                sw.playSound(null, BlockPos.ofFloored(at), SoundEvents.BLOCK_BEACON_ACTIVATE,
                        SoundCategory.PLAYERS, 0.6f, 1.8f);
                if (n > 0 && getOwner() instanceof ServerPlayerEntity sp) {
                    sp.sendMessage(Text.literal("§b🧲 " + n + " objet(s) rappelé(s)"), true);
                }
                discard();
            }
            case LURE -> {
                sw.playSound(null, BlockPos.ofFloored(at), SoundEvents.BLOCK_NOTE_BLOCK_BELL.value(),
                        SoundCategory.NEUTRAL, 1.0f, 1.4f);
                sw.spawnParticles(ParticleTypes.NOTE, x, y + 0.4, z, 14, 0.4, 0.3, 0.4, 0.05);
            }
            default -> { /* le reste n'agit que sur une cible */ }
        }
    }

    /** utilitaire partagé : la liste des vivants d'une boîte, sans le tireur. */
    public List<LivingEntity> aroundExceptOwner(ServerWorld sw, double r) {
        return sw.getEntitiesByClass(LivingEntity.class, getBoundingBox().expand(r),
                e -> e.isAlive() && e != getOwner() && !(e instanceof PlayerEntity p && p == getOwner()));
    }
}
