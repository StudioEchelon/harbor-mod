package gg.echelon.harbor.item;

import gg.echelon.harbor.game.Jobs;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.CropBlock;
import net.minecraft.block.NetherWartBlock;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.HoeItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemUsageContext;
import net.minecraft.item.ToolMaterial;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.List;

/**
 * FAUX — outil de l'AGRICULTEUR (niveau 15).
 *
 * <p>Clic droit : récolte les cultures <b>mûres</b> d'un carré 3×3 centré sur
 * le bloc visé (viser la terre labourée marche aussi : on remonte d'un bloc),
 * puis <b>REPLANTE</b> en consommant une graine du butin. Les cultures vertes
 * ne sont jamais touchées — cohérent avec l'anti-abus d'XP existant. Si rien
 * n'est mûr, la faux se comporte en houe normale (labour).</p>
 *
 * <p>XP : chaque pousse récoltée passe par {@link Jobs#onAreaBlockBroken}
 * (bonus « double récolte » compris), le total est minoré puis plafonné par
 * {@link Jobs#addAreaXp}. La pousse replantée est marquée « posée par un
 * joueur » ({@link Jobs#markToolPlanted}) : la boucle récolte → replante →
 * récolte ne rapporte donc <b>rien</b>.</p>
 */
public class ScytheItem extends HoeItem implements JobGatedItem {

    /** rayon 1 → carré 3×3. */
    private static final int R = 1;

    public ScytheItem(ToolMaterial material, Settings settings) {
        super(material, settings);
    }

    @Override public Jobs.Job job() { return Jobs.Job.AGRICULTEUR; }

    @Override
    public ActionResult useOnBlock(ItemUsageContext ctx) {
        World world = ctx.getWorld();
        PlayerEntity user = ctx.getPlayer();
        if (world.isClient || user == null) return super.useOnBlock(ctx);
        if (!JobGatedItem.check(user, this)) return ActionResult.FAIL;
        if (!(world instanceof ServerWorld sw) || !(user instanceof ServerPlayerEntity pl)) {
            return super.useOnBlock(ctx);
        }

        // viser la terre labourée = viser la pousse qui est dessus
        BlockPos center = ctx.getBlockPos();
        if (!isRipe(world.getBlockState(center)) && isRipe(world.getBlockState(center.up()))) {
            center = center.up();
        }

        ItemStack tool = ctx.getStack();
        int raw = 0, harvested = 0;
        for (int dx = -R; dx <= R; dx++) {
            for (int dz = -R; dz <= R; dz++) {
                int got = harvest(sw, pl, center.add(dx, 0, dz), tool);
                if (got >= 0) { raw += got; harvested++; }
            }
        }
        if (harvested == 0) return super.useOnBlock(ctx);   // rien de mûr → houe normale

        Jobs.addAreaXp(pl, Jobs.Job.AGRICULTEUR, raw);
        tool.damage(harvested, pl, ctx.getHand() == Hand.OFF_HAND
                ? EquipmentSlot.OFFHAND : EquipmentSlot.MAINHAND);
        world.playSound(null, center, SoundEvents.BLOCK_CROP_BREAK, SoundCategory.BLOCKS, 0.9f, 1.05f);
        sw.spawnParticles(ParticleTypes.COMPOSTER,
                center.getX() + 0.5, center.getY() + 0.6, center.getZ() + 0.5,
                12 + harvested * 2, 1.2, 0.2, 1.2, 0.02);
        return ActionResult.SUCCESS;
    }

    /** pousse arrivée à maturité ? (jamais de vert coupé) */
    private static boolean isRipe(BlockState st) {
        if (st.getBlock() instanceof CropBlock c) return c.isMature(st);
        return st.getBlock() instanceof NetherWartBlock && st.get(NetherWartBlock.AGE) >= 3;
    }

    /**
     * Récolte + replante UNE case.
     *
     * @return l'XP BRUTE du bloc, ou {@code -1} si rien n'était mûr.
     */
    private static int harvest(ServerWorld sw, ServerPlayerEntity pl, BlockPos p, ItemStack tool) {
        BlockState st = sw.getBlockState(p);
        if (!isRipe(st)) return -1;

        // XP + bonus passif AVANT de muter le bloc (l'état mûr est nécessaire au calcul)
        int raw = Jobs.onAreaBlockBroken(pl, sw, p, st, null, tool);

        BlockState replant = st.getBlock() instanceof CropBlock c
                ? c.withAge(0)
                : st.with(NetherWartBlock.AGE, 0);

        // butin normal (Fortune du talon comprise), moins UNE graine gardée pour replanter
        List<ItemStack> drops = Block.getDroppedStacks(st, sw, p, null, pl, tool);
        ItemStack seed = st.getBlock().getPickStack(sw, p, st);
        if (!seed.isEmpty()) {
            for (ItemStack s : drops) {
                if (!s.isEmpty() && s.isOf(seed.getItem())) { s.decrement(1); break; }
            }
        }
        for (ItemStack s : drops) if (!s.isEmpty()) Block.dropStack(sw, p, s);

        // remise à zéro (et non casse) : la terre labourée reste intacte
        sw.setBlockState(p, replant, Block.NOTIFY_ALL);
        Jobs.markToolPlanted(sw, p);
        return raw;
    }

    /** filet de sécurité côté clic gauche. */
    @Override
    public boolean canMine(BlockState state, World world, BlockPos pos, PlayerEntity miner) {
        return JobGatedItem.check(miner, this) && super.canMine(state, world, pos, miner);
    }
}
