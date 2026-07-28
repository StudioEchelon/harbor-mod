package gg.echelon.harbor.block;

import gg.echelon.harbor.game.Species;
import gg.echelon.harbor.screen.MachineKind;
import net.minecraft.block.BlockState;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.network.listener.ClientPlayPacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.BlockEntityUpdateS2CPacket;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * VIVIER — le « ranch qui paie ». Contient UNE espèce (1 à {@link #MAX_CREATURES}
 * individus) qui produit passivement des PLORTS.
 *
 * <p>Autonomie totale, façon {@link SeaPlanterBlockEntity}/{@link OffshoreRigBlockEntity} :
 * <ul>
 *   <li>tout vit dans le NBT (espèce, nombre, réserve de nourriture,
 *       progression de plort, horodatage) → survit au TRANSPORT du raft ;</li>
 *   <li>la production est calculée par DELTA de temps réel ({@link #accrue}),
 *       donc elle tourne HORS LIGNE (le temps écoulé est rattrapé au
 *       rechargement / à l'ouverture) — comme la plateforme offshore ;</li>
 *   <li>nourri avec la nourriture PRÉFÉRÉE de l'espèce → production ×2 ;
 *       sinon la réserve s'épuise et la cadence retombe à ×1.</li>
 * </ul>
 *
 * <p>Écran : réutilise {@link MachineBlockEntity}/{@link MachineKind#VIVIER}
 * (1 slot nourriture + 4 slots plorts en sortie). Rendu : voir le BER client,
 * qui montre 1-3 poissons NAGER sans jamais spawner d'entité.
 */
public class VivierBlockEntity extends MachineBlockEntity {

    /** plafond d'individus par vivier (perf + lisibilité du rendu). */
    public static final int MAX_CREATURES = 3;

    // ── équilibrage ─────────────────────────────────────────────────────
    /** un plort toutes les 75 s par individu, à ×1 (÷2 quand nourri). */
    private static final double PLORT_SECONDS = 75.0;
    private static final double FED_MULT = 2.0;
    /** réserve de nourriture, exprimée en SECONDES de production doublée. */
    private static final double FEED_CAP = 240.0;
    /** une portion de nourriture préférée rend 90 s de ×2. */
    private static final double FEED_PER_FOOD = 90.0;

    // ── état persistant ─────────────────────────────────────────────────
    private String species = "";   // id d'espèce ("" = vivier vide)
    private int count = 0;          // 0..MAX_CREATURES
    private double feed = 0;        // secondes de ×2 restantes
    private double plortProgress = 0; // fraction de plort en cours (0..1+)
    private long lastTs = 0;        // horodatage réel de la dernière accumulation

    public VivierBlockEntity(BlockPos pos, BlockState state) {
        super(gg.echelon.harbor.HarborRanch.VIVIER_BE, pos, state, MachineKind.VIVIER.slotCount());
    }

    @Override public MachineKind kind() { return MachineKind.VIVIER; }

    /** barre de l'écran = jauge de BONHEUR (réserve de nourriture, 0..100). */
    @Override public int progress() { return (int) Math.round(feed / FEED_CAP * 100); }
    @Override public int progressMax() { return 100; }

    // ── lecture pour le rendu / l'interaction ───────────────────────────
    public String species() { return species; }
    public int count() { return count; }
    public boolean isEmpty() { return species.isEmpty() || count <= 0; }
    public boolean isFed() { return feed > 0; }

    // ── dépôt d'une créature (bocal → vivier) ───────────────────────────
    /**
     * tente de loger une créature. {@code true} si le vivier était vide (nouvelle
     * espèce) ou déjà occupé par la MÊME espèce et pas plein. Autorité serveur :
     * l'appelant ne consomme le bocal QUE sur un retour {@code true}.
     */
    public boolean tryDeposit(String speciesId) {
        Species sp = Species.byId(speciesId);
        if (sp == null) return false;
        if (isEmpty()) {
            species = speciesId;
            count = 1;
            feed = 0;
            plortProgress = 0;
            lastTs = System.currentTimeMillis();
            sync();
            return true;
        }
        if (species.equals(speciesId) && count < MAX_CREATURES) {
            accrue();       // fige la prod au tarif de l'ancien effectif avant d'agrandir
            count++;
            sync();
            return true;
        }
        return false;
    }

    // ── production hors-ligne (delta de temps réel) ─────────────────────
    /** accumule la production + épuise la réserve depuis {@link #lastTs}. */
    private void accrue() {
        long now = System.currentTimeMillis();
        if (lastTs == 0) { lastTs = now; return; }
        if (now <= lastTs || isEmpty()) { lastTs = now; return; }
        double dt = (now - lastTs) / 1000.0;   // secondes écoulées (hors ligne inclus)
        lastTs = now;

        // la réserve de nourriture s'épuise ; tant qu'elle > 0 → ×2
        double fedSecs = Math.min(dt, feed);
        double unfedSecs = dt - fedSecs;
        feed -= fedSecs;

        double gained = (fedSecs * FED_MULT + unfedSecs) * count / PLORT_SECONDS;
        plortProgress += gained;

        // ÉCHAPPATOIRE : une espèce absente du registre (id renommé/retiré entre
        // deux versions) faisait un NPE à CHAQUE tick sur un vivier chargé, ce
        // qui tuait le ticker du bloc. On repasse le vivier à vide, proprement.
        Species sp = Species.byId(species);
        if (sp == null) { species = ""; count = 0; plortProgress = 0; markDirty(); return; }

        // dépose les plorts entiers, borné par la place en sortie
        Item plortItem = sp.plort();
        int whole = (int) Math.floor(plortProgress);
        for (int i = 0; i < whole; i++) {
            ItemStack rest = insertOutput(new ItemStack(plortItem));
            if (!rest.isEmpty()) {           // plus de place : on plafonne, rien n'est perdu ailleurs
                plortProgress = 0.999;
                return;
            }
            plortProgress -= 1;
        }
    }

    // ── tick serveur (gaté par VivierBlock, %20) ────────────────────────
    public static void tick(World world, BlockPos pos, BlockState state, VivierBlockEntity be) {
        if (world.isClient) return;
        if (world.getTime() % 20 != 0) return;   // 1×/s : la prod est en temps réel (delta), pas besoin de plus
        ServerWorld sw = (ServerWorld) world;
        if (be.isEmpty()) { be.lastTs = System.currentTimeMillis(); return; }

        int before = be.outputFilled();
        be.accrue();

        // nourrissage : si la nourriture PRÉFÉRÉE est en entrée et la réserve
        // a de la place, on avale une portion et on remonte le bonheur.
        if (be.feed <= FEED_CAP - FEED_PER_FOOD) {
            Species sp = Species.byId(be.species);
            ItemStack in = be.getStack(0);
            if (sp != null && !in.isEmpty() && in.getItem() == sp.preferredFood()) {
                in.decrement(1);
                be.feed = Math.min(FEED_CAP, be.feed + FEED_PER_FOOD);
                be.markDirty();
                sw.spawnParticles(ParticleTypes.HAPPY_VILLAGER,
                        pos.getX() + 0.5, pos.getY() + 0.8, pos.getZ() + 0.5, 3, 0.25, 0.15, 0.25, 0.01);
            }
        }

        // petites bulles d'ambiance tant que ça produit
        if (world.getTime() % 40 == 0 && sw.random.nextFloat() < 0.6f) {
            sw.spawnParticles(ParticleTypes.BUBBLE,
                    pos.getX() + 0.5, pos.getY() + 0.55, pos.getZ() + 0.5, 4, 0.28, 0.1, 0.28, 0.0);
        }

        // sync réseau UNIQUEMENT quand une prise change (BER = espèce+nombre ;
        // les plorts, eux, sont synchronisés par l'écran quand il est ouvert).
        if (be.outputFilled() != before) be.markDirty();
    }

    /** re-synchronise l'affichage (espèce/nombre) aux clients qui regardent. */
    public void sync() {
        markDirty();
        if (world != null) world.updateListeners(pos, getCachedState(), getCachedState(), 3);
    }

    /** appelé à l'ouverture de l'écran : on rattrape la prod « à l'ouverture ». */
    public void onOpenAccrue() { accrue(); markDirty(); }

    @Override
    protected void writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.writeNbt(nbt, registries);   // écrit l'inventaire (nourriture + plorts)
        nbt.putString("Species", species);
        nbt.putInt("Count", count);
        nbt.putDouble("Feed", feed);
        nbt.putDouble("PlortProgress", plortProgress);
        nbt.putLong("LastTs", lastTs);
    }

    @Override
    protected void readNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.readNbt(nbt, registries);
        species = nbt.getString("Species");
        count = Math.max(0, Math.min(MAX_CREATURES, nbt.getInt("Count")));
        feed = nbt.getDouble("Feed");
        plortProgress = nbt.getDouble("PlortProgress");
        lastTs = nbt.getLong("LastTs");   // 0 si absent → réamorcé au 1er accrue()
    }

    @Override
    public Packet<ClientPlayPacketListener> toUpdatePacket() { return BlockEntityUpdateS2CPacket.create(this); }

    @Override
    public NbtCompound toInitialChunkDataNbt(RegistryWrapper.WrapperLookup lookup) { return createNbt(lookup); }
}
