package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import gg.echelon.harbor.game.Cannons;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.World;

/**
 * CANON DE BORD (Sea of Thieves), rendu 3D (mesh pirate) via CannonRenderer :
 * le cube JSON est INVISIBLE, un {@link CannonBlockEntity} porte l'orientation
 * et la soute.
 *
 * <p>Boucle d'usage, tout revalidé côté serveur ({@link Cannons}) :
 * <ul>
 *   <li>Pose : orienté vers le regard du joueur (yaw fin).</li>
 *   <li>Clic droit main vide : prend le POSTE DE TIR → la souris devient la
 *       visée (cap + élévation) et le client affiche la parabole. Re-clic =
 *       FEU. ⇧ (côté client) = quitter le poste.</li>
 *   <li>⇧ + clic droit : ouvre la GUI de soute (munitions, poudre, portée).</li>
 *   <li>Clic droit avec une MUNITION ou de la POUDRE : chargement rapide, sans
 *       ouvrir d'écran.</li>
 * </ul>
 */
public class CannonBlock extends BlockWithEntity {

    public static final MapCodec<CannonBlock> CODEC = createCodec(CannonBlock::new);

    // hitbox insérée des bords (1..15) : la forme d'occlusion (getCullingShape défaut
    // = getOutlineShape) ne couvre jamais une face voisine → pas de culling des voisins
    // → plus de « trou transparent » sous/autour du canon INVISIBLE (cf. baril de poudre).
    private static final VoxelShape SHAPE = createCuboidShape(1, 0, 1, 15, 13, 15);

    public CannonBlock(Settings settings) { super(settings); }

    @Override protected MapCodec<? extends BlockWithEntity> getCodec() { return CODEC; }

    // rendu confié au CannonRenderer (BER) : le cube JSON ne s'affiche pas
    @Override protected BlockRenderType getRenderType(BlockState state) { return BlockRenderType.INVISIBLE; }

    @Override
    protected VoxelShape getOutlineShape(BlockState state, net.minecraft.world.BlockView world,
                                         BlockPos pos, net.minecraft.block.ShapeContext context) {
        return SHAPE;
    }

    @Override
    public net.minecraft.block.entity.BlockEntity createBlockEntity(BlockPos pos, BlockState state) {
        return new CannonBlockEntity(pos, state);
    }

    @Override
    public void onPlaced(World world, BlockPos pos, BlockState state,
                         net.minecraft.entity.LivingEntity placer, ItemStack stack) {
        super.onPlaced(world, pos, state, placer, stack);
        // pose : oriente le tube dans le dos du joueur (le canon regarde devant lui)
        if (!world.isClient && placer != null
                && world.getBlockEntity(pos) instanceof CannonBlockEntity be) {
            be.setYaw(MathHelper.wrapDegrees(placer.getYaw() + 180f));
        }
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player,
                                 BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        if (!(world.getBlockEntity(pos) instanceof CannonBlockEntity be)) return ActionResult.PASS;
        if (!(player instanceof ServerPlayerEntity pl)) return ActionResult.PASS;

        ItemStack hand = pl.getMainHandStack();

        // ── ⇧ + clic droit : GUI de soute ──────────────────────────────
        if (pl.isSneaking()) {
            Cannons.openGui(pl, pos);
            return ActionResult.SUCCESS;
        }

        // ── chargement rapide : munition ou poudre en main ─────────────
        int type = Cannons.typeOf(hand.getItem());
        if (type >= 0) {
            int put = be.addAmmo(type, hand.getCount());
            hand.decrement(put);
            pl.sendMessage(put > 0
                    ? net.minecraft.text.Text.translatable("harbor.cannon.msg.loaded", put,
                        net.minecraft.text.Text.translatable(Cannons.NAME_KEY[type]))
                    : net.minecraft.text.Text.translatable("harbor.cannon.msg.full"), true);
            if (put > 0) be.setSelected(type);
            return ActionResult.SUCCESS;
        }
        if (hand.isOf(Items.GUNPOWDER)) {
            int put = be.addPowder(hand.getCount());
            hand.decrement(put);
            pl.sendMessage(net.minecraft.text.Text.translatable("harbor.cannon.msg.powder",
                    put, be.powder()), true);
            return ActionResult.SUCCESS;
        }

        // ── main vide : poste de tir, puis FEU ─────────────────────────
        if (hand.isEmpty()) {
            if (Cannons.isManning(pl, pos)) {
                Cannons.fire(pl, be, pos);
                Cannons.sync(pl, pos, gg.echelon.harbor.network.CannonUiPayload.MODE_STATE);
            } else {
                Cannons.takePost(pl, pos);   // envoie déjà MODE_MAN_ON
            }
            return ActionResult.SUCCESS;
        }

        pl.sendMessage(net.minecraft.text.Text.translatable("harbor.cannon.msg.hint"), true);
        return ActionResult.SUCCESS;
    }
}
