package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborCrane;
import gg.echelon.harbor.entity.DriftEntity;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.inventory.Inventories;
import net.minecraft.inventory.SidedInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.network.listener.ClientPlayPacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.BlockEntityUpdateS2CPacket;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.ItemScatterer;
import net.minecraft.util.collection.DefaultedList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;

import java.util.List;

/**
 * Cœur de la GRUE DE RÉCUPÉRATION — collecte PASSIVE de débris flottants.
 *
 * <h2>Zone de récupération</h2>
 * Un CYLINDRE : rayon HORIZONTAL {@link #RADIUS} autour de l'axe du bloc,
 * hauteur ±{@link #VERTICAL_REACH}. Le rayon est horizontal exprès — le radeau
 * est posé 2 blocs au-dessus de l'eau ({@code Rafts.createAndSend}, deckY =
 * surface + 2) et le BER dessine 4 blocs de mât : mesurer en 3D depuis le bloc
 * amputait la portée réelle près du bord de zone. C'est EXACTEMENT ce cylindre
 * que le {@code CraneRenderer} dessine au sol (anneau lumineux).
 *
 * <h2>Carburant = boost, jamais interrupteur</h2>
 * Une grue posée FONCTIONNE tout de suite, en veilleuse : cycle lent
 * ({@link #IDLE_MIN_TICKS}–{@link #IDLE_MAX_TICKS}), animation lente, aucun
 * bonus. Alimentée, elle passe à {@link #FED_MIN_TICKS}–{@link #FED_MAX_TICKS}
 * et gagne un second tirage de butin une fois sur trois. Même philosophie que
 * le phare ({@code LighthouseBlockEntity.tickServer}) : une machine muette à la
 * pose se lit comme un bloc cassé.
 *
 * <h2>Filtre des variantes</h2>
 * On délègue à {@link DriftEntity#isMachineSafe(int)} — l'ANCIEN filtre codé en
 * dur ({@code variant != 6 && variant != 9}) avait divergé de
 * {@link DriftEntity#MACHINE_EXCLUDED} : la grue ciblait donc luckyblocks (11)
 * et mimics (12), dont {@link DriftEntity#loot} rend une liste VIDE. Elle jouait
 * le cycle complet, brûlait une charge, supprimait le débris… et n'insérait
 * RIEN. C'était le « elle bouge mais ne récupère rien » constaté en jeu.
 *
 * Tick gaté 1×/s sur une horloge LOCALE (comme le phare) : gros travail
 * uniquement à l'échéance, et les grues se désynchronisent entre elles.
 */
