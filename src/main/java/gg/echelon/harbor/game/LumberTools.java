package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.item.JobGatedItem;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.AxeItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.item.PickaxeItem;
import net.minecraft.item.ToolMaterial;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.recipe.Ingredient;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.registry.tag.TagKey;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.Rarity;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import java.util.List;

/**
 * OUTILS DE BÛCHERON — cinq outils de coupe « Sea of Thieves », chacun avec une
 * MÉCANIQUE propre (aucun n'est une simple hache aux meilleures stats).
 *
 * <table>
 *   <tr><th>outil</th><th>niv.</th><th>mécanique</th></tr>
 *   <tr><td>Serpe des mangroves</td><td>8</td>
 *       <td>fauche le feuillage en 5×5×3, pousses et bâtons garantis</td></tr>
 *   <tr><td>Hache d'abordage</td><td>10</td>
 *       <td>clic droit : grappin vers un arbre ≤20 blocs, décime la cime</td></tr>
 *   <tr><td>Hachette du charpentier</td><td>12</td>
 *       <td>les bûches tombent en PLANCHES (×4), pas en rondins</td></tr>
 *   <tr><td>Scie de gabier</td><td>15</td>
 *       <td>clic droit : coupe à distance (≤7 blocs), butin attiré à soi</td></tr>
 *   <tr><td>Hache-ancre</td><td>20</td>
 *       <td>fend aussi la pierre, perce 2 blocs derrière — mais alourdit</td></tr>
 * </table>
 *
 * <p><b>Aucun recouvrement avec l'existant</b> : la Hache d'abattage
 * ({@code JobTools}) reste la seule à abattre un arbre entier d'un coup, la
 * Foreuse la seule en 3×3 minier, la Faux la seule à replanter. Ici on joue sur
 * la <i>nature du butin</i> (planches), la <i>portée</i> (scie, grappin), la
 * <i>matière</i> (pierre) et la <i>cible</i> (feuillage).</p>
 *
 * <p><b>Verrouillage</b> — les cinq implémentent {@link JobGatedItem} avec un
 * palier de Bûcheron différent : le {@code SlotJobGateMixin} bloque déjà le
 * retrait du résultat de craft, et chaque outil revérifie à l'usage (filet pour
 * {@code /give}, échange, caisse…). Les crafts restent chers en plus du niveau.</p>
 *
 * <p><b>Sécurité serveur</b> — mêmes garde-fous que {@code JobTools} : garde de
 * réentrance, jamais de bloc à inventaire cassé, jamais de bloc incassable,
 * bornes dures sur toutes les zones, respect du bord de monde, et l'XP passe
 * par {@link Jobs#onAreaBlockBroken} qui neutralise les blocs POSÉS par un
 * joueur (pas de ferme à XP « je pose, je casse »).</p>
 */
public final class LumberTools {

    public static Item MANGROVE_BILLHOOK;   // serpe des mangroves
    public static Item BOARDING_AXE;        // hache d'abordage
    public static Item CARPENTER_HATCHET;   // hachette du charpentier
    public static Item RIGGER_SAW;          // scie de gabier
    public static Item ANCHOR_AXE;          // hache-ancre

    /** portée du grappin de la hache d'abordage, en blocs. */
    private static final double GRAPPLE_RANGE = 20.0;
    /** portée de coupe de la scie de gabier, en blocs. */
    private static final double SAW_RANGE = 7.0;
    /** blocs de feuillage fauchés au maximum d'un coup de serpe. */
    private static final int BILLHOOK_CAP = 60;
    /** bûches emportées au maximum par un grappin d'abordage. */
    private static final int GRAPPLE_LOGS = 5;

    /** anti-réentrance : nos casses ne doivent pas se rappeler entre elles. */
    private static final ThreadLocal<Boolean> BUSY = ThreadLocal.withInitial(() -> false);

    private LumberTools() {}

    // ═══════════════════════ matériaux ════════════════════════════════════════

    /** matériau commun : réparable à l'échelonium, comme les outils de métier. */
    private record LumberMaterial(int durability, float speed, float attackDamage,
                                  int enchantability, Item repair) implements ToolMaterial {
        @Override public int getDurability() { return durability; }
        @Override public float getMiningSpeedMultiplier() { return speed; }
        @Override public float getAttackDamage() { return attackDamage; }
        @Override public TagKey<Block> getInverseTag() { return BlockTags.INCORRECT_FOR_DIAMOND_TOOL; }
        @Override public int getEnchantability() { return enchantability; }
        @Override public Ingredient getRepairIngredient() { return Ingredient.ofItems(repair); }
    }

