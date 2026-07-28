package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborExNihilo;
import gg.echelon.harbor.screen.MachineKind;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * CREUSET — slot 0 : matière (cobble/deepslate, ou feuilles/pousses pour la
 * version bois), slot 1 : seau vide, slot 2 : sortie.
 *
 * La fonte d'origine est conservée telle quelle ({Solid 0-4, Molten 0-4},
 * 200 ticks l'unité avec chaleur / 300 en bois) ; elle se nourrit désormais du
 * slot 0, et l'embouteillage se fait tout seul dès qu'un seau attend en slot 1.
 */
public class CrucibleBlockEntity extends MachineBlockEntity {

    public int solid = 0;   // unités à fondre (0-4)
    public int molten = 0;  // unités fondues (0-4) = property LEVEL
    private int heat = 0;   // progression de fonte (ticks pondérés)

    public CrucibleBlockEntity(BlockPos pos, BlockState state) {
        super(HarborExNihilo.CRUCIBLE_BE, pos, state, MachineKind.CRUCIBLE_STONE.slotCount());
    }

    private boolean wood() {
        return getCachedState().getBlock() instanceof CrucibleBlock c && c.wood;
    }

    @Override
    public MachineKind kind() { return wood() ? MachineKind.CRUCIBLE_WOOD : MachineKind.CRUCIBLE_STONE; }

    /** barre = remplissage en fluide (0-4), fonte en cours comprise. */
    @Override public int progress() { return molten; }
    @Override public int progressMax() { return 4; }

    /** la matière est-elle fondable dans CE creuset ? */
    private boolean meltable(ItemStack stack) {
        if (stack.isEmpty()) return false;
        if (wood()) return stack.isIn(ItemTags.LEAVES) || stack.isIn(ItemTags.SAPLINGS);
        return stack.isOf(Items.COBBLESTONE) || stack.isOf(Items.COBBLED_DEEPSLATE);
    }

    public static void tick(World world, BlockPos pos, BlockState state, CrucibleBlockEntity be) {
        if (world.isClient) return;
        if (world.getTime() % 20 != 0) return;   // 1 passe/s (chaleur + logistique)
        boolean wood = state.getBlock() instanceof CrucibleBlock c && c.wood;

        // 1) alimentation depuis le slot de matière
        if (be.solid + be.molten < 4) {
            ItemStack in = be.input(0);
            if (be.meltable(in)) {
                in.decrement(1);
                be.solid++;
                be.markDirty();
                world.playSound(null, pos, SoundEvents.BLOCK_STONE_PLACE, SoundCategory.BLOCKS, 0.7f, 1.1f);
            }
        }

        // 2) embouteillage : seau vide + creuset plein → seau plein en sortie
        if (be.molten >= 4) {
            ItemStack bucket = be.input(1);
            ItemStack filled = new ItemStack(wood ? Items.WATER_BUCKET : Items.LAVA_BUCKET);
            if (bucket.isOf(Items.BUCKET) && be.canAcceptOutput(filled)) {
                bucket.decrement(1);
                be.insertOutput(filled);
                be.molten = 0;
                be.markDirty();
                world.setBlockState(pos, state.with(CrucibleBlock.LEVEL, 0));
                world.playSound(null, pos, wood ? SoundEvents.ITEM_BUCKET_FILL : SoundEvents.ITEM_BUCKET_FILL_LAVA,
                        SoundCategory.BLOCKS, 1f, 1f);
            }
            return;
        }

        // 3) fonte (logique d'origine)
        if (be.solid <= 0) return;
        if (!wood && !heated(world, pos)) {
            // EXCEPTION LÉGITIME au mode veilleuse : un creuset de pierre sans feu
            // n'a aucun sens physique. Mais le blocage était MUET — le joueur
            // voyait sa pierre avalée et plus rien se passer. Filet de fumée
            // froide toutes les 10 s : « il me manque une source de chaleur ».
            if (world.getTime() % 200 == 0 && world instanceof ServerWorld sw) {
                sw.spawnParticles(ParticleTypes.SMOKE,
                        pos.getX() + 0.5, pos.getY() + 0.9, pos.getZ() + 0.5, 2, 0.15, 0.02, 0.15, 0.0);
            }
            return;
        }
        be.heat += 20;
        if (be.heat >= (wood ? 300 : 200)) {
            be.heat = 0;
            be.solid--;
            be.molten = Math.min(4, be.molten + 1);
            be.markDirty();
            world.setBlockState(pos, state.with(CrucibleBlock.LEVEL, be.molten));
            if (world instanceof ServerWorld sw) {
                sw.spawnParticles(wood ? ParticleTypes.SPLASH : ParticleTypes.LAVA,
                        pos.getX() + 0.5, pos.getY() + 0.8, pos.getZ() + 0.5, 4, 0.2, 0.05, 0.2, 0.01);
            }
        }
    }

    /** source de chaleur dessous : feu, lave, magma, feu de camp allumé. */
    static boolean heated(World world, BlockPos pos) {
        BlockState below = world.getBlockState(pos.down());
        if (below.isOf(Blocks.FIRE) || below.isOf(Blocks.SOUL_FIRE)
                || below.isOf(Blocks.LAVA) || below.isOf(Blocks.MAGMA_BLOCK)) return true;
        return (below.isOf(Blocks.CAMPFIRE) || below.isOf(Blocks.SOUL_CAMPFIRE))
                && below.get(net.minecraft.block.CampfireBlock.LIT);
    }

    @Override
    protected void writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup lookup) {
        super.writeNbt(nbt, lookup);
        nbt.putInt("Solid", solid);
        nbt.putInt("Molten", molten);
        nbt.putInt("Heat", heat);
    }

    @Override
    protected void readNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup lookup) {
        super.readNbt(nbt, lookup);
        solid = nbt.getInt("Solid");
        molten = nbt.getInt("Molten");
        heat = nbt.getInt("Heat");
    }
}
