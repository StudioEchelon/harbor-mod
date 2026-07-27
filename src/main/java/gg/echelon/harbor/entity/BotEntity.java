package gg.echelon.harbor.entity;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.MovementType;
import net.minecraft.entity.ai.goal.LookAtEntityGoal;
import net.minecraft.entity.ai.goal.LookAroundGoal;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.data.DataTracker;
import net.minecraft.entity.data.TrackedData;
import net.minecraft.entity.data.TrackedDataHandlerRegistry;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.mob.PathAwareEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.sound.SoundEvent;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * FAUX JOUEUR (bot) rendu comme un vrai joueur côté client (voir BotRenderer).
 *
 * <p>Ce n'est PAS un {@code ServerPlayerEntity} : c'est une entité passive
 * ancrée près du spawn qui sert de « corps » visible. La présence dans le TAB
 * et le compteur de joueurs est gérée séparément par {@code Bots} via des
 * paquets {@code PlayerListS2CPacket}. Comportement : minuscules déplacements,
 * regarde les joueurs proches. Aucun combat, aucune interaction — la logique
 * riche (chat, planning, pêche/emote occasionnelle) vit dans {@code Bots}.
 *
 * <p>Le nom (pseudo du pool) est synchronisé au client via un {@link TrackedData}
 * pour que le renderer retrouve le skin correspondant dans la tablist.
 */
public class BotEntity extends PathAwareEntity {

    /** pseudo affiché + clé de skin (le client résout via la PlayerListEntry). */
    public static final TrackedData<String> BOT_NAME =
            DataTracker.registerData(BotEntity.class, TrackedDataHandlerRegistry.STRING);
    /** slim (skin type Alex) vs classique (Steve) — pour le bon modèle. */
    public static final TrackedData<Boolean> SLIM =
            DataTracker.registerData(BotEntity.class, TrackedDataHandlerRegistry.BOOLEAN);

    /** CENTRE de la zone autorisée (le quartier du spawn) : ne s'en éloigne jamais. */
    private double zoneX, zoneY, zoneZ;
    private double maxRadius = 24.0;   // leash dur : jamais au-delà du centre + ça
    private boolean zoneSet = false;

    /** cible de marche courante (null si aucune). Le « cerveau » (Bots) la fixe. */
    private double targetX, targetZ;
    private boolean hasTarget = false;
    /** état AFK : planté, ne marche pas (regarde encore autour de lui). */
    private boolean afk = false;

    /** vitesse de marche calme (blocs/tick) — ~1,5 b/s, jamais de « tp » visible. */
    private static final double WALK_SPEED = 0.075;

    public BotEntity(EntityType<? extends PathAwareEntity> type, World world) {
        super(type, world);
        this.setPersistent();
        this.experiencePoints = 0;
        this.setInvulnerable(true);
        this.setSilent(true);
    }

    @Override
    protected void initGoals() {
        // uniquement du « regard » : ça suffit à paraître vivant sans trahir un bot.
        // PERF : le 3e paramètre est la PROBABILITÉ d'exécution du goal, pas une
        // intensité. À 0,9 le goal lançait une recherche d'entité (box 16³) 90 %
        // des ticks, par bot. Vanilla utilise 0,02 pour le même rendu visuel.
        this.goalSelector.add(1, new LookAtEntityGoal(this, PlayerEntity.class, 8f, 0.02f));
        this.goalSelector.add(2, new LookAroundGoal(this));
    }

    @Override
    protected void initDataTracker(DataTracker.Builder builder) {
        super.initDataTracker(builder);   // OBLIGATOIRE : enregistre les data des entités parentes (sinon crash « synched data value X not defined »)
        builder.add(BOT_NAME, "");
        builder.add(SLIM, false);
    }

