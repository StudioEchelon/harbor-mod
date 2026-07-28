package gg.echelon.harbor.entity;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.ai.goal.ActiveTargetGoal;
import net.minecraft.entity.ai.goal.LookAroundGoal;
import net.minecraft.entity.ai.goal.LookAtEntityGoal;
import net.minecraft.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.entity.ai.goal.RevengeGoal;
import net.minecraft.entity.ai.goal.SwimGoal;
import net.minecraft.entity.ai.goal.WanderAroundFarGoal;
import net.minecraft.entity.boss.BossBar;
import net.minecraft.entity.boss.ServerBossBar;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.damage.DamageTypes;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.world.World;

/**
 * BASE DES 3 MINI-BOSS morts-vivants (Roi Squelette, Roi Zombie, Amiral Noyé).
 *
 * <p>Reprend la discipline de {@link KrakenEntity}, qui a coûté cher au projet :
 * un boss {@code setPersistent()} n'est JAMAIS nettoyé par le despawn vanilla,
 * donc chaque apparition non tuée s'accumule et tick à vie. D'où les deux
 * garde-fous obligatoires, ici factorisés :</p>
 * <ul>
 *   <li>{@link #maxPerWorld()} — plafond de population vérifié au 1er tick serveur ;</li>
 *   <li>despawn d'abandon — plus aucun joueur à {@link #ABANDON_RADIUS} blocs
 *       pendant 30 s → il s'efface (sinon bossbar fantôme + tick perpétuel).</li>
 * </ul>
 *
 * <p>Deux phases : la bascule se fait à 50 % de vie, une seule fois
 * ({@link #phase2} persiste en NBT pour survivre à un rechargement de chunk).</p>
 */
public abstract class UndeadBossEntity extends HostileEntity {

    /** rayon d'abandon : plus personne à cette distance = plus personne ne le combat. */
    protected static final double ABANDON_RADIUS = 120.0;
    /** nombre de vérifications espacées de 100 ticks avant l'effacement (= 30 s). */
    private static final int ABANDON_CHECKS = 6;
    /** rayon d'affichage de la bossbar. */
    protected static final double BAR_RADIUS = 60.0;

    private ServerBossBar bar;
    private int lonely = 0;
    /** vrai dès que la barre est passée sous 50 % — la bascule ne joue qu'une fois. */
    protected boolean phase2 = false;

    protected UndeadBossEntity(EntityType<? extends HostileEntity> type, World world) {
        super(type, world);
        setPersistent();
    }

    // ── identité affichée / réglages par boss ──────────────────────────

    /** libellé de la bossbar (avec son emoji). */
    protected abstract Text bossName();
    /** couleur de la bossbar. */
    protected abstract BossBar.Color barColor();
    /** plafond dur d'exemplaires vivants par monde. */
    protected int maxPerWorld() { return 1; }
    /** un tick de comportement, garanti côté serveur. */
    protected abstract void tickBoss(ServerWorld world);
    /** ce qui se passe au passage en phase 2. */
    protected abstract void onPhase2(ServerWorld world);
    /** butin exclusif (couronne / trophée) — l'or et le jeton sont gérés ici. */
    protected abstract ItemStack trophy();
    /** or versé au tueur. */
    protected int goldReward() { return 350; }

    @Override
    protected void initGoals() {
        this.goalSelector.add(0, new SwimGoal(this));
        this.goalSelector.add(2, new MeleeAttackGoal(this, 1.0, false));
        this.goalSelector.add(7, new WanderAroundFarGoal(this, 0.8));
        this.goalSelector.add(8, new LookAtEntityGoal(this, PlayerEntity.class, 16f));
        this.goalSelector.add(9, new LookAroundGoal(this));
        this.targetSelector.add(1, new RevengeGoal(this));
        this.targetSelector.add(2, new ActiveTargetGoal<>(this, PlayerEntity.class, true));
    }

