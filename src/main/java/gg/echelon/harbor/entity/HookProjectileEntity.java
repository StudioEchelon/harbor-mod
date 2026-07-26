package gg.echelon.harbor.entity;

import gg.echelon.harbor.HarborBlocks;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.thrown.ThrownItemEntity;
import net.minecraft.item.Item;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * CROCHET LANCÉ du hook de raft : vole en cloche (gravité réduite), se plante
 * là où il touche (bloc / entité / eau), HALE pendant un instant les caisses
 * flottantes ({@link DriftEntity}) et objets ramassables autour de lui, puis
 * REVIENT en ligne tendue vers le lanceur. Trois phases : FLYING → LANDED →
 * RETURNING. Le owner est déjà synchronisé par ThrownItemEntity, la corde
 * côté client (HookRopeFx) n'a besoin de rien de plus.
 */
public class HookProjectileEntity extends ThrownItemEntity {

    private static final int FLYING = 0;
    private static final int LANDED = 1;
    private static final int RETURNING = 2;

    private static final int LANDED_TICKS = 18;    // durée de la traction sur place
    private static final double PULL_RADIUS = 8.0; // rayon de halage autour du crochet
    private static final int PULL_CAP = 64;        // entités halées max au total (large)
    private static final double RETURN_SPEED = 1.4;
    private static final int MAX_LIFE = 200;       // filet de sécurité global
    private static final int CAPTURE_CAP = 2;      // prises VIVANTES max par lancer (anti-capture de masse)

    /** phase synchronisée au client (spin du renderer + tension de la corde). */
    private static final net.minecraft.entity.data.TrackedData<Byte> PHASE =
            net.minecraft.entity.data.DataTracker.registerData(HookProjectileEntity.class,
                    net.minecraft.entity.data.TrackedDataHandlerRegistry.BYTE);

    private int landedTicks = 0;
    private int reeled = 0;
    private int captured = 0;   // prises vivantes déjà mises en bocal ce lancer

    public HookProjectileEntity(EntityType<? extends ThrownItemEntity> type, World world) {
        super(type, world);
    }

    public HookProjectileEntity(EntityType<? extends ThrownItemEntity> type, LivingEntity owner, World world) {
        super(type, owner, world);
    }

    @Override
    protected Item getDefaultItem() { return HarborBlocks.RAFT_HOOK; }

    @Override
    protected void initDataTracker(net.minecraft.entity.data.DataTracker.Builder builder) {
        super.initDataTracker(builder);
        builder.add(PHASE, (byte) FLYING);
    }

    private int phase() { return this.dataTracker.get(PHASE); }

    private void setPhase(int p) {
        if (!getWorld().isClient) this.dataTracker.set(PHASE, (byte) p);
    }

    /** gravité réduite : trajectoire en cloche lisible, façon grappin de Raft. */
    @Override
    protected double getGravity() { return 0.06; }

    /** vrai tant que le crochet tournoie en vol (pour le renderer). */
    public boolean isSpinning() { return phase() == FLYING; }

    /** vrai en phase retour : corde tendue, pas d'affaissement (HookRopeFx). */
    public boolean isReturning() { return phase() == RETURNING; }

    @Override
    public void tick() {
        int phase = phase();
        // en phase retour on pilote tout nous-mêmes (pas de gravité, pas de collision)
        if (phase == RETURNING) {
            this.noClip = true;
            if (!getWorld().isClient) tickReturn();
            // déplacement manuel en ligne droite (le client suit la position synchronisée)
            this.setPosition(this.getPos().add(this.getVelocity()));
        } else {
            super.tick();
            if (!getWorld().isClient) {
                if (phase == FLYING && this.isTouchingWater()) land();   // l'eau arrête le crochet
                if (phase() == LANDED) tickLanded();
            }
        }

        if (!getWorld().isClient && this.age > MAX_LIFE) discard();
    }

    @Override
    protected void onCollision(HitResult hit) {
        if (getWorld().isClient || phase() != FLYING) return;   // au retour, on traverse tout
        land();
    }

