package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborAutomation;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.BlockStateParticleEffect;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;

import java.util.List;

/**
 * FOREUSE MINIÈRE — posée sur de la pierre, elle perce un puits vertical sous
 * elle et remonte le butin dans ses 9 slots.
 *
 * <ul>
 *   <li>cadence LENTE : 1 bloc toutes les 8–12 s (tirage à chaque cycle) ;</li>
 *   <li>1 charge de carburant par bloc EFFECTIVEMENT cassé — traverser une
 *       poche d'air ou une grotte est gratuit ;</li>
 *   <li>butin = drops normaux d'une pioche en diamant (donc minerai brut,
 *       prêt pour le {@link CrusherBlockEntity}) ;</li>
 *   <li>ARRÊT net sur bedrock / bloc indestructible, sur fond de monde, ou
 *       quand l'inventaire est plein — jamais de perte d'items.</li>
 * </ul>
 *
 * La profondeur atteinte est mémorisée : chaque cycle repart du fond du puits,
 * pas de re-scan depuis la surface.
 */
public class DrillBlockEntity extends AutoMachineBlockEntity {

    public static final int SLOTS = 9;
    /** fenêtre entre deux blocs : 8–12 s. */
    public static final int DIG_MIN_TICKS = 160, DIG_MAX_TICKS = 240;
    /** blocs de vide traversés au maximum par cycle (grottes, puits déjà creusé). */
    private static final int SKIP_PER_CYCLE = 96;
    /** outil virtuel : une pioche en diamant (obsidienne comprise, pas de silk). */
    private static final ItemStack TOOL = new ItemStack(Items.DIAMOND_PICKAXE);

    /** nombre de blocs déjà dépassés sous la machine (1 = le bloc juste dessous). */
    private int depth = 1;
    /** puits terminé (bedrock / fond du monde) : plus rien à faire. */
    private boolean finished;

    public DrillBlockEntity(BlockPos pos, BlockState state) {
        super(HarborAutomation.DRILL_BE, pos, state, SLOTS);
    }

    public int depth() { return depth; }
    public boolean finished() { return finished; }

    @Override public gg.echelon.harbor.screen.MachineKind kind() {
        return gg.echelon.harbor.screen.MachineKind.DRILL;
    }

    @Override protected int cycleTicks() {
        return DIG_MIN_TICKS + (world == null ? 0
                : world.random.nextInt(DIG_MAX_TICKS - DIG_MIN_TICKS + 1));
    }

    /** état lisible en sneak. */
    public String status() {
        if (finished)     return "§7puits terminé §8(bedrock)";
        if (outputFull()) return "§cinventaire plein";
        if (fuel <= 0)    return "§eveilleuse §8(1 bloc sur " + IDLE_SLOWDOWN
                + " — planches / bûches / charbon = plein régime)§7 · forage à §b-"
                + depth + " §7bloc(s)";
        return "§fforage à §b-" + depth + " §7bloc(s) · prochain dans ~§b" + etaSeconds() + " s";
    }

    // ── ambiance : la tête tourne et fume tant qu'il reste du travail ─────
    @Override
    protected void idleTick(ServerWorld world) {
        // le carburant ne conditionne PLUS l'animation : en veilleuse la foreuse
        // travaille toujours (plus lentement), donc la tête doit tourner.
        boolean able = !finished && !outputFull();
        setWorking(able);
        if (!able) return;
        if (world.getTime() % 40 == 0) {
            world.playSound(null, pos, SoundEvents.BLOCK_STONE_HIT,
                    SoundCategory.BLOCKS, 0.55f, 0.45f);
        }
        world.spawnParticles(ParticleTypes.SMOKE,
                pos.getX() + 0.5, pos.getY() + 1.05, pos.getZ() + 0.5, 1, 0.1, 0.02, 0.1, 0.01);
    }

    @Override
    protected boolean work(ServerWorld world) {
        if (finished || outputFull()) { setWorking(false); return false; }

        // descend jusqu'au premier bloc réellement forable
        BlockPos target = null;
        BlockState state = null;
        for (int i = 0; i < SKIP_PER_CYCLE; i++) {
            BlockPos p = pos.down(depth);
            if (world.isOutOfHeightLimit(p.getY())) { finished = true; break; }
            BlockState st = world.getBlockState(p);
            if (st.isAir() || st.isOf(Blocks.WATER) || st.isOf(Blocks.LAVA)
                    || st.isReplaceable()) {
                depth++;                                   // vide : gratuit, on continue
                continue;
            }
            if (st.getHardness(world, p) < 0) { finished = true; break; }   // bedrock & co
            target = p;
            state = st;
            break;
        }
        markDirty();
        if (target == null) { setWorking(false); return false; }

        // butin : drops normaux d'une pioche diamant, refusés si ça déborde
        List<ItemStack> drops = Block.getDroppedStacks(state, world, target,
                world.getBlockEntity(target), null, TOOL);
        for (ItemStack s : drops) {
            if (!hasRoomFor(s)) { setWorking(false); return false; }        // on ne casse rien
        }

        world.setBlockState(target, Blocks.AIR.getDefaultState(), Block.NOTIFY_ALL);
        for (ItemStack s : drops) insertOrDrop(world, s.copy());
        depth++;
        fuel--;

        world.spawnParticles(new BlockStateParticleEffect(ParticleTypes.BLOCK, state),
                target.getX() + 0.5, target.getY() + 0.5, target.getZ() + 0.5,
                18, 0.3, 0.3, 0.3, 0.05);
        world.spawnParticles(ParticleTypes.SMOKE,
                pos.getX() + 0.5, pos.getY() + 1.05, pos.getZ() + 0.5, 6, 0.15, 0.05, 0.15, 0.02);
        world.playSound(null, pos, SoundEvents.BLOCK_STONE_BREAK,
                SoundCategory.BLOCKS, 0.8f, 0.55f);
        setWorking(true);
        return true;
    }

    @Override
    protected void writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.writeNbt(nbt, registries);
        nbt.putInt("Depth", depth);
        nbt.putBoolean("Finished", finished);
    }

    @Override
    protected void readNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.readNbt(nbt, registries);
        depth = Math.max(1, nbt.getInt("Depth"));
        finished = nbt.getBoolean("Finished");
    }
}
