package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborAutomation;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.BlockStateParticleEffect;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * SCIE AUTOMATIQUE — posée FACE à un arbre, elle l'abat en entier toute seule.
 *
 * <ul>
 *   <li>repère le tronc dans un cône de 3 blocs devant sa face, puis remonte
 *       l'arbre par récursion sur les bûches connectées (voisinage 26),
 *       plafonné à {@link #MAX_LOGS} bûches — pas de scan infini ;</li>
 *   <li>GARDE-FOU anti-grief : le bouquet de bûches doit toucher au moins
 *       {@link #MIN_LEAVES} feuilles, sinon c'est une construction du joueur
 *       et la scie n'y touche pas ;</li>
 *   <li>cadence : 1 arbre / 15 s ; carburant : 1 charge par tranche de 8
 *       bûches (minimum 1) ;</li>
 *   <li>REPLANTE au pied si elle a un plant en stock (slot 0, alimentable au
 *       hopper) et que le sol s'y prête.</li>
 * </ul>
 */
public class SawmillBlockEntity extends AutoMachineBlockEntity {

    /** slot 0 = réserve de plants (entrée), 1–8 = bûches récoltées (sortie). */
    public static final int SLOTS = 9;
    /** 1 arbre toutes les 15 s. */
    public static final int CYCLE_TICKS = 300;
    /** plafond de bûches par arbre — anti-lag sur les chênes noirs géants. */
    public static final int MAX_LOGS = 128;
    /** feuilles minimum au contact pour qu'un bouquet compte comme un arbre. */
    public static final int MIN_LEAVES = 4;
    /** portée de détection devant la face. */
    public static final int REACH = 3;
    /** bûches par charge de carburant. */
    private static final int LOGS_PER_CHARGE = 8;
    private static final ItemStack TOOL = new ItemStack(Items.DIAMOND_AXE);

    public SawmillBlockEntity(BlockPos pos, BlockState state) {
        super(HarborAutomation.SAWMILL_BE, pos, state, SLOTS);
    }

    @Override public gg.echelon.harbor.screen.MachineKind kind() {
        return gg.echelon.harbor.screen.MachineKind.SAWMILL;
    }

    @Override protected int cycleTicks() { return CYCLE_TICKS; }
    @Override protected int inputSlots() { return 1; }
    @Override protected boolean acceptsInput(int slot, ItemStack stack) {
        return slot == 0 && stack.isIn(ItemTags.SAPLINGS);
    }

    /** direction de travail = la face vers laquelle la scie regarde. */
    private Direction facing() {
        BlockState st = getCachedState();
        return st.contains(Properties.HORIZONTAL_FACING)
                ? st.get(Properties.HORIZONTAL_FACING) : Direction.NORTH;
    }

    public String status() {
        if (outputFull()) return "§csorties pleines";
        int s = items.get(0).getCount();
        String base = (working ? "§farbre en vue" : "§7aucun arbre devant")
                + " §8· plants : §f" + s;
        if (fuel <= 0) return "§eveilleuse §8(1 arbre sur " + IDLE_SLOWDOWN
                + " — planches / bûches / charbon = plein régime)§7 · " + base;
        return base;
    }

    @Override
    protected void idleTick(ServerWorld world) {
        // en veilleuse la scie abat toujours (1 arbre sur IDLE_SLOWDOWN) : la
        // lame doit tourner dès qu'il y a un arbre devant, carburant ou non.
        boolean able = !outputFull() && findTrunk(world) != null;
        setWorking(able);
        if (able && world.getTime() % 40 == 0) {
            world.playSound(null, pos, SoundEvents.BLOCK_WOOD_HIT,
                    SoundCategory.BLOCKS, 0.5f, 0.5f);
        }
    }

    /** première bûche trouvée devant la face (3 blocs de portée, ±1 latéral, y −1..+2). */
    private BlockPos findTrunk(ServerWorld world) {
        Direction f = facing();
        Direction side = f.rotateYClockwise();
        for (int d = 1; d <= REACH; d++) {
            for (int lat = -1; lat <= 1; lat++) {
                for (int dy = -1; dy <= 2; dy++) {
                    BlockPos p = pos.offset(f, d).offset(side, lat).up(dy);
                    if (world.getBlockState(p).isIn(BlockTags.LOGS)) return p;
                }
            }
        }
        return null;
    }

    @Override
    protected boolean work(ServerWorld world) {
        if (outputFull()) { setWorking(false); return false; }
        BlockPos trunk = findTrunk(world);
        if (trunk == null) { setWorking(false); return false; }

        // ── récursion sur les bûches connectées (voisinage 26, plafonné) ──
        Set<BlockPos> logs = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        int leaves = 0;
        logs.add(trunk);
        queue.add(trunk);
        while (!queue.isEmpty() && logs.size() < MAX_LOGS) {
            BlockPos cur = queue.poll();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) continue;
                        BlockPos n = cur.add(dx, dy, dz);
                        BlockState st = world.getBlockState(n);
                        if (st.isIn(BlockTags.LEAVES)) { leaves++; continue; }
                        if (!st.isIn(BlockTags.LOGS) || logs.contains(n)) continue;
                        if (logs.size() >= MAX_LOGS) continue;
                        logs.add(n);
                        queue.add(n);
                    }
                }
            }
        }
        if (leaves < MIN_LEAVES) { setWorking(false); return false; }   // pas un arbre : on n'y touche pas

        // ── pied de l'arbre : bûche la plus basse, la plus proche de la scie ──
        BlockPos base = logs.stream()
                .min(Comparator.<BlockPos>comparingInt(BlockPos::getY)
                        .thenComparingDouble(p -> p.getSquaredDistance(pos)))
                .orElse(trunk);
        BlockState baseState = world.getBlockState(base);

        // ── abattage ──
        List<BlockPos> ordered = new ArrayList<>(logs);
        ordered.sort(Comparator.comparingInt(BlockPos::getY).reversed());   // du haut vers le bas
        int cut = 0;
        for (BlockPos p : ordered) {
            BlockState st = world.getBlockState(p);
            if (!st.isIn(BlockTags.LOGS)) continue;
            List<ItemStack> drops = Block.getDroppedStacks(st, world, p,
                    world.getBlockEntity(p), null, TOOL);
            world.setBlockState(p, Blocks.AIR.getDefaultState(), Block.NOTIFY_ALL);
            for (ItemStack s : drops) insertOrDrop(world, s.copy());
            cut++;
        }
        if (cut == 0) { setWorking(false); return false; }

        fuel = Math.max(0, fuel - Math.max(1, cut / LOGS_PER_CHARGE));
        markDirty();

        world.spawnParticles(new BlockStateParticleEffect(ParticleTypes.BLOCK, baseState),
                base.getX() + 0.5, base.getY() + 0.5, base.getZ() + 0.5,
                30, 0.5, 0.6, 0.5, 0.08);
        world.playSound(null, pos, SoundEvents.BLOCK_WOOD_BREAK, SoundCategory.BLOCKS, 1.0f, 0.7f);
        world.playSound(null, pos, SoundEvents.ENTITY_ZOMBIE_ATTACK_WOODEN_DOOR,
                SoundCategory.BLOCKS, 0.55f, 1.4f);

        replant(world, base);
        setWorking(true);
        return true;
    }

    /** replante un plant du slot 0 au pied de l'arbre abattu, si le sol s'y prête. */
    private void replant(ServerWorld world, BlockPos base) {
        ItemStack sap = items.get(0);
        if (sap.isEmpty() || !sap.isIn(ItemTags.SAPLINGS)) return;
        if (!(sap.getItem() instanceof BlockItem bi)) return;
        if (!world.getBlockState(base).isAir()) return;
        BlockState soil = world.getBlockState(base.down());
        if (!(soil.isIn(BlockTags.DIRT) || soil.isOf(Blocks.FARMLAND))) return;

        BlockState plant = bi.getBlock().getDefaultState();
        if (!plant.canPlaceAt(world, base)) return;
        world.setBlockState(base, plant, Block.NOTIFY_ALL);
        sap.decrement(1);
        if (sap.isEmpty()) items.set(0, ItemStack.EMPTY);
        markDirty();
        world.spawnParticles(ParticleTypes.HAPPY_VILLAGER,
                base.getX() + 0.5, base.getY() + 0.4, base.getZ() + 0.5, 8, 0.3, 0.2, 0.3, 0.01);
    }
}
