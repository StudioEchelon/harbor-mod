package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.entity.CannonballEntity;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.World;

/**
 * CANON DE BORD (Sea of Thieves), rendu 3D (mesh pirate) via CannonRenderer :
 * le cube JSON est INVISIBLE, un CannonBlockEntity porte l'orientation.
 *
 * Boucle d'usage, tout côté serveur :
 *  • Pose                              → orienté vers le regard du joueur (yaw fin).
 *  • Clic droit main vide              → tourne le canon d'un petit pas (15°),
 *                                        accroupi = pas fin inverse (-5°) pour affiner.
 *  • Clic droit main vide + regard bas → réglage de l'inclinaison (pitch).
 *  • Clic droit avec POUDRE À CANON    → charge + tire : BOUM, boulet en arc
 *                                        balistique DANS L'ANGLE EXACT (yaw+pitch).
 *
 * Orientation FINE (float yaw 0-360 + float pitch) persistée dans le BE.
 * Recharge 3 s (cooldown item canon, par joueur).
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
                         net.minecraft.entity.LivingEntity placer, net.minecraft.item.ItemStack stack) {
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
        ServerWorld sw = (ServerWorld) world;

        boolean emptyHand = player.getMainHandStack().isEmpty();

        // ── main vide : on manœuvre le canon (pivoter finement / incliner) ──
        if (emptyHand) {
            // regard vers le bas prononcé → on règle l'inclinaison ; sinon on tourne
            if (player.getPitch() > 35f) {
                float step = player.isSneaking() ? -3f : 3f;
                be.tiltBy(step);
                player.sendMessage(Text.literal(String.format("§7Inclinaison : §e%.0f°", be.getPitch())), true);
            } else {
                // pas fin : 15° normal, 5° inverse accroupi (affinage)
                float step = player.isSneaking() ? -5f : 15f;
                be.rotateBy(step);
                player.sendMessage(Text.literal(String.format("§7Cap : §f%.0f°", be.getYaw())), true);
            }
            Vec3d c = Vec3d.ofCenter(pos, 0.7);
            sw.spawnParticles(ParticleTypes.CRIT, c.x, c.y, c.z, 5, 0.25, 0.1, 0.25, 0.02);
            world.playSound(null, pos, SoundEvents.BLOCK_LANTERN_PLACE, SoundCategory.BLOCKS, 0.7f, 0.8f);
            return ActionResult.SUCCESS;
        }

        // ── munition : 1 poudre à canon ────────────────────────────────────
        int slot = player.getInventory().getSlotWithStack(new net.minecraft.item.ItemStack(Items.GUNPOWDER));
        if (slot < 0 && !player.isCreative()) {
            player.sendMessage(Text.literal("§7Il faut de la §fpoudre à canon§7 pour tirer (ou main vide pour viser)."), true);
            return ActionResult.SUCCESS;
        }
        if (player.getItemCooldownManager().isCoolingDown(gg.echelon.harbor.HarborBlocks.CANNON_ITEM)) {
            return ActionResult.SUCCESS;
        }
        if (!player.isCreative()) player.getInventory().getStack(slot).decrement(1);
        player.getItemCooldownManager().set(gg.echelon.harbor.HarborBlocks.CANNON_ITEM, 60);

        // direction EXACTE depuis le yaw/pitch du canon (pas cardinal)
        float yawRad = be.getYaw() * MathHelper.RADIANS_PER_DEGREE;
        float pitchRad = be.getPitch() * MathHelper.RADIANS_PER_DEGREE;
        double dx = -MathHelper.sin(yawRad);
        double dz = MathHelper.cos(yawRad);
        double cosP = MathHelper.cos(pitchRad);
        double sinP = MathHelper.sin(pitchRad);
        // tir LOURD : vélocité forte, composante verticale selon l'inclinaison
        double power = 1.7;
        double vx = dx * cosP * power;
        double vz = dz * cosP * power;
        double vy = sinP * power;

        Vec3d muzzle = Vec3d.ofCenter(pos).add(dx * 0.9, 0.45 + sinP * 0.6, dz * 0.9);
        CannonballEntity ball = new CannonballEntity(Harbor.CANNONBALL, world);
        ball.setOwner(player);
        ball.setPosition(muzzle);
        ball.setVelocity(vx, vy, vz);
        world.spawnEntity(ball);

        // flash + fumée à la bouche
        sw.spawnParticles(ParticleTypes.LARGE_SMOKE, muzzle.x, muzzle.y, muzzle.z, 16, 0.25, 0.2, 0.25, 0.05);
        sw.spawnParticles(ParticleTypes.FLAME, muzzle.x, muzzle.y, muzzle.z, 8, 0.12, 0.12, 0.12, 0.06);
        sw.spawnParticles(ParticleTypes.FLASH, muzzle.x, muzzle.y, muzzle.z, 1, 0, 0, 0, 0);
        world.playSound(null, pos, SoundEvents.ENTITY_GENERIC_EXPLODE.value(), SoundCategory.BLOCKS, 1.3f, 0.7f);
        world.playSound(null, pos, SoundEvents.BLOCK_PISTON_EXTEND, SoundCategory.BLOCKS, 1f, 0.4f);
        return ActionResult.SUCCESS;
    }
}
