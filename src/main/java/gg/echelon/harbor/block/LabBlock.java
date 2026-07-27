package gg.echelon.harbor.block;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * LABORATOIRE DE RECHERCHE — bloc du raft. Clic droit → écran des
 * améliorations à niveaux ({@link gg.echelon.harbor.game.Lab}). Posable
 * UNIQUEMENT sur son propre monde-radeau ({@code harbor:raft/<uuid>}) : le
 * labo est attaché AU raft du joueur, pas un meuble nomade.
 */
public class LabBlock extends Block {

    public LabBlock(Settings settings) {
        super(settings);
    }

    /** vrai si {@code world} est le monde-radeau PRIVÉ de {@code player}. */
    private static boolean ownRaft(World world, PlayerEntity player) {
        Identifier dim = world.getRegistryKey().getValue();
        return dim.getNamespace().equals("harbor")
                && dim.getPath().equals("raft/" + player.getUuid());
    }

    @Override
    public void onPlaced(World world, BlockPos pos, BlockState state,
                         LivingEntity placer, ItemStack stack) {
        super.onPlaced(world, pos, state, placer, stack);
        // règle de pose : uniquement chez soi. onPlaced est le seul point avec
        // le POSEUR sous la main (canPlaceAt n'a pas de contexte joueur) : une
        // pose invalide est cassée immédiatement, l'item retombe au sol.
        if (world.isClient || !(placer instanceof ServerPlayerEntity pl)) return;
        if (!ownRaft(world, pl)) {
            world.breakBlock(pos, true);
            pl.sendMessage(net.minecraft.text.Text.literal(
                    "§c🧪 §7Le laboratoire ne s'installe que sur §fton propre raft§7."), true);
        }
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos,
                                 PlayerEntity player, BlockHitResult hit) {
        if (!world.isClient && player instanceof ServerPlayerEntity spl) {
            gg.echelon.harbor.game.Lab.open(spl);
        }
        return ActionResult.SUCCESS;
    }
}
