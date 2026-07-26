package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import gg.echelon.harbor.HarborBlocks;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityTicker;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.SpawnEggItem;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * SPAWNER CUSTOM Harbor — alimente le système {@link gg.echelon.harbor.game.StackMobs}
 * (les spawns fusionnent donc en piles). Configuration par clic droit :
 *   • œuf de mob en main  → définit le type de mob spawné
 *   • main vide (accroupi) → cycle le nombre de piles entretenues (1→4)
 *   • main vide           → affiche la config courante
 */
public class StackSpawnerBlock extends BlockWithEntity {

    public static final MapCodec<StackSpawnerBlock> CODEC = createCodec(StackSpawnerBlock::new);

    public StackSpawnerBlock(Settings settings) { super(settings); }

    @Override protected MapCodec<? extends BlockWithEntity> getCodec() { return CODEC; }
    @Override protected BlockRenderType getRenderType(BlockState state) { return BlockRenderType.MODEL; }

    @Override
    public BlockEntity createBlockEntity(BlockPos pos, BlockState state) {
        return new StackSpawnerBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(World world, BlockState state,
                                                                  BlockEntityType<T> type) {
        if (world.isClient || type != HarborBlocks.STACK_SPAWNER_BE) return null;
        return (w, p, s, be) -> ((StackSpawnerBlockEntity) be).tickServer();
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player,
                                 BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        if (!(world.getBlockEntity(pos) instanceof StackSpawnerBlockEntity be)) return ActionResult.PASS;

        var main = player.getMainHandStack();
        if (main.getItem() instanceof SpawnEggItem egg) {
            EntityType<?> t = egg.getEntityType(main);
            if (t != null) {
                be.setMobId(Registries.ENTITY_TYPE.getId(t));
                player.sendMessage(Text.literal("§aSpawner réglé sur §f" + t.getName().getString()), true);
            }
            return ActionResult.CONSUME;
        }
        if (player.isSneaking() && main.isEmpty()) {
            be.cycleMaintain();
            player.sendMessage(Text.literal("§7Piles entretenues : §f" + be.maintain()), true);
            return ActionResult.CONSUME;
        }
        // main vide : état courant
        EntityType<?> cur = Registries.ENTITY_TYPE.get(be.mobId());
        player.sendMessage(Text.literal("§7Spawner : §f" + cur.getName().getString()
                + " §7×§f" + be.maintain() + " §7(cap " + be.cap() + ")"), true);
        return ActionResult.SUCCESS;
    }
}
