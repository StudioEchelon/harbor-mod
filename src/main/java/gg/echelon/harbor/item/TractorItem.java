package gg.echelon.harbor.item;

import gg.echelon.harbor.HarborAgriculture;
import gg.echelon.harbor.entity.TractorEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemUsageContext;
import net.minecraft.item.tooltip.TooltipType;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.List;

/**
 * Le TRACTEUR sous forme d'item : clic droit sur un bloc SOLIDE (jamais sur
 * l'eau) → le véhicule se matérialise dessus, orienté dans le dos du joueur.
 * Se remballe en Shift + coup sur un tracteur vide.
 */
public class TractorItem extends Item {

    public TractorItem(Settings settings) { super(settings); }

    @Override
    public ActionResult useOnBlock(ItemUsageContext ctx) {
        World world = ctx.getWorld();
        BlockPos pos = ctx.getBlockPos().offset(ctx.getSide());

        if (world.getFluidState(pos).isIn(FluidTags.WATER)
                || world.getFluidState(ctx.getBlockPos()).isIn(FluidTags.WATER)) {
            if (ctx.getPlayer() != null && !world.isClient) {
                ctx.getPlayer().sendMessage(Text.literal("§7🚜 Un tracteur, ça ne flotte pas."), true);
            }
            return ActionResult.FAIL;
        }
        if (world.isClient) return ActionResult.SUCCESS;

        TractorEntity tractor = HarborAgriculture.TRACTOR.create(world);
        if (tractor == null) return ActionResult.FAIL;

        float yaw = ctx.getPlayer() == null ? 0f : ctx.getPlayer().getYaw();
        tractor.refreshPositionAndAngles(pos.getX() + 0.5, pos.getY() + 0.05, pos.getZ() + 0.5, yaw, 0f);
        world.spawnEntity(tractor);

        world.playSound(null, pos, SoundEvents.BLOCK_ANVIL_PLACE, SoundCategory.BLOCKS, 0.6f, 0.8f);
        if (world instanceof ServerWorld sw) {
            sw.spawnParticles(net.minecraft.particle.ParticleTypes.CLOUD,
                    pos.getX() + 0.5, pos.getY() + 0.4, pos.getZ() + 0.5, 8, 0.4, 0.1, 0.4, 0.01);
        }
        if (ctx.getPlayer() != null && !ctx.getPlayer().isCreative()) ctx.getStack().decrement(1);
        return ActionResult.CONSUME;
    }

    @Override
    public void appendTooltip(ItemStack stack, TooltipContext context, List<Text> tooltip, TooltipType type) {
        tooltip.add(Text.literal("§7Laboure une bande de §f" + TractorEntity.SWATH + " §7blocs en roulant"));
        tooltip.add(Text.literal("§7Sème si sa trémie (§f" + TractorEntity.SLOTS
                + " §7slots) contient des graines"));
        tooltip.add(Text.literal("§8Z/S accélérer · Q/D braquer · Shift+clic trémie"));
    }
}
