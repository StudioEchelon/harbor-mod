package gg.echelon.harbor.item;

import gg.echelon.harbor.util.PlantGrowth;
import net.minecraft.block.BlockState;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemUsageContext;
import net.minecraft.item.tooltip.TooltipType;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.List;

/**
 * ARROSOIR — l'outil d'entretien du potager de raft.
 *
 * <ul>
 *   <li><b>Remplissage</b> : clic droit sur une source d'eau (bloc visé ou
 *       raycast dans le vide) → {@link #CAPACITY} charges d'un coup ;</li>
 *   <li><b>Arrosage</b> : clic droit sur une culture → 1 charge consommée,
 *       toutes les plantes du carré 3×3 (rayon {@value #RADIUS}, ±1 en
 *       hauteur) ont {@value #GROW_CHANCE_PCT} % de chance d'avancer d'un
 *       stade ;</li>
 *   <li>la barre de durabilité montre le niveau d'eau (comme la gourde).</li>
 * </ul>
 *
 * <p>Pas de gain net face à la poudre d'os : l'arrosoir est GRATUIT et couvre
 * une zone, mais il est aléatoire et il faut retourner à l'eau tous les
 * {@value #CAPACITY} usages.</p>
 */
public class WateringCanItem extends Item {

    /** charges d'un arrosoir plein. */
    public static final int CAPACITY = 8;
    /** rayon horizontal arrosé autour du bloc visé (1 → carré 3×3). */
    public static final int RADIUS = 1;
    /** chance qu'une plante donnée de la zone avance d'un stade. */
    public static final int GROW_CHANCE_PCT = 45;

    public WateringCanItem(Settings settings) { super(settings); }

    // ── état (NBT + barre de durabilité) ──────────────────────────────

    public static int charges(ItemStack stack) {
        NbtComponent nc = stack.get(DataComponentTypes.CUSTOM_DATA);
        return nc == null ? 0 : nc.copyNbt().getInt("water");
    }

    private static void setCharges(ItemStack stack, int n) {
        int v = Math.max(0, Math.min(CAPACITY, n));
        NbtCompound nbt = new NbtCompound();
        nbt.putInt("water", v);
        stack.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(nbt));
        stack.setDamage(CAPACITY - v);
    }

    // ── clic droit dans le vide : remplissage par raycast ──────────────

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (charges(stack) >= CAPACITY) return TypedActionResult.pass(stack);

        HitResult hit = user.raycast(5.0, 0f, true);   // includeFluids = true
        if (hit.getType() != HitResult.Type.BLOCK) return TypedActionResult.pass(stack);
        BlockPos pos = ((BlockHitResult) hit).getBlockPos();
        if (!world.getFluidState(pos).isIn(FluidTags.WATER)) return TypedActionResult.pass(stack);

        if (!world.isClient) fill(world, user, stack, pos);
        return TypedActionResult.success(stack, world.isClient);
    }

    // ── clic droit sur un bloc : eau = remplir, plante = arroser ───────

    @Override
    public ActionResult useOnBlock(ItemUsageContext ctx) {
        World world = ctx.getWorld();
        BlockPos pos = ctx.getBlockPos();
        ItemStack stack = ctx.getStack();
        PlayerEntity player = ctx.getPlayer();

        if (world.getFluidState(pos).isIn(FluidTags.WATER)) {
            if (charges(stack) >= CAPACITY) return ActionResult.PASS;
            if (!world.isClient) fill(world, player, stack, pos);
            return ActionResult.success(world.isClient);
        }

        if (world.isClient) return ActionResult.SUCCESS;
        if (charges(stack) <= 0) {
            if (player != null) {
                player.sendMessage(Text.literal("§7💧 Arrosoir vide — remplis-le sur de l'eau."), true);
            }
            return ActionResult.CONSUME;
        }

        ServerWorld sw = (ServerWorld) world;
        int grown = 0, seen = 0;
        for (int dx = -RADIUS; dx <= RADIUS; dx++) {
            for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                for (int dy = -1; dy <= 1; dy++) {
                    BlockPos p = pos.add(dx, dy, dz);
                    BlockState st = sw.getBlockState(p);
                    if (!PlantGrowth.isCrop(st)) continue;
                    seen++;
                    if (sw.random.nextInt(100) >= GROW_CHANCE_PCT) continue;
                    if (PlantGrowth.push(sw, p, st)) grown++;
                }
            }
        }

        if (seen == 0) {
            if (player != null) {
                player.sendMessage(Text.literal("§7💧 Rien à arroser ici."), true);
            }
            return ActionResult.CONSUME;   // pas de gâchis d'eau sur du caillou
        }

        setCharges(stack, charges(stack) - 1);
        rainOn(sw, pos);
        sw.playSound(null, pos, SoundEvents.WEATHER_RAIN, SoundCategory.BLOCKS, 0.45f, 1.5f);
        if (grown > 0) {
            sw.playSound(null, pos, SoundEvents.ITEM_BONE_MEAL_USE, SoundCategory.BLOCKS, 0.6f, 1.25f);
        }
        if (player != null) {
            player.sendMessage(Text.literal("§b💧 §fArrosé §7— §a" + grown + "§7/§f" + seen
                    + " §7plante(s) ont poussé §8(" + charges(stack) + "/" + CAPACITY + ")"), true);
        }
        return ActionResult.CONSUME;
    }

    // ── détails ───────────────────────────────────────────────────────

    private void fill(World world, PlayerEntity player, ItemStack stack, BlockPos source) {
        setCharges(stack, CAPACITY);
        world.playSound(null, source, SoundEvents.ITEM_BUCKET_FILL, SoundCategory.PLAYERS, 0.8f, 1.15f);
        if (world instanceof ServerWorld sw) {
            sw.spawnParticles(ParticleTypes.SPLASH,
                    source.getX() + 0.5, source.getY() + 1.0, source.getZ() + 0.5,
                    12, 0.3, 0.15, 0.3, 0.05);
        }
        if (player != null) {
            player.sendMessage(Text.literal("§b💧 Arrosoir rempli §8(" + CAPACITY + "/" + CAPACITY + ")"), true);
        }
    }

    /** petite averse de gouttes au-dessus de la zone arrosée. */
    private static void rainOn(ServerWorld sw, BlockPos pos) {
        for (int dx = -RADIUS; dx <= RADIUS; dx++) {
            for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                sw.spawnParticles(ParticleTypes.FALLING_WATER,
                        pos.getX() + 0.5 + dx, pos.getY() + 1.15, pos.getZ() + 0.5 + dz,
                        3, 0.28, 0.1, 0.28, 0.0);
            }
        }
        sw.spawnParticles(ParticleTypes.SPLASH,
                pos.getX() + 0.5, pos.getY() + 1.05, pos.getZ() + 0.5,
                8, 0.5, 0.05, 0.5, 0.02);
    }

    @Override
    public void appendTooltip(ItemStack stack, TooltipContext context, List<Text> tooltip, TooltipType type) {
        tooltip.add(Text.literal("§7Eau : §b" + charges(stack) + "§7/" + CAPACITY));
        tooltip.add(Text.literal("§8Clic droit sur l'eau : remplir"));
        tooltip.add(Text.literal("§8Clic droit sur une culture : arrose le 3×3"));
    }
}