public class CraneBlockEntity extends BlockEntity implements SidedInventory,
        net.fabricmc.fabric.api.screenhandler.v1.ExtendedScreenHandlerFactory<
                gg.echelon.harbor.screen.MachineKind> {

    public static final int SLOTS = 9;
    public static final int FUEL_CAP = 64;

    /** rayon HORIZONTAL de la zone de récupération (blocs) — l'anneau du BER. */
    public static final int RADIUS = 16;
    /** demi-hauteur de la zone (blocs) : large exprès, le pont est au-dessus de l'eau. */
    public static final int VERTICAL_REACH = 24;

    /** cycle ALIMENTÉ : 10–15 s. */
    public static final int FED_MIN_TICKS = 200, FED_MAX_TICKS = 300;
    /** cycle en VEILLEUSE (0 carburant) : 35–45 s. */
    public static final int IDLE_MIN_TICKS = 700, IDLE_MAX_TICKS = 900;
    /** premier cycle après la pose : 5 s — la grue doit VISIBLEMENT démarrer. */
    public static final int FIRST_TICKS = 100;
    /** durée d'animation : 4 s alimentée, 6 s en veilleuse. */
    public static final int ANIM_FED = 80, ANIM_IDLE = 120;
    /**
     * bornes de l'animation, en fraction du cycle — PARTAGÉES serveur/client pour
     * que le geste et la prise ne puissent pas diverger : 0→{@code TURN} le bras
     * pivote vers la cible, {@code TURN}→{@code TOUCH} le crochet sort et descend
     * jusqu'à elle, {@code TOUCH}→1 il remonte avec sa prise. Le débris disparaît
     * exactement à {@code TOUCH}, là où le crochet le touche.
     */
    public static final float TURN = 0.3f, TOUCH = 0.6f;
    /** garde-fou : au-delà, une animation est considérée comme perdue. */
    private static final int ANIM_MAX = 400;

    private final DefaultedList<ItemStack> items = DefaultedList.ofSize(SLOTS, ItemStack.EMPTY);
    private int fuel;
    private int timer = FIRST_TICKS;

    /**
     * horloge LOCALE (incrémentée à chaque tick du ticker, non persistée).
     * Sert de gate 1×/s ET de compteur d'animation : contrairement à
     * {@code world.getTime()} elle ne peut pas reculer, donc la grue ne peut
     * plus se figer en phase d'animation (l'ancien code comparait à l'heure du
     * monde, un {@code elapsed} négatif bloquait la machine à vie).
     */
    private int clock;

    // ── état d'animation, SYNCHRONISÉ au client (le BER interpole) ─────
    private float yaw;             // orientation de repos du bras
    private float targetYaw;       // orientation visée pendant l'anim
    private long animStart = -1;   // heure monde du début d'anim, -1 = repos
    private int animLen;
    private double targetX, targetY, targetZ;
    /** id réseau du débris visé — persisté, sinon un rechargement de chunk perd la prise. */
    private int targetId = -1;

    // ── état lisible par le client (couleur de l'anneau + panneau d'état) ──
    private boolean full;
    private int seen;              // débris repérés au dernier scan
    /**
     * anneau de zone affiché ou non — réglage PAR GRUE, piloté par le bouton de
     * l'écran. Éteint par défaut (une nappe permanente sous les pieds est pénible
     * quand on en a plusieurs) ; l'absence de la clé NBT vaut donc OFF, et les
     * grues déjà posées démarrent éteintes.
     */
    private boolean zoneShown;

    public CraneBlockEntity(BlockPos pos, BlockState state) {
        super(HarborCrane.CRANE_BE, pos, state);
    }

    // ── accès client (BER) ────────────────────────────────────────────
    public float restYaw()     { return yaw; }
    public float animYaw()     { return targetYaw; }
    public long animStart()    { return animStart; }
    public int animLen()       { return animLen; }
    public double targetX()    { return targetX; }
    public double targetY()    { return targetY; }
    public double targetZ()    { return targetZ; }

    public int fuel()          { return fuel; }
    /** vrai quand les 9 slots sont saturés (anneau rouge + message). */
    public boolean isFull()    { return full; }
    /** débris repérés dans la zone au dernier scan (anneau plus vif). */
    public int seen()          { return seen; }
    /** secondes avant la prochaine tentative (affichage). */
    public int etaSeconds()    { return Math.max(0, timer) / 20; }
    /** l'anneau de zone doit-il être dessiné par le BER ? */
    public boolean zoneShown() { return zoneShown; }
    /** id du débris visé, résolu côté client pour viser sa position RÉELLE. */
    public int targetId()      { return targetId; }
    /** vrai entre la prise et le retour : le BER dessine une caisse au crochet. */
    public boolean carrying()  { return animStart >= 0 && phase() >= TOUCH; }

    /** avancement de l'animation en cours, 0..1 (0 si aucune animation). */
    private float phase() {
        if (animStart < 0 || animLen <= 0 || world == null) return 0f;
        return net.minecraft.util.math.MathHelper.clamp(
                (world.getTime() - animStart) / (float) animLen, 0f, 1f);
    }

    /**
     * bascule l'affichage de l'anneau. Appelé UNIQUEMENT depuis le bouton de
     * l'écran, côté serveur — le client ne fait qu'afficher ce qu'on lui synchronise.
     */
    public void toggleZone() {
        zoneShown = !zoneShown;
        sync();
    }

    // ── cache CLIENT de la hauteur d'eau sous la grue (BER, voir CraneRenderer) ──
    public int clientSurfaceDy = Integer.MIN_VALUE;
    public long clientSurfaceAt;
    public long clientRingTick = Long.MIN_VALUE;

    /** ajoute des charges de fuel, renvoie le nombre réellement accepté. */
    public int addFuel(int charges) {
        int accepted = Math.min(charges, FUEL_CAP - fuel);
        if (accepted > 0) {
            fuel += accepted;
            // nourrir une grue en veilleuse doit se VOIR : on rabat l'attente
            // sur le cycle alimenté au lieu de laisser filer les 35-45 s en cours.
            timer = Math.min(timer, FED_MAX_TICKS);
            sync();
        }
        return accepted;
    }

    // ── ZONE DE RÉCUPÉRATION (cylindre) ───────────────────────────────

    /** boîte englobante du cylindre de scan. */
    private Box zoneBox() {
        return new Box(pos).expand(RADIUS, VERTICAL_REACH, RADIUS);
    }

    /** vrai si ce débris est dans la zone ET récupérable par un automate. */
    private boolean inZone(DriftEntity d) {
        if (!d.isAlive() || !DriftEntity.isMachineSafe(d.variant())) return false;
        double dx = d.getX() - (pos.getX() + 0.5);
        double dz = d.getZ() - (pos.getZ() + 0.5);
        return dx * dx + dz * dz <= (double) RADIUS * RADIUS;
    }

    /** liste des débris récupérables actuellement dans la zone (serveur). */
    public List<DriftEntity> driftsInZone(ServerWorld world) {
        return world.getEntitiesByClass(DriftEntity.class, zoneBox(), this::inZone);
    }

    /** le plus proche horizontalement dans la liste donnée, ou null. */
    private DriftEntity nearest(List<DriftEntity> zone) {
        DriftEntity best = null;
        double bestSq = Double.MAX_VALUE;
        for (DriftEntity d : zone) {
            double dx = d.getX() - (pos.getX() + 0.5);
            double dz = d.getZ() - (pos.getZ() + 0.5);
            double sq = dx * dx + dz * dz;
            if (sq < bestSq) { bestSq = sq; best = d; }
        }
        return best;
    }

    // ── TICK SERVEUR ──────────────────────────────────────────────────

    void tickServer() {
        ServerWorld world = (ServerWorld) getWorld();
        if (world == null) return;
        clock++;
        if (clock % 20 != 0) return;                          // gate 1×/s

        // ── animation en cours ────────────────────────────────────────
        if (animStart >= 0) {
            long elapsed = world.getTime() - animStart;
            // GARDE-FOU : heure du monde reculée (restauration de sauvegarde,
            // changement de dimension hôte…) ou animation orpheline → on
            // débloque au lieu de rester figé pour toujours.
            if (elapsed < 0 || elapsed > ANIM_MAX) {
                animStart = -1;
                targetId = -1;
                timer = 40;
                sync();
                return;
            }
            if (elapsed >= animLen) {
                finishGrab(world);
            } else if (elapsed >= animLen / 2) {
                // le crochet est dans l'eau : remous discrets sur la cible
                world.spawnParticles(ParticleTypes.SPLASH,
                        targetX, targetY + 0.2, targetZ, 5, 0.3, 0.1, 0.3, 0.03);
                world.playSound(null, pos, SoundEvents.BLOCK_CHAIN_STEP,
                        SoundCategory.BLOCKS, 0.5f, 0.7f);
            }
            return;
        }

        timer -= 20;
        if (timer > 0) return;

        boolean fed = fuel > 0;
        timer = fed ? FED_MIN_TICKS + world.random.nextInt(FED_MAX_TICKS - FED_MIN_TICKS + 1)
                    : IDLE_MIN_TICKS + world.random.nextInt(IDLE_MAX_TICKS - IDLE_MIN_TICKS + 1);

        // ── scan de la zone (toujours fait, MÊME sans carburant) ───────
        List<DriftEntity> zone = driftsInZone(world);
        int before = seen;
        seen = Math.min(99, zone.size());

        boolean wasFull = full;
        full = computeFull();
        if (full != wasFull || seen != before) sync(); else markDirty();

        if (full) {
            // saturée : elle bouillonne sur place pour que ça se VOIE
            world.spawnParticles(ParticleTypes.SMOKE,
                    pos.getX() + 0.5, pos.getY() + 1.3, pos.getZ() + 0.5, 4, 0.2, 0.1, 0.2, 0.01);
            return;
        }
        if (zone.isEmpty()) return;

        DriftEntity best = nearest(zone);
        if (best == null) return;

        // bornes de l'anim : cap du bras + fenêtre temporelle + cible
        double dx = best.getX() - (pos.getX() + 0.5);
        double dz = best.getZ() - (pos.getZ() + 0.5);
        targetYaw = (float) Math.toDegrees(MathHelper.atan2(dx, dz));
        targetX = best.getX(); targetY = best.getY(); targetZ = best.getZ();
        targetId = best.getId();
        animStart = world.getTime();
        animLen = fed ? ANIM_FED : ANIM_IDLE;
        sync();
        world.playSound(null, pos, SoundEvents.BLOCK_CHAIN_PLACE,
                SoundCategory.BLOCKS, 0.8f, fed ? 0.8f : 0.6f);   // la poulie se met en route
    }

    /** fin d'animation : si le débris est toujours là, il est consommé. */
    private void finishGrab(ServerWorld world) {
        yaw = targetYaw;                 // le bras reste orienté vers sa dernière prise
        animStart = -1;
        int id = targetId;
        targetId = -1;

        DriftEntity d = null;
        Entity e = id >= 0 ? world.getEntityById(id) : null;
        if (e instanceof DriftEntity hit && inZoneWithMargin(hit)) {
            d = hit;
        } else {
            // FILET DE SÉCURITÉ : l'id d'entité peut avoir été perdu (rechargement
            // de chunk pendant les 4 s de descente). On repêche par la POSITION :
            // le crochet est bien descendu quelque part, il ne revient pas vide
            // pour une raison purement technique.
            Box near = new Box(targetX, targetY, targetZ, targetX, targetY, targetZ).expand(4.0);
            for (DriftEntity c : world.getEntitiesByClass(DriftEntity.class, near, this::inZoneMargin)) {
                d = c; break;
            }
        }

        if (d != null) {
            boolean fed = fuel > 0;
            List<ItemStack> loot = rollLoot(world, d.variant(), fed);
            if (!loot.isEmpty()) {
                for (ItemStack s : loot) insertOrDrop(world, s);
                if (fed) fuel--;
                full = computeFull();
                world.spawnParticles(ParticleTypes.SPLASH,
                        d.getX(), d.getY() + 0.3, d.getZ(), 12, 0.4, 0.2, 0.4, 0.08);
                world.playSound(null, pos, SoundEvents.ENTITY_ITEM_PICKUP,
                        SoundCategory.BLOCKS, 0.8f, 0.8f);
                world.playSound(null, pos, SoundEvents.BLOCK_CHAIN_BREAK,
                        SoundCategory.BLOCKS, 0.7f, 0.9f);
                d.discard();
                sync();
                return;
            }
        }
        // le débris a coulé / a été ramassé pendant la descente : la grue ne
        // consomme rien et retente vite au lieu de perdre un cycle entier.
        timer = Math.min(timer, 60);
        sync();
    }

    /** tolérance de fin d'anim : le débris a pu dériver un peu hors du cylindre. */
    private boolean inZoneWithMargin(DriftEntity d) {
        if (!d.isAlive() || !DriftEntity.isMachineSafe(d.variant())) return false;
        double dx = d.getX() - (pos.getX() + 0.5);
        double dz = d.getZ() - (pos.getZ() + 0.5);
        return dx * dx + dz * dz <= (double) (RADIUS + 6) * (RADIUS + 6);
    }

    /** version « référence de méthode » pour le repêchage par position. */
    private boolean inZoneMargin(DriftEntity d) { return inZoneWithMargin(d); }

    /**
     * Tire le butin du débris. Plusieurs tables (bouteille à la mer p.ex.) sont
     * 100 % probabilistes et peuvent rendre une liste VIDE : on relance, sinon
     * la grue « récupère » un débris et ne donne rien. Alimentée, elle a 35 % de
     * chances d'un second tirage — c'est le vrai bonus du carburant.
     */
    private static List<ItemStack> rollLoot(ServerWorld world, int variant, boolean fed) {
        List<ItemStack> loot = DriftEntity.loot(variant, world.random);
        for (int t = 0; t < 5 && loot.isEmpty(); t++) {
            loot = DriftEntity.loot(variant, world.random);
        }
        if (fed && !loot.isEmpty() && world.random.nextFloat() < 0.35f) {
            loot.addAll(DriftEntity.loot(variant, world.random));
        }
        return loot;
    }

    /** fusionne dans les 9 slots ; le surplus tombe au pied de la grue. */
    private void insertOrDrop(ServerWorld world, ItemStack stack) {
        for (int i = 0; i < SLOTS && !stack.isEmpty(); i++) {
            ItemStack cur = items.get(i);
            if (cur.isEmpty()) {
                items.set(i, stack.copy());
                stack.setCount(0);
            } else if (ItemStack.areItemsAndComponentsEqual(cur, stack)) {
                int move = Math.min(cur.getMaxCount() - cur.getCount(), stack.getCount());
                cur.increment(move);
                stack.decrement(move);
            }
        }
        markDirty();
        if (!stack.isEmpty()) {
            ItemScatterer.spawn(world, pos.getX() + 0.5, pos.getY() + 1.1, pos.getZ() + 0.5, stack);
        }
    }

    private boolean computeFull() {
        for (ItemStack s : items) if (s.isEmpty() || s.getCount() < s.getMaxCount()) return false;
        return true;
    }

    private void sync() {
        markDirty();
        if (world != null && !world.isClient) {
            world.updateListeners(pos, getCachedState(), getCachedState(), 3);
        }
    }

    // ── SidedInventory : extraction hopper PAR LE BAS uniquement ──────
    @Override public int[] getAvailableSlots(Direction side) {
        if (side != Direction.DOWN) return new int[0];
        int[] all = new int[SLOTS];
        for (int i = 0; i < SLOTS; i++) all[i] = i;
        return all;
    }
    @Override public boolean canInsert(int slot, ItemStack stack, Direction dir) { return false; }
    @Override public boolean canExtract(int slot, ItemStack stack, Direction dir) {
        return dir == Direction.DOWN;
    }

    @Override public int size() { return SLOTS; }
    @Override public boolean isEmpty() {
        for (ItemStack s : items) if (!s.isEmpty()) return false;
        return true;
    }
    @Override public ItemStack getStack(int slot) { return items.get(slot); }
    @Override public ItemStack removeStack(int slot, int amount) {
        ItemStack r = Inventories.splitStack(items, slot, amount);
        // vider un slot LIBÈRE la grue : on repousse l'état au client tout de
        // suite (l'anneau repasse de rouge à cyan) au lieu d'attendre le cycle.
        if (!r.isEmpty()) { boolean was = full; full = false; if (was) sync(); else markDirty(); }
        return r;
    }
    @Override public ItemStack removeStack(int slot) {
        boolean was = full;
        full = false;
        ItemStack r = Inventories.removeStack(items, slot);
        if (was) sync();
        return r;
    }
    @Override public void setStack(int slot, ItemStack stack) {
        items.set(slot, stack);
        full = computeFull();
        markDirty();
    }
    @Override public boolean canPlayerUse(PlayerEntity player) {
        return world != null && world.getBlockEntity(pos) == this
                && player.squaredDistanceTo(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) <= 64;
    }
    @Override public void clear() { items.clear(); full = false; }

    // ── persistance + synchro client ──────────────────────────────────
    @Override
    protected void writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.writeNbt(nbt, registries);
        Inventories.writeNbt(nbt, items, registries);
        nbt.putInt("Fuel", fuel);
        nbt.putInt("Timer", timer);
        nbt.putFloat("Yaw", yaw);
        nbt.putFloat("TargetYaw", targetYaw);
        nbt.putLong("AnimStart", animStart);
        nbt.putInt("AnimLen", animLen);
        nbt.putInt("TargetId", targetId);
        nbt.putDouble("Tx", targetX);
        nbt.putDouble("Ty", targetY);
        nbt.putDouble("Tz", targetZ);
        nbt.putBoolean("Full", full);
        nbt.putInt("Seen", seen);
        nbt.putBoolean("Zone", zoneShown);
    }

    @Override
    protected void readNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.readNbt(nbt, registries);
        items.clear();
        Inventories.readNbt(nbt, items, registries);
        fuel = Math.max(0, Math.min(FUEL_CAP, nbt.getInt("Fuel")));
        if (nbt.contains("Timer")) {
            timer = Math.max(20, Math.min(IDLE_MAX_TICKS, nbt.getInt("Timer")));
        }
        yaw = nbt.getFloat("Yaw");
        targetYaw = nbt.getFloat("TargetYaw");
        animStart = nbt.contains("AnimStart") ? nbt.getLong("AnimStart") : -1;
        animLen = nbt.getInt("AnimLen");
        targetId = nbt.contains("TargetId") ? nbt.getInt("TargetId") : -1;
        targetX = nbt.getDouble("Tx");
        targetY = nbt.getDouble("Ty");
        targetZ = nbt.getDouble("Tz");
        full = nbt.getBoolean("Full");
        seen = nbt.getInt("Seen");
        zoneShown = nbt.getBoolean("Zone");   // clé absente = false = anneau éteint
    }

    // ── ÉCRAN DE MACHINE (DA métal) ───────────────────────────────────
    // La grue est une MachineKind.CRANE : elle DOIT ouvrir HarborMachineScreen
    // (grille de butin + jauge de carburant + bouton Zone), pas un coffre
    // vanilla. Ordre des propriétés imposé par HarborMachineScreenHandler :
    // {progress, max, fuel, fuelMax, zone, seen, eta, full}.
    private final net.minecraft.screen.PropertyDelegate props =
            new net.minecraft.screen.PropertyDelegate() {
                @Override public int get(int index) {
                    return switch (index) {
                        case 0 -> 0;
                        case 1 -> 1;
                        case 2 -> fuel;
                        case 3 -> FUEL_CAP;
                        case 4 -> zoneShown ? 1 : 0;
                        case 5 -> seen;
                        case 6 -> etaSeconds();
                        default -> full ? 1 : 0;
                    };
                }
                @Override public void set(int index, int value) { }
                @Override public int size() { return gg.echelon.harbor.screen.MachineKind.CRANE.propCount(); }
            };

    @Override
    public net.minecraft.text.Text getDisplayName() {
        return net.minecraft.text.Text.translatable(
                gg.echelon.harbor.screen.MachineKind.CRANE.titleKey());
    }

    @Override
    public gg.echelon.harbor.screen.MachineKind getScreenOpeningData(
            net.minecraft.server.network.ServerPlayerEntity player) {
        return gg.echelon.harbor.screen.MachineKind.CRANE;
    }

    @Override
    public net.minecraft.screen.ScreenHandler createMenu(int syncId,
                                                         net.minecraft.entity.player.PlayerInventory inv,
                                                         PlayerEntity player) {
        return new gg.echelon.harbor.screen.HarborMachineScreenHandler(
                syncId, inv, this, gg.echelon.harbor.screen.MachineKind.CRANE, props);
    }

    @Override
    public Packet<ClientPlayPacketListener> toUpdatePacket() {
        return BlockEntityUpdateS2CPacket.create(this);
    }

    @Override
    public NbtCompound toInitialChunkDataNbt(RegistryWrapper.WrapperLookup registries) {
        return createNbt(registries);
    }
}
