package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.game.StackMobs;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.entity.EntityType;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

/**
 * Cœur du SPAWNER CUSTOM : entretient une pile de mobs via {@link StackMobs}.
 * Config persistée en NBT (type de mob, intervalle, rayon, cap, nb de piles).
 * Tick gaté : ne travaille qu'au multiple de l'intervalle ET si un joueur est à
 * portée ET si la pile logique est sous le cap.
 */
public class StackSpawnerBlockEntity extends BlockEntity
        implements gg.echelon.harbor.screen.UtilityMachine {

    /** presets cyclés par les boutons de l'écran (valeurs sûres, jamais < gates NBT). */
    private static final int[] INTERVALS = {40, 100, 200, 400};
    private static final int[] RADII = {4, 8, 12, 16};

    // ── config (NBT) ──
    private Identifier mobId = Identifier.of("minecraft", "zombie");
    private int interval = 100;      // ticks entre deux alimentations
    private int radius = 8;          // rayon de fusion / spawn (blocs)
    private int cap = 500;           // cap par pile
    private int maintain = 1;        // nombre de piles distinctes entretenues
    private int activateRange = 16;  // portée joueur pour s'activer

    public StackSpawnerBlockEntity(BlockPos pos, BlockState state) {
        super(HarborBlocks.STACK_SPAWNER_BE, pos, state);
    }

    // ── config accessible depuis le bloc (clic droit) ──
    public Identifier mobId() { return mobId; }
    public void setMobId(Identifier id) { this.mobId = id; markDirty(); }
    public int cap() { return cap; }
    public int maintain() { return maintain; }
    public void cycleMaintain() { maintain = maintain % 4 + 1; markDirty(); }

    /** preset suivant strictement supérieur, sinon retour au premier. */
    private static int next(int[] presets, int current) {
        for (int p : presets) if (p > current) return p;
        return presets[0];
    }

    public void cycleInterval() { interval = next(INTERVALS, interval); markDirty(); }
    public void cycleRadius() { radius = next(RADII, radius); markDirty(); }

    // ── écran DA métal (clic droit) ──────────────────────────────────────
    @Override
    public gg.echelon.harbor.screen.UtilityKind utilityKind() {
        return gg.echelon.harbor.screen.UtilityKind.STACK_SPAWNER;
    }

    /** {interval, radius, cap, maintain, activateRange} — le nom du mob voyage
     *  dans le TITRE de l'écran (cf. {@link #getDisplayName()}). */
    private final net.minecraft.screen.PropertyDelegate props =
            new net.minecraft.screen.PropertyDelegate() {
        @Override public int get(int index) {
            return switch (index) {
                case 0 -> interval;
                case 1 -> radius;
                case 2 -> cap;
                case 3 -> maintain;
                case 4 -> activateRange;
                default -> 0;
            };
        }
        @Override public void set(int index, int value) { }
        @Override public int size() { return gg.echelon.harbor.screen.UtilityKind.PROPS; }
    };

    @Override public net.minecraft.screen.PropertyDelegate utilityProps() { return props; }

    @Override
    public boolean utilityButton(int id) {
        switch (id) {
            case gg.echelon.harbor.screen.HarborUtilityScreenHandler.BTN_MAINTAIN -> cycleMaintain();
            case gg.echelon.harbor.screen.HarborUtilityScreenHandler.BTN_INTERVAL -> cycleInterval();
            case gg.echelon.harbor.screen.HarborUtilityScreenHandler.BTN_RADIUS -> cycleRadius();
            default -> { return false; }
        }
        return true;
    }

    /** titre = « Spawner à piles · Zombie » : le mob configuré se lit d'un œil. */
    @Override
    public net.minecraft.text.Text getDisplayName() {
        return net.minecraft.text.Text.translatable(utilityKind().titleKey())
                .copy().append(" · ")
                .append(Registries.ENTITY_TYPE.get(mobId).getName());
    }

    void tickServer() {
        ServerWorld world = (ServerWorld) getWorld();
        if (world == null || world.getTime() % interval != 0) return;      // gate % intervalle
        if (world.getClosestPlayer(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                activateRange, false) == null) return;                     // personne à portée

        EntityType<?> type = Registries.ENTITY_TYPE.get(mobId);            // MobEntity filtré côté StackMobs
        StackMobs.spawnOrMerge(world, type,
                new net.minecraft.util.math.Vec3d(pos.getX() + 0.5, pos.getY() + 1.05, pos.getZ() + 0.5),
                radius, cap, maintain);

        world.spawnParticles(ParticleTypes.SCULK_SOUL, pos.getX() + 0.5, pos.getY() + 0.9, pos.getZ() + 0.5,
                4, 0.2, 0.2, 0.2, 0.01);
    }

    @Override
    protected void writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.writeNbt(nbt, registries);
        nbt.putString("MobId", mobId.toString());
        nbt.putInt("Interval", interval);
        nbt.putInt("Radius", radius);
        nbt.putInt("Cap", cap);
        nbt.putInt("Maintain", maintain);
        nbt.putInt("ActivateRange", activateRange);
    }

    @Override
    protected void readNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.readNbt(nbt, registries);
        if (nbt.contains("MobId")) {
            Identifier id = Identifier.tryParse(nbt.getString("MobId"));
            if (id != null) mobId = id;
        }
        if (nbt.contains("Interval")) interval = Math.max(20, nbt.getInt("Interval"));
        if (nbt.contains("Radius")) radius = Math.max(1, nbt.getInt("Radius"));
        if (nbt.contains("Cap")) cap = Math.max(1, nbt.getInt("Cap"));
        if (nbt.contains("Maintain")) maintain = Math.max(1, nbt.getInt("Maintain"));
        if (nbt.contains("ActivateRange")) activateRange = Math.max(4, nbt.getInt("ActivateRange"));
    }
}