    @Override
    public void tick() {
        super.tick();
        if (getWorld().isClient) return;
        ServerWorld world = (ServerWorld) getWorld();

        // ── PLAFOND DE POPULATION : une seule requête d'index, au 1er tick ──
        if (this.age == 1) {
            int others = world.getEntitiesByClass(getClass(),
                    getBoundingBox().expand(384), e -> e != this && e.isAlive()).size();
            if (others >= maxPerWorld()) { discard(); return; }
            world.playSound(null, getBlockPos(), SoundEvents.ENTITY_WITHER_SPAWN,
                    SoundCategory.HOSTILE, 0.7f, 1.4f);
        }

        // ── DESPAWN D'ABANDON (le boss est persistent : rien d'autre ne le nettoie) ──
        if (this.age > 600 && this.age % 100 == 0) {
            if (world.getClosestPlayer(this, ABANDON_RADIUS) == null) {
                if (++lonely >= ABANDON_CHECKS) { discard(); return; }
            } else {
                lonely = 0;
            }
        }

        // ── bossbar ────────────────────────────────────────────────────
        if (bar == null) bar = new ServerBossBar(bossName(), barColor(), BossBar.Style.NOTCHED_10);
        bar.setPercent(Math.max(0f, getHealth() / getMaxHealth()));
        if (this.age % 20 == 0) {
            for (ServerPlayerEntity pl : world.getPlayers()) {
                if (pl.squaredDistanceTo(this) < BAR_RADIUS * BAR_RADIUS) bar.addPlayer(pl);
                else bar.removePlayer(pl);
            }
            // même purge que le kraken : un joueur TP hors dimension n'est plus
            // dans world.getPlayers() → bossbar collée à l'écran s'il n'est pas retiré.
            for (ServerPlayerEntity pl : java.util.List.copyOf(bar.getPlayers())) {
                if (pl.isDisconnected() || pl.getServerWorld() != world) bar.removePlayer(pl);
            }
        }

        // ── bascule de phase ───────────────────────────────────────────
        if (!phase2 && getHealth() < getMaxHealth() * 0.5f) {
            phase2 = true;
            bar.setColor(BossBar.Color.RED);
            world.spawnParticles(ParticleTypes.SOUL, getX(), getY() + 1.5, getZ(), 40, 0.8, 1.0, 0.8, 0.05);
            world.playSound(null, getBlockPos(), SoundEvents.ENTITY_WITHER_HURT,
                    SoundCategory.HOSTILE, 1.2f, 0.7f);
            announce(world, "§c⚔ §f" + bossName().getString() + " §centre en fureur !");
            onPhase2(world);
        }

        tickBoss(world);
    }

    /** message aux joueurs proches du combat. */
    protected void announce(ServerWorld world, String msg) {
        for (ServerPlayerEntity pl : world.getPlayers()) {
            if (pl.squaredDistanceTo(this) < 80 * 80) gg.echelon.harbor.game.Notify.info(pl, Text.literal(msg));
        }
    }

    @Override
    public void onDeath(DamageSource source) {
        super.onDeath(source);
        if (getWorld().isClient) return;
        ServerWorld world = (ServerWorld) getWorld();
        world.spawnParticles(ParticleTypes.SOUL_FIRE_FLAME, getX(), getY() + 1.2, getZ(), 60, 1.0, 1.2, 1.0, 0.08);
        world.playSound(null, getBlockPos(), SoundEvents.ENTITY_WITHER_DEATH,
                SoundCategory.HOSTILE, 1.2f, 1.3f);

        // BUTIN EXCLUSIF : trophée + or + jeton de labo (+ os pour la route)
        dropStack(trophy());
        dropStack(new ItemStack(Items.BONE, 4 + random.nextInt(5)));
        dropStack(new ItemStack(gg.echelon.harbor.HarborNewItems.LAB_TOKEN));
        if (source.getAttacker() instanceof ServerPlayerEntity killer) {
            gg.echelon.harbor.game.Gold.add(killer.getUuid(), goldReward());
            gg.echelon.harbor.game.Notify.info(killer, Text.literal("§6⛃ §f+" + goldReward() + " §7(" + bossName().getString() + ")"));
        }
        announce(world, "§6☠ §f" + bossName().getString() + " §6est tombé !");
        if (bar != null) { bar.clearPlayers(); bar.setVisible(false); }
    }

    @Override
    public void remove(RemovalReason reason) {
        if (bar != null) { bar.clearPlayers(); bar.setVisible(false); }
        super.remove(reason);
    }

    @Override
    public boolean isInvulnerableTo(DamageSource source) {
        return source.isOf(DamageTypes.DROWN)
                || source.isOf(DamageTypes.IN_WALL)
                || source.isOf(DamageTypes.FALL)
                || super.isInvulnerableTo(source);
    }

    /** les rois ne se laissent pas balader : recul très réduit. */
    @Override
    public boolean canBeLeashed() { return false; }

    @Override
    public boolean canTarget(LivingEntity target) {
        // ne s'en prend jamais aux alliés invoqués par la lanterne du joueur ?
        // Si : ce sont des adversaires légitimes — mais jamais à ses propres sbires.
        if (target instanceof CrewSkeletonEntity || target instanceof CorsairDrownedEntity) return false;
        return super.canTarget(target);
    }

    @Override
    public void writeCustomDataToNbt(NbtCompound nbt) {
        super.writeCustomDataToNbt(nbt);
        nbt.putBoolean("HarborPhase2", phase2);
    }

    @Override
    public void readCustomDataFromNbt(NbtCompound nbt) {
        super.readCustomDataFromNbt(nbt);
        phase2 = nbt.getBoolean("HarborPhase2");
    }
}
