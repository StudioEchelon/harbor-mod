package gg.echelon.harbor.entity;

import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.HarborFoods;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.data.DataTracker;
import net.minecraft.entity.data.TrackedData;
import net.minecraft.entity.data.TrackedDataHandlerRegistry;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.thrown.ThrownItemEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * BOUCHON DE LA CANNE À TROIS HAMEÇONS.
 *
 * <p><b>Pourquoi une entité maison plutôt que {@code FishingBobberEntity} ?</b>
 * Vanilla ne tolère qu'UN bouchon par joueur : le constructeur de
 * {@code FishingBobberEntity} écrit {@code player.fishHook = this} et son tick
 * appelle {@code removeIfInvalid()}, qui supprime tout bouchon dont le joueur ne
 * pointe plus sur lui. Trois bouchons vanilla d'un même joueur ⇒ les deux
 * premiers disparaissent au tick suivant. Il n'existe aucun point d'extension
 * propre pour lever cette contrainte sans mixin invasif sur
 * {@code PlayerEntity#fishHook}. On réimplémente donc un bouchon léger,
 * autonome, dont on contrôle entièrement le cycle de vie.</p>
 *
 * <p>Cycle : lancé en cloche → touche l'eau → se stabilise (aucune gravité) →
 * attente aléatoire → <b>touche</b> (splash + son + fenêtre de ferrage de 3 s)
 * → relevé par le joueur. Trois bouchons indépendants = trois lignes qui
 * mordent chacune à leur rythme.</p>
 *
 * <p><b>Limites assumées</b> (cf. rapport) : pas de mini-jeu de tension, pas de
 * pêche à l'enchantement vanilla (Mer de chance / Appât ne sont pas lus), pas
 * d'incrément de la statistique {@code FISH_CAUGHT} — sinon
 * {@code Jobs.tickFishing} recréditerait l'XP une seconde fois.</p>
 */
public class TripleBobberEntity extends ThrownItemEntity {

    private static final TrackedData<Byte> STATE =
            DataTracker.registerData(TripleBobberEntity.class, TrackedDataHandlerRegistry.BYTE);

    private static final byte FLYING = 0;
    private static final byte FLOATING = 1;
    private static final byte HOOKED = 2;

    /** durée de vie maximale d'un lancer : ~90 s puis la ligne casse. */
    private static final int MAX_LIFE = 1800;
    /** distance au-delà de laquelle la ligne casse. */
    private static final double MAX_DIST = 48.0;
    /** fenêtre de ferrage : le joueur a 3 s pour relever. */
    private static final int HOOK_WINDOW = 60;

    private int wait = -1;
    private int hookTicks;

    /** bouchon de la CANNE DES ABYSSES : table des profondeurs uniquement. */
    private boolean deep;
    /** multiplicateur d'attente (appâts, cf. {@code Fishing.waitMul}). */
    private float waitMul = 1f;

    public void setDeep(boolean deep) { this.deep = deep; }
    public boolean isDeep() { return deep; }
    public void setWaitMul(float mul) { this.waitMul = mul; }

    public TripleBobberEntity(EntityType<? extends ThrownItemEntity> type, World world) {
        super(type, world);
    }

    public TripleBobberEntity(EntityType<? extends ThrownItemEntity> type, LivingEntity owner, World world) {
        super(type, owner, world);
    }

    /** rendu : l'hameçon du mod (item déjà modélisé, zéro texture à créer). */
    @Override
    protected Item getDefaultItem() { return HarborBlocks.RAFT_HOOK; }

    @Override
    protected void initDataTracker(DataTracker.Builder builder) {
        super.initDataTracker(builder);
        builder.add(STATE, FLYING);
    }

    private byte state() { return this.dataTracker.get(STATE); }

    private void setState(byte s) {
        if (!getWorld().isClient) this.dataTracker.set(STATE, s);
    }

    /** trajectoire en cloche lisible (même réglage que le grappin). */
    @Override
    protected double getGravity() { return 0.055; }

    /** vrai quand ça mord — le renderer client fait plonger le bouchon. */
    public boolean isHooked() { return state() == HOOKED; }

    /** vrai tant que le bouchon tournoie en vol (renderer). */
    public boolean isFlying() { return state() == FLYING; }

    /** le bouchon ne meurt pas au contact d'un bloc : il se pose. */
    @Override
    protected void onCollision(HitResult hit) {
        if (getWorld().isClient || state() != FLYING) return;
        settle();
    }

    @Override
    public void tick() {
        if (state() == FLYING) {
            super.tick();
            if (!getWorld().isClient && this.isTouchingWater()) settle();
        } else {
            this.setVelocity(Vec3d.ZERO);
            this.velocityDirty = true;
            if (!getWorld().isClient) tickFishing();
        }

        if (getWorld().isClient) return;
        Entity owner = getOwner();
        if (owner == null || !owner.isAlive() || owner.getWorld() != getWorld()
                || owner.squaredDistanceTo(this) > MAX_DIST * MAX_DIST
                || this.age > MAX_LIFE) {
            discard();
        }
    }

    /** le bouchon se pose : plus de gravité, l'attente commence. */
    private void settle() {
        if (state() != FLYING) return;
        setState(FLOATING);
        this.setVelocity(Vec3d.ZERO);
        this.setNoGravity(true);
        this.wait = nextWait();
        getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_FISHING_BOBBER_SPLASH,
                SoundCategory.PLAYERS, 0.5f, 1.25f);
    }

    /** 5 à 20 s avant la touche (× appât), tirés indépendamment par ligne. */
    private int nextWait() {
        return Math.max(30, Math.round((100 + this.random.nextInt(300)) * waitMul));
    }

    private void tickFishing() {
        // sorti de l'eau (marée, bloc posé…) : la ligne ne pêche plus, elle attend
        if (!this.isTouchingWater()) return;
        ServerWorld sw = (ServerWorld) getWorld();

        if (state() == HOOKED) {
            if (--hookTicks <= 0) {                 // ferrage raté : on repart en attente
                setState(FLOATING);
                wait = nextWait();
            } else if (hookTicks % 4 == 0) {
                sw.spawnParticles(ParticleTypes.FISHING, getX(), getY() + 0.1, getZ(),
                        3, 0.12, 0.02, 0.12, 0.0);
            }
            return;
        }

        if (wait > 0 && --wait % 40 == 0) {         // frémissements d'attente
            sw.spawnParticles(ParticleTypes.BUBBLE, getX(), getY() + 0.05, getZ(),
                    2, 0.1, 0.0, 0.1, 0.0);
        }
        if (wait > 0) return;

        setState(HOOKED);
        hookTicks = HOOK_WINDOW;
        sw.spawnParticles(ParticleTypes.SPLASH, getX(), getY() + 0.1, getZ(),
                10, 0.25, 0.05, 0.25, 0.05);
        sw.playSound(null, getBlockPos(), SoundEvents.ENTITY_FISHING_BOBBER_SPLASH,
                SoundCategory.PLAYERS, 0.85f, 1.0f);
    }

    /**
     * Relevé de CETTE ligne. Ne donne du butin que si elle était ferrée.
     *
     * @return vrai si une prise a été livrée.
     */
    public boolean reelIn(ServerPlayerEntity pl) { return reelIn(pl, null); }

    /** relevé avec appât monté (biaise la table + roulette trophée). */
    public boolean reelIn(ServerPlayerEntity pl, gg.echelon.harbor.game.Fishing.Bait bait) {
        boolean caught = state() == HOOKED;
        if (caught) {
            ItemStack loot = gg.echelon.harbor.game.Fishing.rollCatch(pl, bait, deep);
            if (bait != null && bait.doubleCatch > 0
                    && pl.getRandom().nextFloat() < bait.doubleCatch) {
                loot.setCount(loot.getCount() * 2);
            }
            gg.echelon.harbor.game.Fishing.maybeTrophy(pl, loot, bait);
            if (!pl.giveItemStack(loot)) pl.dropItem(loot, false);
            if (getWorld() instanceof ServerWorld sw) {
                sw.spawnParticles(ParticleTypes.SPLASH, getX(), getY() + 0.15, getZ(),
                        12, 0.3, 0.1, 0.3, 0.06);
            }
            getWorld().playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_FISHING_BOBBER_RETRIEVE,
                    SoundCategory.PLAYERS, 0.8f, 1.1f);
        }
        discard();
        return caught;
    }

    // NOTE : la table de prises vit désormais dans {@code Fishing.rollCatch}
    // (partagée triple canne / canne des abysses / nasse, biaisée par l'appât).

    /** un bouchon ne pousse pas et ne blesse personne. */
    @Override
    public boolean canHit() { return false; }

    /** le lanceur (typé) — utilisé par le relevé et le rendu de la ligne. */
    public PlayerEntity fisher() {
        return getOwner() instanceof PlayerEntity p ? p : null;
    }
}
