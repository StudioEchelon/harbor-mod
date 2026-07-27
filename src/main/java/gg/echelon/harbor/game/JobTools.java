package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.item.DrillItem;
import gg.echelon.harbor.item.FellingAxeItem;
import gg.echelon.harbor.item.HuntingHornItem;
import gg.echelon.harbor.item.ScytheItem;
import gg.echelon.harbor.item.TripleRodItem;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.AxeItem;
import net.minecraft.item.HoeItem;
import net.minecraft.recipe.Ingredient;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.PickaxeItem;
import net.minecraft.item.ToolMaterial;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.registry.tag.TagKey;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.Rarity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;

/**
 * OUTILS DE MÉTIER — les cinq items signature, un par profession.
 *
 * <table>
 *   <tr><th>item</th><th>métier</th><th>niv.</th><th>effet</th></tr>
 *   <tr><td>Foreuse</td><td>Mineur</td><td>15</td><td>3×3 perpendiculaire au regard</td></tr>
 *   <tr><td>Hache d'abattage</td><td>Bûcheron</td><td>15</td><td>arbre entier (≤150 bûches)</td></tr>
 *   <tr><td>Cor de chasse</td><td>Chasseur</td><td>15</td><td>marque les hostiles + Force</td></tr>
 *   <tr><td>Canne à trois hameçons</td><td>Pêcheur</td><td>15</td><td>3 bouchons en éventail</td></tr>
 *   <tr><td>Faux</td><td>Agriculteur</td><td>15</td><td>récolte + replante 3×3</td></tr>
 * </table>
 *
 * <p>Les outils de ZONE (foreuse, hache) travaillent depuis
 * {@link PlayerBlockBreakEvents#AFTER}. Les blocs supplémentaires sont cassés
 * par {@code World.breakBlock}, qui <b>ne redéclenche pas</b> l'événement :
 * aucune récursion possible, et l'XP est reprise en main par
 * {@link Jobs#onAreaBlockBroken} / {@link Jobs#addAreaXp} (25 %, plafond 24 par
 * coup). Un garde {@code ThreadLocal} protège quand même de toute réentrance.</p>
 */
public final class JobTools {

    public static Item DRILL;         // mineur
    public static Item FELLING_AXE;   // bûcheron
    public static Item HUNTING_HORN;  // chasseur
    public static Item TRIPLE_ROD;    // pêcheur
    public static Item SCYTHE;        // agriculteur

    /** bûches abattues au maximum en un coup (borne anti-freeze serveur). */
    private static final int FELL_CAP = 150;
    /** durabilité consommée par bloc SUPPLÉMENTAIRE de la foreuse. */
    private static final int DRILL_EXTRA_DAMAGE = 2;

    /** anti-réentrance (ceinture + bretelles). */
    private static final ThreadLocal<Boolean> BUSY = ThreadLocal.withInitial(() -> false);

    private JobTools() {}

    /** ToolMaterial des outils de métier : robustes, réparables à l'échelonium. */
    private record JobToolMaterial(int durability, float speed, float attackDamage,
                                   int enchantability, Item repair) implements ToolMaterial {
        @Override public int getDurability() { return durability; }
        @Override public float getMiningSpeedMultiplier() { return speed; }
        @Override public float getAttackDamage() { return attackDamage; }
        @Override public TagKey<Block> getInverseTag() { return BlockTags.INCORRECT_FOR_DIAMOND_TOOL; }
        @Override public int getEnchantability() { return enchantability; }
        @Override public Ingredient getRepairIngredient() { return Ingredient.ofItems(repair); }
    }