    // ═══════════════════════ items ════════════════════════════════════════════

    /**
     * SERPE DES MANGROVES — niveau 8. Fauche le feuillage (feuilles, lianes,
     * mousse, champignons de mangrove) en 5×5×3 autour du bloc cassé, avec
     * pousses et bâtons GARANTIS : la serpe transforme une corvée de canopée en
     * récolte utile. Ne touche jamais au bois : ce n'est pas une hache.
     */
    public static class BillhookItem extends AxeItem implements JobGatedItem {
        public BillhookItem(ToolMaterial m, Settings s) { super(m, s); }
        @Override public Jobs.Job job() { return Jobs.Job.BUCHERON; }
        @Override public int reqLevel() { return 8; }
        @Override public boolean canMine(BlockState st, World w, BlockPos p, PlayerEntity miner) {
            return JobGatedItem.check(miner, this) && super.canMine(st, w, p, miner);
        }
        /** le feuillage se fauche à pleine vitesse, comme des cisailles. */
        @Override public float getMiningSpeed(ItemStack stack, BlockState state) {
            return isFoliage(state) ? 12.0f : super.getMiningSpeed(stack, state);
        }
    }

    /**
     * HACHE D'ABORDAGE — niveau 10. Clic droit sur un tronc à 20 blocs : la
     * hache part au bout de sa corde, TRACTE le bûcheron jusqu'à l'arbre et
     * emporte la cime au passage ({@link #GRAPPLE_LOGS} bûches, directement
     * dans l'inventaire). Monter dans la canopée sans échafaudage, à la
     * pirate. Coûteux en durabilité, et 2 s de récupération.
     */
    public static class BoardingAxeItem extends AxeItem implements JobGatedItem {
        public BoardingAxeItem(ToolMaterial m, Settings s) { super(m, s); }
        @Override public Jobs.Job job() { return Jobs.Job.BUCHERON; }
        @Override public int reqLevel() { return 10; }
        @Override public boolean canMine(BlockState st, World w, BlockPos p, PlayerEntity miner) {
            return JobGatedItem.check(miner, this) && super.canMine(st, w, p, miner);
        }
        @Override public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
            ItemStack stack = user.getStackInHand(hand);
            if (world.isClient) return TypedActionResult.success(stack);
            if (!JobGatedItem.check(user, this)) return TypedActionResult.fail(stack);
            if (!(user instanceof ServerPlayerEntity pl) || !(world instanceof ServerWorld sw)) {
                return TypedActionResult.pass(stack);
            }
            return grapple(sw, pl, stack) ? TypedActionResult.success(stack)
                    : TypedActionResult.fail(stack);
        }
    }

    /**
     * HACHETTE DU CHARPENTIER — niveau 12. La bûche n'atterrit jamais dans le
     * sac : elle sort déjà DÉBITÉE en 4 planches de son essence (et un bâton
     * une fois sur trois). Le charpentier de bord n'a pas d'établi sur un
     * radeau. Le sciage passif du métier continue de s'appliquer.
     */
    public static class CarpenterHatchetItem extends AxeItem implements JobGatedItem {
        public CarpenterHatchetItem(ToolMaterial m, Settings s) { super(m, s); }
        @Override public Jobs.Job job() { return Jobs.Job.BUCHERON; }
        @Override public int reqLevel() { return 12; }
        @Override public boolean canMine(BlockState st, World w, BlockPos p, PlayerEntity miner) {
            return JobGatedItem.check(miner, this) && super.canMine(st, w, p, miner);
        }
    }

    /**
     * SCIE DE GABIER — niveau 15. Clic droit : coupe à {@link #SAW_RANGE}
     * blocs, sans bouger ni grimper — le gabier scie depuis les haubans. Le
     * butin est attiré directement dans l'inventaire (une bûche coupée en haut
     * d'un arbre ne tombe plus au sol pour rouler dans l'eau).
     */
    public static class RiggerSawItem extends AxeItem implements JobGatedItem {
        public RiggerSawItem(ToolMaterial m, Settings s) { super(m, s); }
        @Override public Jobs.Job job() { return Jobs.Job.BUCHERON; }
        @Override public int reqLevel() { return 15; }
        @Override public boolean canMine(BlockState st, World w, BlockPos p, PlayerEntity miner) {
            return JobGatedItem.check(miner, this) && super.canMine(st, w, p, miner);
        }
        @Override public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
            ItemStack stack = user.getStackInHand(hand);
            if (world.isClient) return TypedActionResult.success(stack);
            if (!JobGatedItem.check(user, this)) return TypedActionResult.fail(stack);
            if (!(user instanceof ServerPlayerEntity pl) || !(world instanceof ServerWorld sw)) {
                return TypedActionResult.pass(stack);
            }
            return sawAtRange(sw, pl, stack) ? TypedActionResult.success(stack)
                    : TypedActionResult.fail(stack);
        }
    }

    /**
     * HACHE-ANCRE — niveau 20. Une ancre emmanchée : elle FEND la pierre aussi
     * bien que le bois (butin de pioche compris, minerais inclus) et enfonce
     * son tranchant 2 blocs plus loin dans l'alignement du regard. Le poids se
     * paie : Lenteur tant qu'on la tient en main.
     *
     * <p>Techniquement une {@code PickaxeItem} — c'est ce qui donne le butin
     * correct sur la pierre et les minerais — dont on relève la vitesse sur les
     * blocs de hache pour qu'elle reste une vraie hache.</p>
     */
    public static class AnchorAxeItem extends PickaxeItem implements JobGatedItem {
        public AnchorAxeItem(ToolMaterial m, Settings s) { super(m, s); }
        @Override public Jobs.Job job() { return Jobs.Job.BUCHERON; }
        @Override public int reqLevel() { return 20; }
        @Override public boolean canMine(BlockState st, World w, BlockPos p, PlayerEntity miner) {
            return JobGatedItem.check(miner, this) && super.canMine(st, w, p, miner);
        }
        @Override public float getMiningSpeed(ItemStack stack, BlockState state) {
            return state.isIn(BlockTags.AXE_MINEABLE)
                    ? getMaterial().getMiningSpeedMultiplier()
                    : super.getMiningSpeed(stack, state);
        }
        /** le poids de l'ancre : Lenteur I tant que l'outil est en main. */
        @Override
        public void inventoryTick(ItemStack stack, World world, Entity entity, int slot, boolean selected) {
            if (world.isClient || !selected || !(entity instanceof ServerPlayerEntity pl)) return;
            if (pl.isCreative() || world.getTime() % 20 != 0) return;
            pl.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOWNESS, 45, 0, true, false, false));
        }
    }

    // ═══════════════════════ enregistrement ═══════════════════════════════════

    public static void init() {
        // deux matériaux : les outils de finesse (serpe, scie) sont vifs et
        // fragiles, les outils de force (abordage, ancre) lourds et endurants.
        ToolMaterial fine = new LumberMaterial(900, 9.5f, 2.0f, 20, HarborBlocks.ECHELONIUM);
        ToolMaterial heavy = new LumberMaterial(1800, 7.5f, 5.0f, 14, HarborBlocks.ECHELONIUM);

        MANGROVE_BILLHOOK = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "mangrove_billhook"),
                new BillhookItem(fine, new Item.Settings().rarity(Rarity.UNCOMMON)
                        .attributeModifiers(AxeItem.createAttributeModifiers(fine, 3.0f, -2.4f))));

        BOARDING_AXE = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "boarding_axe"),
                new BoardingAxeItem(heavy, new Item.Settings().rarity(Rarity.RARE)
                        .attributeModifiers(AxeItem.createAttributeModifiers(heavy, 6.0f, -3.0f))));

        CARPENTER_HATCHET = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "carpenter_hatchet"),
                new CarpenterHatchetItem(fine, new Item.Settings().rarity(Rarity.RARE)
                        .attributeModifiers(AxeItem.createAttributeModifiers(fine, 4.0f, -2.8f))));

        RIGGER_SAW = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "rigger_saw"),
                new RiggerSawItem(fine, new Item.Settings().rarity(Rarity.RARE)
                        .attributeModifiers(AxeItem.createAttributeModifiers(fine, 3.0f, -2.6f))));

        ANCHOR_AXE = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "anchor_axe"),
                new AnchorAxeItem(heavy, new Item.Settings().rarity(Rarity.EPIC)
                        .attributeModifiers(PickaxeItem.createAttributeModifiers(heavy, 7.0f, -3.2f))));

        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"))).register(entries -> {
            entries.add(MANGROVE_BILLHOOK);
            entries.add(BOARDING_AXE);
            entries.add(CARPENTER_HATCHET);
            entries.add(RIGGER_SAW);
            entries.add(ANCHOR_AXE);
        });

        // ── HACHETTE : le drop est SUBSTITUÉ, donc on annule la casse vanilla
        // et on la rejoue nous-mêmes. BEFORE est le seul point où c'est encore
        // possible : en AFTER, la bûche est déjà tombée au sol.
        PlayerBlockBreakEvents.BEFORE.register((world, player, pos, state, be) -> {
            if (world.isClient || BUSY.get()) return true;
            if (!(player instanceof ServerPlayerEntity pl) || pl.isCreative()) return true;
            if (!(world instanceof ServerWorld sw)) return true;
            if (pl.isSneaking()) return true;                       // sneak = coupe normale
            ItemStack tool = pl.getMainHandStack();
            if (!(tool.getItem() instanceof CarpenterHatchetItem)) return true;
            if (!state.isIn(BlockTags.LOGS)) return true;
            BUSY.set(true);
            try {
                plankify(sw, pl, pos, state, be, tool);
            } finally {
                BUSY.set(false);
            }
            return false;                                           // vanilla ne rejoue rien
        });

        // ── SERPE (zone de feuillage) et HACHE-ANCRE (perçage) travaillent
        // APRÈS coup : leurs blocs supplémentaires passent par world.breakBlock,
        // qui ne redéclenche PAS l'événement — aucune récursion possible.
        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, be) -> {
            if (world.isClient || BUSY.get()) return;
            if (!(player instanceof ServerPlayerEntity pl) || pl.isCreative()) return;
            if (!(world instanceof ServerWorld sw)) return;
            if (pl.isSneaking()) return;
            ItemStack tool = pl.getMainHandStack();
            BUSY.set(true);
            try {
                if (tool.getItem() instanceof BillhookItem && isFoliage(state)) {
                    scytheFoliage(sw, pl, pos, tool);
                } else if (tool.getItem() instanceof AnchorAxeItem) {
                    cleave(sw, pl, pos, state, tool);
                }
            } finally {
                BUSY.set(false);
            }
        });
    }

    // ═══════════════════════ mécaniques ═══════════════════════════════════════

    /** feuillage au sens de la serpe : jamais du bois, jamais un bloc solide utile. */
    private static boolean isFoliage(BlockState st) {
        return st.isIn(BlockTags.LEAVES)
                || st.isOf(Blocks.VINE) || st.isOf(Blocks.GLOW_LICHEN)
                || st.isOf(Blocks.MANGROVE_ROOTS) || st.isOf(Blocks.MOSS_CARPET)
                || st.isOf(Blocks.HANGING_ROOTS) || st.isOf(Blocks.MOSS_BLOCK)
                || st.isOf(Blocks.BIG_DRIPLEAF) || st.isOf(Blocks.SMALL_DRIPLEAF)
                || st.isOf(Blocks.CAVE_VINES) || st.isOf(Blocks.CAVE_VINES_PLANT)
                || st.isOf(Blocks.TWISTING_VINES) || st.isOf(Blocks.TWISTING_VINES_PLANT)
                || st.isOf(Blocks.WEEPING_VINES) || st.isOf(Blocks.WEEPING_VINES_PLANT);
    }

    /**
     * SERPE — fauche le feuillage connecté dans une boîte 5×5×3 centrée sur le
     * bloc cassé. Butin garanti en plus du butin normal : les feuilles ne
     * rendent plus « rien » neuf fois sur dix.
     */
    private static void scytheFoliage(ServerWorld sw, ServerPlayerEntity pl, BlockPos origin, ItemStack tool) {
        int cut = 0;
        for (int dx = -2; dx <= 2 && cut < BILLHOOK_CAP; dx++) {
            for (int dz = -2; dz <= 2 && cut < BILLHOOK_CAP; dz++) {
                for (int dy = -1; dy <= 1 && cut < BILLHOOK_CAP; dy++) {
                    if (dx == 0 && dy == 0 && dz == 0) continue;
                    if (tool.isEmpty()) return;
                    BlockPos p = origin.add(dx, dy, dz);
                    BlockState st = sw.getBlockState(p);
                    if (!isFoliage(st)) continue;
                    if (!sw.getWorldBorder().contains(p)) continue;
                    Block.dropStacks(st, sw, p, null, pl, tool);
                    sw.breakBlock(p, false, pl);
                    cut++;
                    // 1 point de durabilité tous les 4 blocs : la serpe est
                    // faite pour ça, elle ne doit pas fondre en une haie.
                    if (cut % 4 == 0) tool.damage(1, pl, EquipmentSlot.MAINHAND);
                }
            }
        }
        if (cut == 0) return;
        // Récolte utile GARANTIE : c'est TOUTE la récompense de la serpe.
        // Volontairement AUCUNE XP de métier ici — le feuillage repousse tout
        // seul à partir d'une pousse, une XP de zone sur les feuilles ouvrirait
        // une ferme à niveaux en boucle fermée.
        giveOrDrop(sw, pl, new ItemStack(Items.MANGROVE_PROPAGULE, 1 + cut / 20));
        giveOrDrop(sw, pl, new ItemStack(Items.STICK, 1 + cut / 8));
        sw.playSound(null, origin, SoundEvents.BLOCK_AZALEA_LEAVES_BREAK, SoundCategory.BLOCKS, 0.9f, 1.2f);
        sw.spawnParticles(ParticleTypes.HAPPY_VILLAGER, origin.getX() + 0.5, origin.getY() + 0.5,
                origin.getZ() + 0.5, 8, 1.2, 0.8, 1.2, 0.02);
    }

    /**
     * HACHETTE — la bûche sort en planches. On casse nous-mêmes (l'événement a
     * été annulé), on crédite l'XP via {@link Jobs#onAreaBlockBroken} — qui
     * neutralise les blocs posés par un joueur et applique le sciage passif —
     * puis on remplace le butin.
     */
    private static void plankify(ServerWorld sw, ServerPlayerEntity pl, BlockPos pos,
                                 BlockState state, net.minecraft.block.entity.BlockEntity be, ItemStack tool) {
        int raw = Jobs.onAreaBlockBroken(pl, sw, pos, state, be, tool);
        sw.removeBlock(pos, false);
        Block planks = planksOf(state.getBlock());
        // 4 planches = exactement le rendement de l'établi : la hachette fait
        // gagner un aller-retour, pas de la matière.
        Block.dropStack(sw, pos, new ItemStack(planks, 4));
        if (sw.random.nextFloat() < 0.34f) Block.dropStack(sw, pos, new ItemStack(Items.STICK, 2));
        tool.damage(1, pl, EquipmentSlot.MAINHAND);
        sw.playSound(null, pos, SoundEvents.ITEM_AXE_STRIP, SoundCategory.BLOCKS, 0.8f, 1.1f);
        sw.spawnParticles(ParticleTypes.WAX_OFF, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                10, 0.3, 0.3, 0.3, 0.02);
        if (raw > 0) Jobs.addXp(pl, Jobs.Job.BUCHERON, raw);
    }

    /**
     * Planches correspondant à une bûche, par convention de nommage du registre
     * ({@code *_log}, {@code *_stem}, {@code *_wood}, {@code *_hyphae}, avec ou
     * sans préfixe {@code stripped_}). Marche donc aussi pour les essences
     * ajoutées par le mod ou par un datapack ; chêne par défaut si l'essence
     * n'a pas de planches déclarées.
     */
    private static Block planksOf(Block log) {
        Identifier id = Registries.BLOCK.getId(log);
        String path = id.getPath();
        if (path.startsWith("stripped_")) path = path.substring("stripped_".length());
        for (String suffix : new String[]{"_log", "_stem", "_wood", "_hyphae"}) {
            if (path.endsWith(suffix)) {
                path = path.substring(0, path.length() - suffix.length());
                break;
            }
        }
        Identifier plankId = Identifier.of(id.getNamespace(), path + "_planks");
        Block planks = Registries.BLOCK.containsId(plankId) ? Registries.BLOCK.get(plankId) : null;
        return planks == null || planks == Blocks.AIR ? Blocks.OAK_PLANKS : planks;
    }

    /**
     * HACHE-ANCRE — enfonce le tranchant 2 blocs plus loin dans l'alignement du
     * regard. Un seul axe, jamais de zone : l'ancre perce, elle ne creuse pas.
     */
    private static void cleave(ServerWorld sw, ServerPlayerEntity pl, BlockPos origin,
                               BlockState broken, ItemStack tool) {
        Vec3d look = pl.getRotationVec(1f);
        Direction dir = Direction.getFacing(look.x, look.y, look.z);
        int raw = 0, pierced = 0;
        for (int i = 1; i <= 2; i++) {
            if (tool.isEmpty()) break;
            BlockPos p = origin.offset(dir, i);
            int got = breakExtra(sw, pl, p, tool, 2);
            if (got < 0) break;                 // bloc refusé : on n'insiste pas plus loin
            raw += got;
            pierced++;
        }
        if (pierced == 0) return;
        sw.playSound(null, origin, SoundEvents.BLOCK_ANVIL_LAND, SoundCategory.BLOCKS, 0.35f, 1.7f);
        // le métier crédité se lit sur le bloc D'ORIGINE : à ce stade la
        // position est déjà de l'air, la relire donnerait toujours « mineur ».
        Jobs.addAreaXp(pl, broken.isIn(BlockTags.LOGS) ? Jobs.Job.BUCHERON : Jobs.Job.MINEUR, raw);
    }

    /**
     * SCIE DE GABIER — coupe le bloc visé jusqu'à {@link #SAW_RANGE} blocs
     * (bûche ou feuillage uniquement) et fait venir le butin à soi.
     */
    private static boolean sawAtRange(ServerWorld sw, ServerPlayerEntity pl, ItemStack tool) {
        BlockPos target = lookedAt(pl, SAW_RANGE, true);
        if (target == null) {
            pl.sendMessage(Text.literal("§7🪚 Vise une bûche ou du feuillage à portée."), true);
            return false;
        }
        BlockState st = sw.getBlockState(target);
        int raw = Jobs.onAreaBlockBroken(pl, sw, target, st, null, tool);
        List<ItemStack> drops = Block.getDroppedStacks(st, sw, target, null, pl, tool);
        sw.breakBlock(target, false, pl);
        for (ItemStack drop : drops) giveOrDrop(sw, pl, drop);
        tool.damage(1, pl, EquipmentSlot.MAINHAND);
        pl.getItemCooldownManager().set(tool.getItem(), 6);
        // le trait de scie : ligne de particules du joueur jusqu'à la coupe
        Vec3d from = pl.getEyePos();
        Vec3d to = Vec3d.ofCenter(target);
        for (int i = 1; i <= 10; i++) {
            Vec3d p = from.lerp(to, i / 10.0);
            sw.spawnParticles(ParticleTypes.CRIT, p.x, p.y, p.z, 1, 0, 0, 0, 0);
        }
        sw.playSound(null, target, SoundEvents.ITEM_AXE_SCRAPE, SoundCategory.BLOCKS, 0.9f, 1.3f);
        if (raw > 0) Jobs.addXp(pl, Jobs.Job.BUCHERON, raw);
        return true;
    }

    /**
     * HACHE D'ABORDAGE — grappin : la hache mord dans un tronc à
     * {@link #GRAPPLE_RANGE} blocs, tracte le bûcheron et emporte la cime.
     */
    private static boolean grapple(ServerWorld sw, ServerPlayerEntity pl, ItemStack tool) {
        BlockPos hit = lookedAt(pl, GRAPPLE_RANGE, false);
        if (hit == null || !sw.getBlockState(hit).isIn(BlockTags.LOGS)) {
            pl.sendMessage(Text.literal("§7🪝 Vise un tronc — la corde n'a rien à mordre."), true);
            return false;
        }
        // la cime : on remonte le tronc, on coupe les dernières bûches
        BlockPos top = hit;
        for (int dy = 1; dy <= 24; dy++) {
            BlockPos up = hit.up(dy);
            if (!sw.getBlockState(up).isIn(BlockTags.LOGS)) break;
            top = up;
        }
        int raw = 0, cut = 0;
        for (int i = 0; i < GRAPPLE_LOGS; i++) {
            BlockPos p = top.down(i);
            BlockState st = sw.getBlockState(p);
            if (!st.isIn(BlockTags.LOGS)) break;
            raw += Math.max(0, Jobs.onAreaBlockBroken(pl, sw, p, st, null, tool));
            for (ItemStack drop : Block.getDroppedStacks(st, sw, p, null, pl, tool)) {
                giveOrDrop(sw, pl, drop);
            }
            sw.breakBlock(p, false, pl);
            cut++;
        }

        // TRACTION : impulsion vers le point d'ancrage, plafonnée pour rester un
        // outil de canopée et pas un grappin de déplacement longue distance.
        Vec3d dir = Vec3d.ofCenter(hit).subtract(pl.getPos());
        double len = Math.max(1.0, dir.length());
        Vec3d pull = dir.normalize().multiply(Math.min(1.15, 0.35 + len * 0.05));
        pl.setVelocity(pull.x, Math.max(0.42, pull.y + 0.30), pull.z);
        pl.velocityModified = true;
        pl.fallDistance = 0f;

        tool.damage(5, pl, EquipmentSlot.MAINHAND);
        pl.getItemCooldownManager().set(tool.getItem(), 40);
        sw.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_FISHING_BOBBER_THROW,
                SoundCategory.PLAYERS, 1f, 0.7f);
        sw.playSound(null, hit, SoundEvents.BLOCK_CHAIN_PLACE, SoundCategory.BLOCKS, 1f, 0.8f);
        Vec3d from = pl.getEyePos();
        Vec3d to = Vec3d.ofCenter(hit);
        for (int i = 1; i <= 14; i++) {
            Vec3d p = from.lerp(to, i / 14.0);
            sw.spawnParticles(ParticleTypes.CRIT, p.x, p.y, p.z, 1, 0, 0, 0, 0);
        }
        if (raw > 0) Jobs.addXp(pl, Jobs.Job.BUCHERON, Math.min(24, raw));
        if (cut > 0) pl.sendMessage(Text.literal("§a🪝 Cime emportée — §f" + cut + " §abûches."), true);
        return true;
    }

    // ═══════════════════════ utilitaires ══════════════════════════════════════

    /**
     * Bloc visé par le joueur dans la limite {@code range}.
     *
     * @param foliageToo accepte aussi le feuillage (scie) ; sinon bûches seules.
     * @return la position, ou {@code null} si rien de valide n'est visé.
     */
    private static BlockPos lookedAt(ServerPlayerEntity pl, double range, boolean foliageToo) {
        HitResult hr = pl.raycast(range, 1f, false);
        if (hr.getType() != HitResult.Type.BLOCK) return null;
        BlockPos p = ((BlockHitResult) hr).getBlockPos();
        BlockState st = pl.getServerWorld().getBlockState(p);
        if (!pl.getServerWorld().getWorldBorder().contains(p)) return null;
        if (st.isIn(BlockTags.LOGS)) return p;
        return foliageToo && isFoliage(st) ? p : null;
    }

    /** dans l'inventaire si possible, aux pieds du joueur sinon. */
    private static void giveOrDrop(ServerWorld sw, ServerPlayerEntity pl, ItemStack stack) {
        if (stack.isEmpty()) return;
        if (!pl.giveItemStack(stack)) pl.dropItem(stack, false);
    }

    /**
     * Casse UN bloc supplémentaire, avec les mêmes refus que {@code JobTools} :
     * incassable, fluide, bloc à inventaire, mauvais outil, hors bord de monde.
     *
     * @return l'XP brute du bloc, ou {@code -1} si le bloc a été refusé.
     */
    private static int breakExtra(ServerWorld sw, ServerPlayerEntity pl, BlockPos p,
                                  ItemStack tool, int damage) {
        BlockState st = sw.getBlockState(p);
        if (st.isAir()) return -1;
        if (!sw.getWorldBorder().contains(p)) return -1;
        if (st.getHardness(sw, p) < 0) return -1;              // bedrock, barrière, portail…
        if (st.getBlock() instanceof net.minecraft.block.FluidBlock) return -1;
        if (st.isToolRequired() && !tool.isSuitableFor(st)) return -1;
        if (sw.getBlockEntity(p) != null) return -1;           // jamais un coffre par erreur

        int raw = Jobs.onAreaBlockBroken(pl, sw, p, st, null, tool);
        Block.dropStacks(st, sw, p, null, pl, tool);
        sw.breakBlock(p, false, pl);
        tool.damage(damage, pl, EquipmentSlot.MAINHAND);
        return raw;
    }
}
