package gg.echelon.harbor.item;

import gg.echelon.harbor.game.BuildTool;
import gg.echelon.harbor.game.perms.PermNodes;
import gg.echelon.harbor.game.perms.Perms;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemUsageContext;
import net.minecraft.item.tooltip.TooltipType;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.World;

import java.util.List;

/**
 * BAGUETTE DE BUILD — l'item-hub de l'outil WorldEdit staff ({@link BuildTool}).
 *
 * <ul>
 *   <li>Clic GAUCHE sur un bloc : pos1 (géré par l'AttackBlockCallback de
 *       {@link BuildTool}, qui annule la casse).</li>
 *   <li>Clic DROIT sur un bloc : pos2 — ou, si un pinceau est actif, applique le
 *       pinceau à cet endroit ; accroupi = ouvre la GUI.</li>
 *   <li>Clic DROIT dans le vide : applique le pinceau (raycast) ; accroupi =
 *       ouvre la GUI.</li>
 * </ul>
 *
 * Tout est re-vérifié serveur (permission {@link PermNodes#BUILD_USE}).
 */
public class BuildWandItem extends Item {

    public BuildWandItem(Settings settings) { super(settings); }

    @Override
    public ActionResult useOnBlock(ItemUsageContext ctx) {
        World world = ctx.getWorld();
        PlayerEntity user = ctx.getPlayer();
        if (world.isClient || !(user instanceof ServerPlayerEntity pl)) return ActionResult.SUCCESS;
        if (!Perms.has(pl, PermNodes.BUILD_USE)) {
            pl.sendMessage(Text.translatable("harbor.build.msg.denied"), true);
            return ActionResult.FAIL;
        }
        if (pl.isSneaking()) { BuildTool.openGui(pl); return ActionResult.SUCCESS; }
        if (BuildTool.hasBrush(pl)) { BuildTool.brush(pl, ctx.getBlockPos()); return ActionResult.SUCCESS; }
        BuildTool.setPos2(pl, ctx.getBlockPos());
        return ActionResult.SUCCESS;
    }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (world.isClient || !(user instanceof ServerPlayerEntity pl)) return TypedActionResult.success(stack);
        if (!Perms.has(pl, PermNodes.BUILD_USE)) {
            pl.sendMessage(Text.translatable("harbor.build.msg.denied"), true);
            return TypedActionResult.fail(stack);
        }
        if (pl.isSneaking()) { BuildTool.openGui(pl); return TypedActionResult.success(stack); }
        // pinceau à distance : on vise un bloc solide dans le rayon
        if (BuildTool.hasBrush(pl)) {
            BlockHitResult hit = raycast(world, user, RaycastContext.FluidHandling.NONE);
            if (hit.getType() == HitResult.Type.BLOCK) {
                BuildTool.brush(pl, hit.getBlockPos());
            }
        }
        return TypedActionResult.success(stack);
    }

    @Override
    public void appendTooltip(ItemStack stack, TooltipContext ctx, List<Text> tooltip, TooltipType type) {
        tooltip.add(Text.translatable("item.harbor.build_wand.lore1").formatted(Formatting.GRAY));
        tooltip.add(Text.translatable("item.harbor.build_wand.lore2").formatted(Formatting.DARK_GRAY));
    }
}
