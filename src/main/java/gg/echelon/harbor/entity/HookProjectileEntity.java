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
    private static final int PULLING = 3;          // planté dans un flottant : on le TRACTE au joueur

    private static final int LANDED_TICKS = 18;    // durée de la traction sur place
    private static final double PULL_RADIUS = 8.0; // rayon de halage autour du crochet
    private static final int PULL_CAP = 64;        // entités halées max au total (large)
    private static final double RETURN_SPEED = 1.4;
    private static final int MAX_LIFE = 200;       // filet de sécurité global
    private static final int CAPTURE_CAP = 2;      // prises VIVANTES max par lancer (anti-capture de masse)

    // ── traction d'un flottant accroché ──
    private static final double ATTACH_RADIUS = 1.5;  // le crochet se plante s'il passe à ≤1,5 bloc
    private static final int PULL_DURATION = 32;      // ~1,6 s de traction
    private static final double ARRIVE_DIST = 2.0;    // arrivée : la prise livre son butin
    private static final double MAX_PULL_DIST = 40;   // joueur trop loin : corde relâchée
    private static final double ARC_HEIGHT = 0.7;     // léger arc au-dessus de l'eau

    /** phase synchronisée au client (spin du renderer + tension de la corde). */
    private static final net.minecraft.entity.data.TrackedData<Byte> PHASE =
            net.minecraft.entity.data.DataTracker.registerData(HookProjectileEntity.class,
                    net.minecraft.entity.data.TrackedDataHandlerRegistry.BYTE);

    private int landedTicks = 0;
    private int reeled = 0;
    private int captured = 0;   // prises vivantes déjà mises en bocal ce lancer

    // état de traction (serveur uniquement — le client suit les positions synchronisées)
    // ── TIER du crochet lanceur (cf. RaftHookItem) — neutre par défaut ──
    private float tierPull = 1f, tierRadius = 1f;
    private int tierLuck;

    private java.util.Set<String> tierFlags = java.util.Set.of();
    /** SPECTRAL : nombre de parois restantes a traverser (1 au lancer). */
    private int phaseLeft;

    /** reglages du tier, poses par l'item au lancer. */
    public void tune(float pullMult, float radiusMult, int luckPct, java.util.Set<String> flags) {
        this.tierPull = Math.max(0.5f, pullMult);
        this.tierRadius = Math.max(0.5f, radiusMult);
        this.tierLuck = Math.max(0, luckPct);
        this.tierFlags = flags == null ? java.util.Set.of() : flags;
        this.phaseLeft = this.tierFlags.contains("phase") ? 1 : 0;
    }

    /** bonus du tier appliques au debris hale (butin, flammes, naufrageur). */
    private void applyDriftPerks(DriftEntity d, PlayerEntity player) {
        int luck = tierLuck;
        // BLAZE : le tonneau ramene arrive « passe a la forge » — flammes + butin
        if (tierFlags.contains("fire")) { d.setOnFireFor(3); luck = Math.max(luck, 10); }
        // DU NAUFRAGEUR : butin bonus seulement si un ennemi rode a proximite
        if (tierFlags.contains("wrecker") && player != null && !getWorld().getEntitiesByClass(
                net.minecraft.entity.mob.HostileEntity.class,
                player.getBoundingBox().expand(8), h -> true).isEmpty()) {
            luck = Math.max(luck, 20);
        }
        if (luck > 0) d.hookLuck = Math.max(d.hookLuck, luck);
        // MAIN DU KRAKEN : le style est la recompense — encre a l'impact
        if (tierFlags.contains("kraken")) {
            ((net.minecraft.server.world.ServerWorld) getWorld()).spawnParticles(
                    net.minecraft.particle.ParticleTypes.SQUID_INK,
                    d.getX(), d.getY() + 0.4, d.getZ(), 16, 0.3, 0.25, 0.3, 0.04);
        }
    }

    private Entity pullTarget;
    private int pullTicks;
    private Vec3d pullStart;
    /** durée effective de CETTE traction : PULL_DURATION raccourci par le
     *  laboratoire (piste « vitesse de harpon », jusqu'à ~40 % plus rapide). */
    private int pullDuration = PULL_DURATION;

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

    /** vrai pendant la traction d'une prise : corde tendue qui vibre (HookRopeFx). */
    public boolean isPulling() { return phase() == PULLING; }

    @Override
    public void tick() {
        int phase = phase();
        // retour et traction : on pilote tout nous-mêmes (pas de gravité, pas de collision)
        if (phase == RETURNING) {
            this.noClip = true;
            if (!getWorld().isClient) tickReturn();
            // déplacement manuel en ligne droite (le client suit la position synchronisée)
            this.setPosition(this.getPos().add(this.getVelocity()));
        } else if (phase == PULLING) {
            this.noClip = true;
            if (!getWorld().isClient) tickPull();
        } else {
            super.tick();
            if (!getWorld().isClient) {
                if (phase == FLYING && tryAttachNearby()) return;        // prise flottante à portée
                if (phase() == FLYING && this.isTouchingWater()) land(); // l'eau arrête le crochet
                if (phase() == LANDED) tickLanded();
            }
        }

        if (!getWorld().isClient && this.age > MAX_LIFE) discard();
    }

    @Override
    public void remove(RemovalReason reason) {
        releasePull();   // jamais d'entité fantôme si le crochet disparaît en pleine traction
        super.remove(reason);
    }

    /** relance du hook : l'ancien lancer (et sa traction éventuelle) est relâché proprement. */
    public void releaseAndDiscard() {
        releasePull();
        discard();
    }

    @Override
    protected void onCollision(HitResult hit) {
        if (getWorld().isClient || phase() != FLYING) return;   // au retour, on traverse tout
        if (hit instanceof net.minecraft.util.hit.EntityHitResult ehr && tryAttach(ehr.getEntity())) return;
        // SPECTRAL : traverse UNE paroi — le crochet continue derriere la coque
        if (phaseLeft > 0 && hit instanceof net.minecraft.util.hit.BlockHitResult) {
            phaseLeft--;
            ((net.minecraft.server.world.ServerWorld) getWorld()).spawnParticles(
                    net.minecraft.particle.ParticleTypes.PORTAL,
                    getX(), getY(), getZ(), 10, 0.2, 0.2, 0.2, 0.05);
            return;
        }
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

        double radius = PULL_RADIUS * tierRadius;   // or/diamant/échelonium halent plus large
        Box box = Box.of(getPos(), radius * 2, radius * 2, radius * 2);
        var near = getWorld().getOtherEntities(this, box,
                e -> e.getPos().distanceTo(getPos()) <= radius);

        // ── PASSE 1 : HALAGE (garanti, jamais bloqué par la capture) ──
        // débris du mod, items, orbes d'xp, barques, tout non-vivant qui flotte.
        // On épargne le crochet, le lanceur, les joueurs et les êtres vivants.
        for (Entity e : near) {
            if (reeled >= PULL_CAP) break;
            // DE SIRENE : les poissons aussi finissent dans la cale
            if (tierFlags.contains("siren") && e instanceof net.minecraft.entity.passive.FishEntity) {
                reelToward(e, player, 0.8); reeled++; continue;
            }
            if (e == player || e instanceof PlayerEntity || e instanceof net.minecraft.entity.LivingEntity) continue;
            if (e instanceof DriftEntity d) {
                applyDriftPerks(d, player);
                d.reelTo(player); reeled++; continue;
            }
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

    // ── ACCROCHAGE & TRACTION D'UN FLOTTANT ───────────────────────────

    /** vrai si e est une prise légitime pour le harpon (flottants récupérables + mines). */
    private static boolean isHookable(Entity e) {
        if (e instanceof DriftEntity || e instanceof MineEntity) return true;
        if (e instanceof CoconutEntity || e instanceof RumBottleEntity) return e.isTouchingWater();
        return false;
    }

    /** en vol : cherche une prise à ≤{@link #ATTACH_RADIUS} du crochet et s'y plante. */
    private boolean tryAttachNearby() {
        Box box = getBoundingBox().expand(ATTACH_RADIUS);
        Entity best = null;
        double bd = ATTACH_RADIUS;
        for (Entity e : getWorld().getOtherEntities(this, box, HookProjectileEntity::isHookable)) {
            double d = e.getPos().distanceTo(getPos());
            if (d < bd) { bd = d; best = e; }
        }
        return best != null && tryAttach(best);
    }

    /** le crochet SE PLANTE dans la prise. Mine / tonneau de poudre : mèche à distance. */
    private boolean tryAttach(Entity e) {
        if (e == null || e.isRemoved() || !isHookable(e)) return false;

        // mine marine : l'accrocher l'amorce — elle saute à distance après ~0,5 s.
        if (e instanceof MineEntity mine) {
            mine.igniteByHook();
            setPhase(RETURNING);
            return true;
        }
        // tonneau de poudre dérivant : même traitement, on ne le RAMÈNE pas chez soi.
        if (e instanceof DriftEntity d6 && d6.variant() == 6) {
            d6.igniteByHook();
            setPhase(RETURNING);
            return true;
        }

        pullTarget = e;
        pullTicks = 0;
        pullStart = e.getPos();
        // tier du crochet (fer/diamant/échelonium tractent plus vite) PUIS
        // bonus du laboratoire — les deux se cumulent, plancher 6 ticks.
        pullDuration = getOwner() instanceof PlayerEntity ple
                ? Math.max(6, Math.round(PULL_DURATION / tierPull
                        * gg.echelon.harbor.game.Lab.pullSpeedMul(ple.getUuid())))
                : Math.max(6, Math.round(PULL_DURATION / tierPull));
        if (e instanceof DriftEntity d) {
            applyDriftPerks(d, getOwner() instanceof PlayerEntity ple ? ple : null);
            d.setHarpoonPulled(true);
        }
        // ANCRE : la traction ralentit le lanceur 1 s — la contrepartie du poids
        if (tierFlags.contains("anchor") && getOwner() instanceof net.minecraft.entity.LivingEntity lo) {
            lo.addStatusEffect(new net.minecraft.entity.effect.StatusEffectInstance(
                    net.minecraft.entity.effect.StatusEffects.SLOWNESS, 20, 1));
        }
        this.setVelocity(Vec3d.ZERO);
        this.setPosition(e.getPos().add(0, e.getHeight() * 0.5, 0));
        setPhase(PULLING);
        getWorld().playSound(null, getBlockPos(), SoundEvents.ITEM_TRIDENT_HIT,
                SoundCategory.PLAYERS, 0.9f, 1.15f);
        if (getWorld() instanceof net.minecraft.server.world.ServerWorld sw) {
            sw.spawnParticles(net.minecraft.particle.ParticleTypes.SPLASH,
                    e.getX(), e.getY() + 0.2, e.getZ(), 10, 0.3, 0.15, 0.3, 0.08);
        }
        return true;
    }

    /** phase PULLING : la prise est halée le long de la corde vers le joueur (~1,5 s). */
    private void tickPull() {
        Entity ownerE = getOwner();
        if (!(ownerE instanceof PlayerEntity player) || !player.isAlive() || player.isRemoved()
                || player.getWorld() != getWorld()) {
            releasePull();
            discard();
            return;
        }
        Entity t = pullTarget;
        if (t == null || t.isRemoved()) {   // prise morte / disparue en route
            releasePull();
            setPhase(RETURNING);
            return;
        }
        if (player.getPos().distanceTo(t.getPos()) > MAX_PULL_DIST) {   // joueur parti trop loin
            releasePull();
            setPhase(RETURNING);
            return;
        }

        pullTicks++;
        double raw = Math.min(1.0, pullTicks / (double) pullDuration);
        double ease = raw * raw * (3 - 2 * raw);   // smoothstep : accélère doucement, ralentit à l'arrivée

        // trajectoire tirée le long de la corde : lerp + léger arc + houle
        Vec3d dest = player.getPos().add(0, 0.3, 0);
        double x = net.minecraft.util.math.MathHelper.lerp(ease, pullStart.x, dest.x);
        double z = net.minecraft.util.math.MathHelper.lerp(ease, pullStart.z, dest.z);
        double y = net.minecraft.util.math.MathHelper.lerp(ease, pullStart.y, dest.y)
                + ARC_HEIGHT * Math.sin(Math.PI * raw)                                        // arc au-dessus de l'eau
                + gg.echelon.harbor.game.Waves.height(getWorld(), x, z) * 0.4 * (1 - ease);   // suit la houle
        Vec3d pos = new Vec3d(x, y, z);

        Vec3d delta = pos.subtract(t.getPos());
        t.setVelocity(delta);          // aide l'interpolation client
        t.velocityModified = true;
        t.setPosition(pos);
        t.fallDistance = 0;
        this.setVelocity(Vec3d.ZERO);
        this.setPosition(pos.add(0, t.getHeight() * 0.5, 0));   // le crochet reste planté dans la prise

        // éclaboussures en chemin
        if (pullTicks % 3 == 0 && getWorld() instanceof net.minecraft.server.world.ServerWorld sw) {
            sw.spawnParticles(net.minecraft.particle.ParticleTypes.SPLASH,
                    pos.x, pos.y + 0.1, pos.z, 5, 0.3, 0.1, 0.3, 0.05);
        }

        // arrivée : la prise livre sa récompense NORMALE puis disparaît en petit burst
        if (t.getPos().distanceTo(player.getPos()) <= ARRIVE_DIST || raw >= 1.0) {
            deliver(t, player);
        }
    }

    /** arrivée au joueur : même récompense que la récolte classique, puis burst. */
    private void deliver(Entity t, PlayerEntity player) {
        Vec3d at = t.getPos();
        if (t instanceof DriftEntity d) {
            d.setHarpoonPulled(false);
            d.harpoonCollect(player);   // = collect() : loots, FirstCatch, Achievements, sons
        } else if (t instanceof CoconutEntity c) {
            c.retrieveWhole();          // noix de coco entière, comme un repêchage
        } else if (t instanceof RumBottleEntity r) {
            var stack = new net.minecraft.item.ItemStack(HarborBlocks.RUM_BOTTLE, 1);
            if (!player.giveItemStack(stack)) player.dropItem(stack, false);
            getWorld().playSound(null, player.getBlockPos(), SoundEvents.BLOCK_FIRE_EXTINGUISH,
                    SoundCategory.PLAYERS, 0.7f, 1.2f);
            r.discard();
        }
        pullTarget = null;
        if (getWorld() instanceof net.minecraft.server.world.ServerWorld sw) {
            sw.spawnParticles(net.minecraft.particle.ParticleTypes.BUBBLE_POP,
                    at.x, at.y + 0.3, at.z, 10, 0.25, 0.2, 0.25, 0.06);
            sw.spawnParticles(net.minecraft.particle.ParticleTypes.SPLASH,
                    at.x, at.y + 0.2, at.z, 8, 0.3, 0.15, 0.3, 0.08);
        }
        getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_FISHING_BOBBER_RETRIEVE,
                SoundCategory.PLAYERS, 0.8f, 1.1f);
        setPhase(RETURNING);
    }

    /** corde relâchée proprement : la prise reprend sa vie normale, zéro fantôme. */
    private void releasePull() {
        if (pullTarget instanceof DriftEntity d && !d.isRemoved()) d.setHarpoonPulled(false);
        pullTarget = null;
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