    /** impact : le crochet se plante (léger enfoncement) et passe en traction. */
    private void land() {
        if (phase() != FLYING) return;
        setPhase(LANDED);
        landedTicks = 0;
        this.setVelocity(Vec3d.ZERO);
        getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_FISHING_BOBBER_SPLASH,
                SoundCategory.PLAYERS, 0.8f, 1.1f);
    }

    /** phase LANDED : hale caisses et items vers le lanceur pendant quelques ticks. */
    private void tickLanded() {
        this.setVelocity(Vec3d.ZERO);

        Entity owner = getOwner();
        if (!(owner instanceof PlayerEntity player) || !player.isAlive()) { discard(); return; }

        Box box = Box.of(getPos(), PULL_RADIUS * 2, PULL_RADIUS * 2, PULL_RADIUS * 2);
        var near = getWorld().getOtherEntities(this, box,
                e -> e.getPos().distanceTo(getPos()) <= PULL_RADIUS);

        // ── PASSE 1 : HALAGE (garanti, jamais bloqué par la capture) ──
        // débris du mod, items, orbes d'xp, barques, tout non-vivant qui flotte.
        // On épargne le crochet, le lanceur, les joueurs et les êtres vivants.
        for (Entity e : near) {
            if (reeled >= PULL_CAP) break;
            if (e == player || e instanceof PlayerEntity || e instanceof net.minecraft.entity.LivingEntity) continue;
            if (e instanceof DriftEntity d) { d.reelTo(player); reeled++; continue; }
            if (e instanceof ItemEntity it) {
                if (it.cannotPickup()) continue;
                it.setPickupDelay(0);
                reelToward(it, player, 0.9);
                reeled++;
                continue;
            }
            if (e.isTouchingWater()
                    || e instanceof net.minecraft.entity.ExperienceOrbEntity
                    || e instanceof net.minecraft.entity.vehicle.BoatEntity) {
                reelToward(e, player, 0.8);
                reeled++;
            }
        }

        // ── PASSE 2 : MODE NASSE (capture d'un petit critter, isolée + protégée) ──
        // Un souci ici ne peut PLUS empêcher le halage ci-dessus (passe 1 déjà faite).
        for (Entity e : near) {
            if (captured >= CAPTURE_CAP) break;
            if (!(e instanceof net.minecraft.entity.LivingEntity) || e instanceof PlayerEntity || !e.isAlive()) continue;
            try {
                // WHITELIST STRICTE (jamais boss/Kraken/requin/hostile — Species tranche).
                // ZONAGE Phase 2 : région + profondeur décident de l'espèce obtenue.
                int capRegion = gg.echelon.harbor.game.SeaRegions.regionId(e.getX(), e.getZ());
                int capDepth = (int) (getWorld().getSeaLevel() - e.getY());
                gg.echelon.harbor.game.Species sp =
                        gg.echelon.harbor.game.Species.fromCapture(e, capRegion, capDepth);
                if (sp != null) {
                    // ANTI-DUPE : retrait serveur AVANT de créer l'item, atomique.
                    e.discard();
                    captured++;
                    var jar = gg.echelon.harbor.item.BocalCreatureItem.of(sp);
                    if (!player.giveItemStack(jar)) player.dropItem(jar, false);
                    getWorld().playSound(null, getBlockPos(), SoundEvents.ITEM_BUCKET_FILL_FISH,
                            SoundCategory.PLAYERS, 0.9f, 1.2f);
                    if (getWorld() instanceof net.minecraft.server.world.ServerWorld sw) {
                        sw.spawnParticles(net.minecraft.particle.ParticleTypes.SPLASH,
                                e.getX(), e.getY(), e.getZ(), 12, 0.3, 0.3, 0.3, 0.1);
                    }
                    if (player instanceof net.minecraft.server.network.ServerPlayerEntity spl) {
                        gg.echelon.harbor.game.Voyages.onCapture(spl, sp, capRegion);
                        gg.echelon.harbor.game.Bestiary.onCapture(spl, sp);   // PHASE 5 : bestiaire + PR recherche
                    }
                }
            } catch (Exception ignored) { /* capture ratée : le halage (passe 1) a déjà eu lieu */ }
        }

        if (++landedTicks >= LANDED_TICKS) setPhase(RETURNING);
    }

    /** propulse une entité vers le lanceur (halage). */
    private void reelToward(Entity e, PlayerEntity player, double speed) {
        Vec3d pull = player.getPos().add(0, 0.4, 0).subtract(e.getPos());
        double d = pull.length();
        if (d < 0.1) return;
        e.setVelocity(pull.multiply(speed / d));
        e.velocityModified = true;
    }

    /** phase RETURNING : ligne droite vers le lanceur, corde tendue. */
    private void tickReturn() {
        Entity owner = getOwner();
        if (owner == null || !owner.isAlive()) {
            if (!getWorld().isClient) discard();
            return;
        }
        Vec3d target = owner.getEyePos().add(0, -0.3, 0);
        Vec3d to = target.subtract(getPos());
        double dist = to.length();
        if (dist < 1.8) {
            if (!getWorld().isClient) discard();
            return;
        }
        this.setVelocity(to.multiply(RETURN_SPEED / dist));
    }
}