    public static void init() {
        ToolMaterial mat = new JobToolMaterial(1400, 8.5f, 3.0f, 18, HarborBlocks.ECHELONIUM);

        DRILL = Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, "drill"),
                new DrillItem(mat, new Item.Settings().rarity(Rarity.RARE)
                        .attributeModifiers(PickaxeItem.createAttributeModifiers(mat, 1.0f, -3.0f))));

        FELLING_AXE = Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, "felling_axe"),
                new FellingAxeItem(mat, new Item.Settings().rarity(Rarity.RARE)
                        .attributeModifiers(AxeItem.createAttributeModifiers(mat, 6.0f, -3.2f))));

        SCYTHE = Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, "scythe"),
                new ScytheItem(mat, new Item.Settings().rarity(Rarity.RARE)
                        .attributeModifiers(HoeItem.createAttributeModifiers(mat, -1.0f, -2.0f))));

        HUNTING_HORN = Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, "hunting_horn"),
                new HuntingHornItem(new Item.Settings().maxCount(1).maxDamage(192).rarity(Rarity.RARE)));

        TRIPLE_ROD = Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, "triple_rod"),
                new TripleRodItem(new Item.Settings().maxCount(1).maxDamage(320).rarity(Rarity.RARE)));

        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"))).register(entries -> {
            entries.add(DRILL);
            entries.add(FELLING_AXE);
            entries.add(HUNTING_HORN);
            entries.add(TRIPLE_ROD);
            entries.add(SCYTHE);
        });

        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, be) -> {
            if (world.isClient || BUSY.get()) return;
            if (!(player instanceof ServerPlayerEntity pl) || pl.isCreative()) return;
            if (pl.isSneaking()) return;                       // sneak = casse normale
            if (!(world instanceof ServerWorld sw)) return;
            ItemStack tool = pl.getMainHandStack();
            BUSY.set(true);
            try {
                if (tool.getItem() instanceof DrillItem) drill(sw, pl, pos, tool);
                else if (tool.getItem() instanceof FellingAxeItem && state.isIn(BlockTags.LOGS))
                    fell(sw, pl, pos, tool);
            } finally {
                BUSY.set(false);
            }
        });
    }

    // ═════════════════════════ FOREUSE : 3×3 ══════════════════════════════════

    /** casse les 8 voisins du plan perpendiculaire au regard. */
    private static void drill(ServerWorld sw, ServerPlayerEntity pl, BlockPos center, ItemStack tool) {
        Vec3d look = pl.getRotationVec(1f);
        Direction axis = Direction.getFacing(look.x, look.y, look.z);
        int raw = 0;
        for (int a = -1; a <= 1; a++) {
            for (int b = -1; b <= 1; b++) {
                if (a == 0 && b == 0) continue;
                BlockPos p = switch (axis.getAxis()) {
                    case Y -> center.add(a, 0, b);
                    case X -> center.add(0, a, b);
                    case Z -> center.add(a, b, 0);
                };
                if (tool.isEmpty()) return;                    // outil cassé en route
                raw += breakExtra(sw, pl, p, tool, DRILL_EXTRA_DAMAGE);
            }
        }
        Jobs.addAreaXp(pl, Jobs.Job.MINEUR, raw);
    }

    // ═════════════════════════ HACHE D'ABATTAGE ═══════════════════════════════

    /**
     * Vrai si la bûche visée appartient à un VRAI arbre : on remonte le tronc
     * puis on cherche du feuillage autour de sa cime. Sans ce garde, un coup de
     * hache dans une maison en rondins en effacerait 150 d'un coup — il y a de
     * vrais joueurs en prod.
     */
    private static boolean looksLikeTree(ServerWorld sw, BlockPos origin) {
        BlockPos.Mutable m = new BlockPos.Mutable();
        int top = origin.getY();
        for (int dy = 1; dy <= 32; dy++) {
            m.set(origin.getX(), origin.getY() + dy, origin.getZ());
            if (!sw.getBlockState(m).isIn(BlockTags.LOGS)) break;
            top = origin.getY() + dy;
        }
        for (int dx = -2; dx <= 2; dx++)
            for (int dy = -1; dy <= 3; dy++)
                for (int dz = -2; dz <= 2; dz++)
                    if (sw.getBlockState(m.set(origin.getX() + dx, top + dy, origin.getZ() + dz))
                            .isIn(BlockTags.LEAVES)) return true;
        return false;
    }

    /** flood-fill 3D sur les bûches CONNECTÉES, borné à {@link #FELL_CAP}. */
    private static void fell(ServerWorld sw, ServerPlayerEntity pl, BlockPos origin, ItemStack tool) {
        if (!looksLikeTree(sw, origin)) return;         // rondins de construction : coupe normale
        Set<BlockPos> seen = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        seen.add(origin);
        queue.add(origin);
        int raw = 0, felled = 0;

        while (!queue.isEmpty() && felled < FELL_CAP) {
            BlockPos cur = queue.poll();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) continue;
                        BlockPos p = cur.add(dx, dy, dz);
                        if (!seen.add(p)) continue;
                        if (!sw.getBlockState(p).isIn(BlockTags.LOGS)) continue;
                        if (felled >= FELL_CAP || tool.isEmpty()) continue;
                        raw += breakExtra(sw, pl, p, tool, 1);
                        felled++;
                        queue.add(p);
                    }
                }
            }
        }
        Jobs.addAreaXp(pl, Jobs.Job.BUCHERON, raw);
    }

    // ═════════════════════════ casse d'un bloc supplémentaire ═════════════════

    /**
     * Casse UN bloc supplémentaire : refuse l'incassable et les blocs à
     * inventaire, fait tomber le butin NORMAL via {@link Block#dropStacks}
     * (Fortune / Toucher de soie du talon appliqués), consomme la durabilité.
     *
     * @return l'XP brute du bloc (à sommer, jamais créditée telle quelle).
     */
    private static int breakExtra(ServerWorld sw, ServerPlayerEntity pl, BlockPos p,
                                  ItemStack tool, int damage) {
        BlockState st = sw.getBlockState(p);
        if (st.isAir()) return 0;
        if (!sw.getWorldBorder().contains(p)) return 0;
        if (st.getHardness(sw, p) < 0) return 0;               // bedrock, barrière, portail…
        if (st.getBlock() instanceof net.minecraft.block.FluidBlock) return 0;
        if (st.isToolRequired() && !tool.isSuitableFor(st)) return 0;
        BlockEntity be = sw.getBlockEntity(p);
        if (be != null) return 0;                              // jamais de coffre cassé par erreur

        int raw = Jobs.onAreaBlockBroken(pl, sw, p, st, be, tool);
        Block.dropStacks(st, sw, p, be, pl, tool);
        sw.breakBlock(p, false, pl);                           // drops déjà faits ci-dessus
        tool.damage(damage, pl, EquipmentSlot.MAINHAND);
        return raw;
    }
}
