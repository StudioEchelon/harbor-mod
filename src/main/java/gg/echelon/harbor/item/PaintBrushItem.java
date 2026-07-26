package gg.echelon.harbor.item;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.item.Item;
import net.minecraft.item.ItemUsageContext;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.ActionResult;
import net.minecraft.util.DyeColor;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/** PINCEAU : clic droit sur de la laine (bloc ou tapis) → couleur suivante. */
public class PaintBrushItem extends Item {

    // laine dans l'ordre des DyeColor pour cycler proprement
    private static final Block[] WOOL = new Block[16];
    private static final Block[] CARPET = new Block[16];
    static {
        for (DyeColor c : DyeColor.values()) {
            WOOL[c.getId()] = colorToWool(c);
            CARPET[c.getId()] = colorToCarpet(c);
        }
    }

    public PaintBrushItem(Settings settings) { super(settings); }

    @Override
    public ActionResult useOnBlock(ItemUsageContext ctx) {
        World world = ctx.getWorld();
        BlockPos pos = ctx.getBlockPos();
        BlockState state = world.getBlockState(pos);
        Block[] family = state.isIn(BlockTags.WOOL) ? WOOL
                : state.isIn(BlockTags.WOOL_CARPETS) ? CARPET : null;
        if (family == null) return ActionResult.PASS;
        if (world.isClient) return ActionResult.SUCCESS;

        int idx = indexOf(family, state.getBlock());
        world.setBlockState(pos, family[(idx + 1) % 16].getDefaultState());
        world.playSound(null, pos, SoundEvents.ITEM_DYE_USE, SoundCategory.BLOCKS, 0.8f, 1.2f);
        return ActionResult.SUCCESS;
    }

    private static int indexOf(Block[] family, Block b) {
        for (int i = 0; i < family.length; i++) if (family[i] == b) return i;
        return 15;   // laine inconnue : repart au blanc
    }

    private static Block colorToWool(DyeColor c) {
        return switch (c) {
            case WHITE -> net.minecraft.block.Blocks.WHITE_WOOL;
            case ORANGE -> net.minecraft.block.Blocks.ORANGE_WOOL;
            case MAGENTA -> net.minecraft.block.Blocks.MAGENTA_WOOL;
            case LIGHT_BLUE -> net.minecraft.block.Blocks.LIGHT_BLUE_WOOL;
            case YELLOW -> net.minecraft.block.Blocks.YELLOW_WOOL;
            case LIME -> net.minecraft.block.Blocks.LIME_WOOL;
            case PINK -> net.minecraft.block.Blocks.PINK_WOOL;
            case GRAY -> net.minecraft.block.Blocks.GRAY_WOOL;
            case LIGHT_GRAY -> net.minecraft.block.Blocks.LIGHT_GRAY_WOOL;
            case CYAN -> net.minecraft.block.Blocks.CYAN_WOOL;
            case PURPLE -> net.minecraft.block.Blocks.PURPLE_WOOL;
            case BLUE -> net.minecraft.block.Blocks.BLUE_WOOL;
            case BROWN -> net.minecraft.block.Blocks.BROWN_WOOL;
            case GREEN -> net.minecraft.block.Blocks.GREEN_WOOL;
            case RED -> net.minecraft.block.Blocks.RED_WOOL;
            case BLACK -> net.minecraft.block.Blocks.BLACK_WOOL;
        };
    }

    private static Block colorToCarpet(DyeColor c) {
        return switch (c) {
            case WHITE -> net.minecraft.block.Blocks.WHITE_CARPET;
            case ORANGE -> net.minecraft.block.Blocks.ORANGE_CARPET;
            case MAGENTA -> net.minecraft.block.Blocks.MAGENTA_CARPET;
            case LIGHT_BLUE -> net.minecraft.block.Blocks.LIGHT_BLUE_CARPET;
            case YELLOW -> net.minecraft.block.Blocks.YELLOW_CARPET;
            case LIME -> net.minecraft.block.Blocks.LIME_CARPET;
            case PINK -> net.minecraft.block.Blocks.PINK_CARPET;
            case GRAY -> net.minecraft.block.Blocks.GRAY_CARPET;
            case LIGHT_GRAY -> net.minecraft.block.Blocks.LIGHT_GRAY_CARPET;
            case CYAN -> net.minecraft.block.Blocks.CYAN_CARPET;
            case PURPLE -> net.minecraft.block.Blocks.PURPLE_CARPET;
            case BLUE -> net.minecraft.block.Blocks.BLUE_CARPET;
            case BROWN -> net.minecraft.block.Blocks.BROWN_CARPET;
            case GREEN -> net.minecraft.block.Blocks.GREEN_CARPET;
            case RED -> net.minecraft.block.Blocks.RED_CARPET;
            case BLACK -> net.minecraft.block.Blocks.BLACK_CARPET;
        };
    }
}
