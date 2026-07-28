package gg.echelon.harbor.game;

import com.mojang.serialization.Codec;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.network.StackSizePayload;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.networking.v1.EntityTrackingEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.List;

/**
 * STACKMOBS — empilement de mobs pour la perf. Au lieu de N entités identiques,
 * UNE entité qui porte un compteur {@code stackSize}. Ne concerne QUE les mobs
 * issus des spawners custom (marqués par l'attachment {@link #STACK}) : les mobs
 * naturels / œufs / spawn vanilla ne sont jamais touchés.
 *
 * <h3>Stockage</h3>
 * Un {@link AttachmentType}{@code <Integer>} persistant (sérialisé en NBT de
 * l'entité par l'API Fabric). Sa seule présence = « issu d'un spawner custom ».
 *
 * <h3>Fusion (événementielle, zéro scan par tick)</h3>
 * {@link #spawnOrMerge} est appelé par le spawner : s'il existe déjà un mob du
 * même type, stické, dans le rayon, on incrémente son compteur (sous le cap) au
 * lieu de faire apparaître une nouvelle entité.
 *
 * <h3>Mort / drops / XP</h3>
 * À la mort d'un mob stické de taille N&gt;1, la mort vanilla suit son cours
 * (donc drops + XP crédités NORMALEMENT pour ce kill), puis un remplaçant du
 * même type réapparaît avec {@code stackSize = N-1}, pleine vie. Le joueur doit
 * donc tuer N fois pour vider la pile, et chaque kill rapporte un lot complet.
 * Simple, lisible, et chaque lot de butin/XP est crédité par kill (jamais d'un bloc).
 */
public final class StackMobs {

    /** compteur de pile, persistant en NBT ; présence = « issu d'un spawner custom ». */
    public static final AttachmentType<Integer> STACK = AttachmentRegistry.createPersistent(
            Identifier.of(Harbor.MOD_ID, "stack_size"), Codec.INT);

    /** cap dur de sécurité (un spawner peut imposer plus bas). */
    public static final int HARD_CAP = 2000;

    private StackMobs() {}