    public static DefaultAttributeContainer.Builder createBotAttributes() {
        return MobEntity.createMobAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 20)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.0)
                .add(EntityAttributes.GENERIC_FOLLOW_RANGE, 12);
    }

    public String botName() { return this.dataTracker.get(BOT_NAME); }

    public void setBotName(String name) {
        this.dataTracker.set(BOT_NAME, name);
        this.setCustomName(net.minecraft.text.Text.literal(name));
        this.setCustomNameVisible(true);
    }

    public boolean slim() { return this.dataTracker.get(SLIM); }
    public void setSlim(boolean slim) { this.dataTracker.set(SLIM, slim); }

    /** définit le CENTRE + rayon de la zone autorisée (quartier du spawn). */
    public void setZone(double x, double y, double z, double radius) {
        this.zoneX = x;
        this.zoneY = y;
        this.zoneZ = z;
        this.maxRadius = radius;
        this.zoneSet = true;
    }

    /** compat : fige la zone sur la position courante si aucune n'a été donnée. */
    public void anchorHere() {
        if (!zoneSet) setZone(getX(), getY(), getZ(), maxRadius);
    }

    /**
     * ORDONNE une marche vers (x,z) — clampée dans la zone autorisée. Appelé par
     * le cerveau {@code Bots} (états WANDER / GO_SPAWN / IDLE). Sort de l'AFK.
     */
    public void walkTo(double x, double z) {
        if (!zoneSet) anchorHere();
        // clamp de la cible dans le disque autorisé (marge de sécurité 2 blocs)
        double dx = x - zoneX, dz = z - zoneZ;
        double d = Math.sqrt(dx * dx + dz * dz);
        double lim = Math.max(0, maxRadius - 2);
        if (d > lim && d > 0) {
            x = zoneX + dx / d * lim;
            z = zoneZ + dz / d * lim;
        }
        this.targetX = x;
        this.targetZ = z;
        this.hasTarget = true;
        this.afk = false;
    }

    /** planté un moment (AFK) : ne marche plus, mais reste « vivant » (regard). */
    public void setAfk(boolean afk) {
        this.afk = afk;
        if (afk) this.hasTarget = false;
    }

    public boolean afk() { return afk; }
    /** true quand le bot a atteint sa cible (le cerveau peut en choisir une autre). */
    public boolean atTarget() { return !hasTarget; }

    /**
     * BUG FIX (bots en AFK permanent) : on NEUTRALISE totalement la physique de
     * déplacement vivante. {@link net.minecraft.entity.LivingEntity#travel} est
     * appelée chaque tick par {@code super.tick()} et, avec
     * {@code GENERIC_MOVEMENT_SPEED = 0}, un corps {@code noGravity} posé à la
     * surface de l'océan et la friction aquatique/aérienne, elle amortit et
     * annule en boucle la vélocité qu'on impose, en re-déplaçant l'entité depuis
     * un état périmé : résultat, le déplacement net est négligeable et le bot
     * paraît planté. En rendant {@code travel} inerte, NOTRE {@link #tick()} est
     * le seul moteur du mouvement (pas d'input vivant, pas de friction parasite).
     */
    @Override
    public void travel(Vec3d movementInput) {
        // no-op volontaire : la marche est pilotée à la main dans tick().
    }

    @Override
    public void tick() {
        super.tick();
        if (getWorld().isClient) return;
        if (!zoneSet) anchorHere();

        if (afk || !hasTarget) {
            // planté : aucune marche (on n'accumule aucune vélocité)
            setVelocity(0, 0, 0);
        } else {
            double dx = targetX - getX(), dz = targetZ - getZ();
            double dist = Math.sqrt(dx * dx + dz * dz);
            if (dist < 0.15) {
                // cible atteinte : on s'immobilise et on prévient (atTarget)
                hasTarget = false;
                setVelocity(0, 0, 0);
            } else {
                // pas constant et borné (jamais plus loin que la cible) → ~1,5 b/s.
                double step = Math.min(WALK_SPEED, dist);
                setVelocity(dx / dist * step, 0, dz / dist * step);
                // oriente corps + tête dans le sens de la marche (réalisme)
                float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
                this.setYaw(yaw);
                this.bodyYaw = yaw;
                this.headYaw = yaw;
            }
        }

        // garde-fou dur : si jamais poussé hors zone, ramène la cible vers le centre
        if (squaredDistanceToZone() > (maxRadius + 6) * (maxRadius + 6)) {
            requestTeleport(zoneX, zoneY, zoneZ);
            hasTarget = false;
            setVelocity(0, 0, 0);
        }
        // SEUL moteur du déplacement serveur : applique la vélocité imposée ce tick.
        // (travel() étant inerte, rien d'autre ne bouge/annule le bot.)
        move(MovementType.SELF, getVelocity());
    }

    private double squaredDistanceToZone() {
        double dx = getX() - zoneX, dz = getZ() - zoneZ;
        return dx * dx + dz * dz;
    }

    // ── une coquille inoffensive : rien ne les blesse, ils ne tombent pas ────
    @Override public boolean damage(DamageSource source, float amount) { return false; }
    @Override public boolean handleFallDamage(float d, float m, DamageSource s) { return false; }
    @Override protected SoundEvent getAmbientSound() { return null; }
    @Override protected SoundEvent getHurtSound(DamageSource s) { return null; }
    @Override protected SoundEvent getDeathSound() { return null; }
    @Override public boolean cannotDespawn() { return true; }
    @Override public boolean isPushable() { return false; }

    // JAMAIS persistés : les bots sont recréés au démarrage par Bots.
    @Override public boolean shouldSave() { return false; }
    @Override public void readCustomDataFromNbt(NbtCompound nbt) {}
    @Override public void writeCustomDataToNbt(NbtCompound nbt) {}
}