    public static void init() {
        PayloadTypeRegistry.playS2C().register(StackSizePayload.ID, StackSizePayload.CODEC);

        // à la mort : laisse le kill vanilla (drops+XP), puis fait renaître la pile -1
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (!(entity.getWorld() instanceof ServerWorld world)) return;
            Integer n = entity.getAttached(STACK);
            if (n == null || n <= 1) return;                 // pas stické, ou dernier de la pile
            respawnRemainder(world, entity, n - 1);
        });

        // un joueur qui commence à voir une entité stickée reçoit son compteur
        EntityTrackingEvents.START_TRACKING.register((entity, player) -> {
            if (entity instanceof LivingEntity) {
                Integer n = entity.getAttached(STACK);
                if (n != null && n > 1) {
                    ServerPlayNetworking.send(player, new StackSizePayload(entity.getId(), n));
                }
            }
        });
    }

    // ── API ──────────────────────────────────────────────────────────────

    /** marque une entité comme issue d'un spawner custom + fixe sa pile, puis synchronise. */
    public static void setStack(LivingEntity e, int n) {
        int v = Math.max(1, Math.min(HARD_CAP, n));
        e.setAttached(STACK, v);
        sync(e, v > 1 ? v : 0);
    }

    /** compteur logique (1 si stické non empilé, 0 si non stické). */
    public static int stackOf(Entity e) {
        Integer n = e.getAttached(STACK);
        return n == null ? 0 : n;
    }

    public static boolean isStacked(Entity e) {
        return e.getAttached(STACK) != null;
    }

    /**
     * Alimente le système depuis un spawner : fusionne si possible, sinon fait
     * apparaître un nouveau mob stické (stackSize=1). Événementiel — aucun scan
     * par tick n'est fait ici en dehors de la requête de boîte ponctuelle.
     *
     * @param maintain nombre d'entités-piles distinctes à entretenir dans le rayon
     * @return true si un mob a été (fait) apparaître, false si seule une fusion a eu lieu
     */
    public static boolean spawnOrMerge(ServerWorld world, EntityType<?> type,
                                       Vec3d pos, double radius, int cap, int maintain) {
        int safeCap = Math.max(1, Math.min(HARD_CAP, cap));
        Box box = Box.of(pos, radius * 2, radius * 2, radius * 2);
        // mobs déjà stickés du même type dans le rayon
        List<Entity> nearby = world.getEntitiesByClass(Entity.class, box,
                e -> e.getType() == type && isStacked(e) && e.isAlive());

        // pas encore assez de piles distinctes → on en démarre une nouvelle
        if (nearby.size() < Math.max(1, maintain)) {
            Entity created = type.create(world);
            if (!(created instanceof MobEntity mob)) {       // seuls les vrais mobs sont stickés
                if (created != null) created.discard();
                return false;
            }
            mob.refreshPositionAndAngles(pos.x, pos.y, pos.z, world.random.nextFloat() * 360f, 0f);
            mob.initialize(world, world.getLocalDifficulty(mob.getBlockPos()),
                    SpawnReason.SPAWNER, null);
            mob.setPersistent();                 // ne despawn pas tout seul
            if (world.spawnEntity(mob)) {
                setStack(mob, 1);
                return true;
            }
            return false;
        }

        // sinon : incrémente la plus petite pile encore sous le cap
        Entity best = null;
        int bestN = Integer.MAX_VALUE;
        for (Entity e : nearby) {
            int n = stackOf(e);
            if (n < safeCap && n < bestN) { best = e; bestN = n; }
        }
        if (best instanceof LivingEntity le) {
            setStack(le, bestN + 1);
        }
        return false;
    }

    /**
     * FUSION DE ZONE — le moteur de la BANNIÈRE DE STACK
     * ({@link gg.echelon.harbor.block.StackBannerBlockEntity}).
     *
     * <p>Différence essentielle avec {@link #spawnOrMerge} : celui-ci ne fait
     * apparaître personne et ne travaille pas que sur des mobs déjà stickés — il
     * prend les mobs <b>déjà présents</b> (quelle que soit leur origine :
     * spawn naturel, œuf, vague d'événement) et les rassemble par type en une
     * seule entité porteuse d'un compteur. C'est ce qui permet à une bannière
     * posée de nettoyer un attroupement, là où le spawner ne sait qu'empiler
     * ce qu'il a lui-même produit.</p>
     *
     * <h3>Ce qui est épargné</h3>
     * Tout ce dont la disparition serait une perte pour le joueur ou un bug :
     * mobs NOMMÉS (plaquette d'inscription incluse), mobs apprivoisés/montés,
     * mobs qui portent un passager, et tout ce qui n'est pas un {@link MobEntity}
     * (joueurs, objets, barques, entités custom non-mob).
     *
     * @param radius rayon de la zone, en blocs
     * @param cap    taille maximale d'une pile
     * @return nombre d'entités RETIRÉES du monde par la fusion
     */
    public static int mergeArea(ServerWorld world, Vec3d pos, double radius, int cap) {
        int safeCap = Math.max(1, Math.min(HARD_CAP, cap));
        Box box = Box.of(pos, radius * 2, radius * 2, radius * 2);

        List<MobEntity> candidates = world.getEntitiesByClass(MobEntity.class, box,
                StackMobs::stackable);
        if (candidates.size() < 2) return 0;

        // regroupement par type — LinkedHashMap : ordre stable = résultat déterministe
        java.util.Map<EntityType<?>, List<MobEntity>> byType = new java.util.LinkedHashMap<>();
        for (MobEntity m : candidates) {
            byType.computeIfAbsent(m.getType(), k -> new java.util.ArrayList<>()).add(m);
        }

        int removed = 0;
        for (List<MobEntity> group : byType.values()) {
            if (group.size() < 2) continue;

            // le porteur = la plus grosse pile déjà constituée (sinon le premier venu),
            // pour éviter de casser une pile existante en la fusionnant dans un solo.
            MobEntity holder = group.get(0);
            for (MobEntity m : group) if (stackOf(m) > stackOf(holder)) holder = m;

            int total = Math.max(1, stackOf(holder));
            for (MobEntity m : group) {
                if (m == holder) continue;
                if (total >= safeCap) break;                  // pile pleine : on laisse le reste vivre
                total += Math.max(1, stackOf(m));
                m.discard();                                  // absorbé, pas tué : aucun drop, aucun XP
                removed++;
            }
            if (removed > 0 || total > stackOf(holder)) {
                holder.setPersistent();                       // une pile ne doit pas despawn
                setStack(holder, Math.min(safeCap, total));
            }
        }
        return removed;
    }

    /** un mob que la bannière a le droit d'absorber. */
    private static boolean stackable(MobEntity m) {
        if (!m.isAlive() || m.isRemoved()) return false;
        if (m.hasCustomName()) return false;             // nommé = voulu tel quel par le joueur
        if (m.hasPassengers() || m.hasVehicle()) return false;
        if (m instanceof net.minecraft.entity.passive.TameableEntity t && t.isTamed()) return false;
        return true;
    }

    // ── interne ─────────────────────────────────────────────────────────

    private static void respawnRemainder(ServerWorld world, LivingEntity dead, int remainder) {
        EntityType<?> type = dead.getType();
        Entity e = type.create(world);
        if (!(e instanceof MobEntity mob)) return;
        mob.refreshPositionAndAngles(dead.getX(), dead.getY(), dead.getZ(), dead.getYaw(), dead.getPitch());
        mob.initialize(world, world.getLocalDifficulty(mob.getBlockPos()), SpawnReason.SPAWNER, null);
        mob.setPersistent();
        mob.setHealth(mob.getMaxHealth());
        if (world.spawnEntity(mob)) {
            setStack(mob, remainder);
        }
    }

    private static void sync(LivingEntity e, int shown) {
        if (!(e.getWorld() instanceof ServerWorld)) return;
        StackSizePayload payload = new StackSizePayload(e.getId(), shown);
        for (var pl : PlayerLookup.tracking(e)) {
            ServerPlayNetworking.send(pl, payload);
        }
    }
}
