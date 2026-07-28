package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.entity.TripleBobberEntity;
import gg.echelon.harbor.item.JobGatedItem;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.CropBlock;
import net.minecraft.block.NetherWartBlock;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.AttributeModifiersComponent;
import net.minecraft.component.type.CustomModelDataComponent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.EntityAttributeModifier;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.AxeItem;
import net.minecraft.item.HoeItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemUsageContext;
import net.minecraft.item.Items;
import net.minecraft.item.PickaxeItem;
import net.minecraft.item.SwordItem;
import net.minecraft.item.ToolMaterial;
import net.minecraft.item.tooltip.TooltipType;
import net.minecraft.network.packet.s2c.play.SubtitleS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleS2CPacket;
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
import net.minecraft.util.ActionResult;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.Rarity;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

/**
 * LES 5 RELIQUES DE MÉTIER — un objet ÉVOLUTIF par profession. Un seul item,
 * trois <b>stades</b> débloqués par le niveau du porteur ({@link Jobs}, lu et
 * jamais écrit) : chaque stade change la MÉCANIQUE et le MODÈLE (texture
 * dédiée, bascule par {@code CustomModelData} réécrit côté serveur).
 *
 * <table>
 *   <tr><th>relique</th><th>métier</th><th>stade 1 (niv. 10)</th><th>stade 2 (niv. 25)</th><th>stade 3 (niv. 40)</th></tr>
 *   <tr><td>Pic-Sismographe</td><td>Mineur</td><td>sonar à minerais (7 blocs)</td><td>mine en 3×1</td><td>mine en 3×3, butin téléporté</td></tr>
 *   <tr><td>Hache-Sylve</td><td>Bûcheron</td><td>3 bûches d'un coup</td><td>arbre entier</td><td>+ replante + pousses bonus</td></tr>
 *   <tr><td>Griffe du Traqueur</td><td>Chasseur</td><td>pistage des blessés</td><td>saignée 4×2 PV</td><td>exécution par paquets de 10</td></tr>
 *   <tr><td>Canne des Marées</td><td>Pêcheur</td><td>attente −38 %</td><td>−50 %, double prise 35 %</td><td>−62 %, double 55 %, trésors + espèces rares</td></tr>
 *   <tr><td>Faux de l'Abondance</td><td>Agriculteur</td><td>récolte 3×3</td><td>+ replante</td><td>+ récoltes doublées</td></tr>
 * </table>
 *
 * <p><b>Anti-abus</b> : tout ce qui casse un bloc passe par
 * {@link Jobs#onAreaBlockBroken} / {@link Jobs#addAreaXp} (25 %, plafond 24 par
 * coup) et tout ce qui replante par {@link Jobs#markToolPlanted} — la boucle
 * « récolte → replante → récolte » ne rapporte rien. Sneak = comportement
 * normal, un seul bloc.</p>
 */
public final class JobRelics {

    private JobRelics() {}

    // ═══════════════════════════ réglages ═════════════════════════════════════

    /** niveau de métier requis par stade (1, 2, 3). */
    public static final int[] STAGE_LEVEL = {10, 25, 40};

    /** rayon du sonar à minerais du Pic-Sismographe (stade 1+). */
    private static final int SONAR_RADIUS = 7;
    /** période du sonar, en ticks (3 s). */
    private static final int SONAR_PERIOD = 60;
    /** minerais signalés au maximum par balayage (borne serveur). */
    private static final int SONAR_CAP = 40;

    /** bûches abattues au maximum par la Hache-Sylve (borne anti-freeze). */
    private static final int FELL_CAP = 180;

    /** période du pistage de la Griffe (2 s). */
    private static final int TRACK_PERIOD = 40;
    /** portée du pistage. */
    private static final double TRACK_RADIUS = 20.0;
    /** saignée : 4 salves de 2 PV, une par seconde. */
    private static final int BLEED_PULSES = 4;
    private static final float BLEED_DAMAGE = 2.0f;
    /** taille du paquet exécuté au stade 3. */
    private static final int PACK = 10;
    /** rayon de l'exécution de groupe hors mobs empilés. */
    private static final double EXEC_RADIUS = 4.0;

    /** multiplicateur d'attente de la Canne des Marées, par stade. */
    private static final float[] ROD_WAIT = {0.62f, 0.50f, 0.38f};
    /** chance de double prise, par stade. */
    private static final float[] ROD_DOUBLE = {0f, 0.35f, 0.55f};
    /** chance de trésor (stade 3). */
    private static final float ROD_TREASURE = 0.15f;
    /** chance d'espèce rare, table des profondeurs (stade 3). */
    private static final float ROD_RARE = 0.20f;
    /** XP pêcheur d'une prise à la Canne des Marées. */
    private static final int ROD_XP = 15;

    /** rayon de la Faux (1 → carré 3×3). */
    private static final int SCYTHE_R = 1;

    /** anti-réentrance des casses de zone. */
    private static final ThreadLocal<Boolean> BUSY = ThreadLocal.withInitial(() -> false);
    /** anti-réentrance de l'exécution de groupe. */
    private static final ThreadLocal<Boolean> EXEC = ThreadLocal.withInitial(() -> false);

    public static Item SEISMIC_PICK, SYLVAN_AXE, TRACKER_CLAW, TIDAL_ROD, BOUNTY_SCYTHE;

    // ═══════════════════════════ contrat de relique ═══════════════════════════

    /** relique = outil de métier verrouillé au niveau 10, à 3 stades. */
    public interface Relic extends JobGatedItem {
        @Override default int reqLevel() { return STAGE_LEVEL[0]; }
        /** nom affiché à la montée de stade. */
        String relicName();
        /** libellé des 3 stades. */
        String[] stageNames();
    }

    /** stade EFFECTIF du porteur : 0 = verrouillé, 1..3 sinon. */
    public static int stage(PlayerEntity pl, Jobs.Job job) {
        if (!(pl instanceof ServerPlayerEntity spl)) return 0;   // le serveur tranche
        if (spl.isCreative()) return 3;
        int lv = Jobs.level(spl.getUuid(), job);
        if (lv >= STAGE_LEVEL[2]) return 3;
        if (lv >= STAGE_LEVEL[1]) return 2;
        if (lv >= STAGE_LEVEL[0]) return 1;
        return 0;
    }

    /** stade LU SUR L'OBJET (ce que le client connaît, pour le modèle/tooltip). */
    public static int stageOf(ItemStack stack) {
        CustomModelDataComponent c = stack.get(DataComponentTypes.CUSTOM_MODEL_DATA);
        return c == null ? 1 : Math.max(1, Math.min(3, c.value()));
    }

    /**
     * Réécrit le {@code CustomModelData} du stack (donc le modèle affiché) dès
     * que le niveau du porteur change de palier, et annonce la montée.
     * Appelé une fois par seconde depuis {@code inventoryTick}.
     */
    private static void syncStage(ItemStack stack, World world, Entity holder, Relic relic) {
        if (world.isClient || !(holder instanceof ServerPlayerEntity pl)) return;
        if (world.getTime() % 20 != 0) return;
        int st = stage(pl, relic.job());
        int shown = Math.max(1, st);
        CustomModelDataComponent c = stack.get(DataComponentTypes.CUSTOM_MODEL_DATA);
        int cur = c == null ? 1 : c.value();
        if (cur == shown) return;
        stack.set(DataComponentTypes.CUSTOM_MODEL_DATA, new CustomModelDataComponent(shown));
        if (shown > cur) announce(pl, relic, shown);
    }

    /** titre + sous-titre + son + gerbe de particules : la relique s'éveille. */
    private static void announce(ServerPlayerEntity pl, Relic relic, int stage) {
        pl.networkHandler.sendPacket(new TitleS2CPacket(
                Text.literal("§b✦ " + relic.relicName())));
        pl.networkHandler.sendPacket(new SubtitleS2CPacket(
                Text.literal("§7Stade " + stage + " — §f" + relic.stageNames()[stage - 1])));
        ServerWorld sw = pl.getServerWorld();
        sw.playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_BEACON_POWER_SELECT,
                SoundCategory.PLAYERS, 1.0f, 1.0f + 0.15f * stage);
        sw.spawnParticles(ParticleTypes.END_ROD, pl.getX(), pl.getBodyY(1.1), pl.getZ(),
                50, 0.45, 0.75, 0.45, 0.10);
        sw.spawnParticles(ParticleTypes.ENCHANT, pl.getX(), pl.getBodyY(1.1), pl.getZ(),
                60, 0.6, 0.9, 0.6, 0.8);
        pl.sendMessage(Text.literal("✦ " + relic.relicName() + " — stade " + stage + " : "
                + relic.stageNames()[stage - 1]).styled(s -> s.withColor(0x5AC8E6)), false);
    }

    /** ligne de tooltip commune à toutes les reliques. */
    private static void relicTooltip(List<Text> tooltip, Relic relic, ItemStack stack, String[] lines) {
        int st = stageOf(stack);
        tooltip.add(Text.literal("✦ Relique de " + Jobs.displayName(relic.job()))
                .formatted(Formatting.AQUA));
        for (int i = 0; i < 3; i++) {
            boolean on = st >= i + 1;
            tooltip.add(Text.literal((on ? "▸ " : "🔒 ") + "Stade " + (i + 1)
                            + " (niv. " + STAGE_LEVEL[i] + ") — " + lines[i])
                    .formatted(on ? Formatting.WHITE : Formatting.DARK_GRAY));
        }
    }

    // ═══════════════════════════ enregistrement ═══════════════════════════════

    /** matière des reliques : très robustes, réparables à l'échelonium. */
    private record RelicMaterial(int durability, float speed, float attackDamage,
                                 int enchantability) implements ToolMaterial {
        @Override public int getDurability() { return durability; }
        @Override public float getMiningSpeedMultiplier() { return speed; }
        @Override public float getAttackDamage() { return attackDamage; }
        @Override public TagKey<Block> getInverseTag() { return BlockTags.INCORRECT_FOR_NETHERITE_TOOL; }
        @Override public int getEnchantability() { return enchantability; }
        @Override public Ingredient getRepairIngredient() { return Ingredient.ofItems(HarborBlocks.ECHELONIUM); }
    }

    private static final ToolMaterial MAT = new RelicMaterial(2200, 9.5f, 3.5f, 22);

    public static void init() {
        SEISMIC_PICK = register("seismic_pick", new SeismicPickItem(MAT,
                new Item.Settings().rarity(Rarity.EPIC).maxCount(1)
                        .attributeModifiers(PickaxeItem.createAttributeModifiers(MAT, 1.5f, -2.9f))));

        SYLVAN_AXE = register("sylvan_axe", new SylvanAxeItem(MAT,
                new Item.Settings().rarity(Rarity.EPIC).maxCount(1)
                        .attributeModifiers(AxeItem.createAttributeModifiers(MAT, 6.5f, -3.1f))));

        TRACKER_CLAW = register("tracker_claw", new TrackerClawItem(MAT,
                new Item.Settings().rarity(Rarity.EPIC).maxCount(1)
                        .attributeModifiers(clawModifiers())));

        TIDAL_ROD = register("tidal_rod", new TidalRodItem(
                new Item.Settings().rarity(Rarity.EPIC).maxCount(1).maxDamage(520)));

        BOUNTY_SCYTHE = register("bounty_scythe", new BountyScytheItem(MAT,
                new Item.Settings().rarity(Rarity.EPIC).maxCount(1)
                        .attributeModifiers(HoeItem.createAttributeModifiers(MAT, -1.0f, -2.0f))));

        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"))).register(entries -> {
            entries.add(SEISMIC_PICK);
            entries.add(SYLVAN_AXE);
            entries.add(TRACKER_CLAW);
            entries.add(TIDAL_ROD);
            entries.add(BOUNTY_SCYTHE);
        });

        // ── casses de zone (pic + hache) ──
        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, be) -> {
            if (world.isClient || BUSY.get()) return;
            if (!(player instanceof ServerPlayerEntity pl) || pl.isCreative() || pl.isSneaking()) return;
            if (!(world instanceof ServerWorld sw)) return;
            ItemStack tool = pl.getMainHandStack();
            BUSY.set(true);
            try {
                if (tool.getItem() instanceof SeismicPickItem) {
                    int st = stage(pl, Jobs.Job.MINEUR);
                    if (st >= 2) quarry(sw, pl, pos, tool, st);
                } else if (tool.getItem() instanceof SylvanAxeItem && state.isIn(BlockTags.LOGS)) {
                    int st = stage(pl, Jobs.Job.BUCHERON);
                    if (st >= 1) fell(sw, pl, pos, state, tool, st);
                }
            } finally {
                BUSY.set(false);
            }
        });

        // ── saignée de la Griffe (stade 2+) ──
        ServerTickEvents.END_SERVER_TICK.register(srv -> tickBleeds());

        // ── exécution par paquets de 10 (stade 3) — APRÈS StackMobs, qui a déjà
        //    fait renaître le reste de la pile : on lui retire 9 de plus.
        ServerLivingEntityEvents.AFTER_DEATH.register((dead, source) -> {
            if (EXEC.get()) return;
            if (!(source.getAttacker() instanceof ServerPlayerEntity pl)) return;
            if (!(pl.getMainHandStack().getItem() instanceof TrackerClawItem)) return;
            if (!(dead.getWorld() instanceof ServerWorld sw)) return;
            if (stage(pl, Jobs.Job.CHASSEUR) < 3) return;
            EXEC.set(true);
            try {
                executeGroup(sw, pl, dead);
            } finally {
                EXEC.set(false);
            }
        });
    }

    private static Item register(String id, Item item) {
        return Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, id), item);
    }

    /** griffe : rapide et courte (5 dégâts, 2.0/s, −0,5 bloc d'allonge). */
    private static AttributeModifiersComponent clawModifiers() {
        return AttributeModifiersComponent.builder()
                .add(EntityAttributes.GENERIC_ATTACK_DAMAGE,
                        new EntityAttributeModifier(Item.BASE_ATTACK_DAMAGE_MODIFIER_ID,
                                4.0, EntityAttributeModifier.Operation.ADD_VALUE),
                        net.minecraft.component.type.AttributeModifierSlot.MAINHAND)
                .add(EntityAttributes.GENERIC_ATTACK_SPEED,
                        new EntityAttributeModifier(Item.BASE_ATTACK_SPEED_MODIFIER_ID,
                                -2.0, EntityAttributeModifier.Operation.ADD_VALUE),
                        net.minecraft.component.type.AttributeModifierSlot.MAINHAND)
                .add(EntityAttributes.PLAYER_ENTITY_INTERACTION_RANGE,
                        new EntityAttributeModifier(Identifier.of(Harbor.MOD_ID, "claw_reach"),
                                -0.5, EntityAttributeModifier.Operation.ADD_VALUE),
                        net.minecraft.component.type.AttributeModifierSlot.MAINHAND)
                .build();
    }

    // ═════════════════ 1. MINEUR — PIC-SISMOGRAPHE ════════════════════════════

    public static class SeismicPickItem extends PickaxeItem implements Relic {

        public SeismicPickItem(ToolMaterial material, Settings settings) { super(material, settings); }

        @Override public Jobs.Job job() { return Jobs.Job.MINEUR; }
        @Override public String relicName() { return "Pic-Sismographe"; }
        @Override public String[] stageNames() {
            return new String[]{"Sondeur", "Percuteur", "Faille"};
        }

        @Override
        public void inventoryTick(ItemStack stack, World world, Entity entity, int slot, boolean selected) {
            syncStage(stack, world, entity, this);
            if (!selected || world.isClient) return;
            if (!(entity instanceof ServerPlayerEntity pl) || !(world instanceof ServerWorld sw)) return;
            if (world.getTime() % SONAR_PERIOD != 0) return;
            if (stage(pl, Jobs.Job.MINEUR) < 1) return;
            sonar(sw, pl);
        }

        @Override
        public boolean canMine(BlockState state, World world, BlockPos pos, PlayerEntity miner) {
            return JobGatedItem.check(miner, this) && super.canMine(state, world, pos, miner);
        }

        @Override
        public void appendTooltip(ItemStack stack, TooltipContext ctx, List<Text> tooltip, TooltipType type) {
            relicTooltip(tooltip, this, stack, new String[]{
                    "sonar à minerais (" + SONAR_RADIUS + " blocs)",
                    "mine en 3×1",
                    "mine en 3×3, butin téléporté"});
        }
    }

    /** balayage de minerais : particules envoyées AU SEUL porteur. */
    private static void sonar(ServerWorld sw, ServerPlayerEntity pl) {
        BlockPos c = pl.getBlockPos();
        BlockPos.Mutable m = new BlockPos.Mutable();
        int found = 0;
        for (int dy = -SONAR_RADIUS; dy <= SONAR_RADIUS; dy++) {
            for (int dx = -SONAR_RADIUS; dx <= SONAR_RADIUS; dx++) {
                for (int dz = -SONAR_RADIUS; dz <= SONAR_RADIUS; dz++) {
                    m.set(c.getX() + dx, c.getY() + dy, c.getZ() + dz);
                    if (!isOre(sw.getBlockState(m))) continue;
                    sw.spawnParticles(pl, ParticleTypes.ELECTRIC_SPARK, true,
                            m.getX() + 0.5, m.getY() + 0.5, m.getZ() + 0.5, 3, 0.18, 0.18, 0.18, 0.0);
                    if (++found >= SONAR_CAP) return;
                }
            }
        }
        if (found > 0) {
            sw.playSound(pl, pl.getX(), pl.getY(), pl.getZ(), SoundEvents.BLOCK_NOTE_BLOCK_CHIME.value(),
                    SoundCategory.PLAYERS, 0.25f, 1.9f);
        }
    }

    /** un minerai = tout bloc dont l'identifiant finit par {@code _ore} (Harbor compris). */
    private static boolean isOre(BlockState st) {
        if (st.isAir()) return false;
        String p = Registries.BLOCK.getId(st.getBlock()).getPath();
        return p.endsWith("_ore") || p.equals("ancient_debris");
    }

    /** stade 2 : ligne de 3 ; stade 3 : plan 3×3 + butin téléporté. */
    private static void quarry(ServerWorld sw, ServerPlayerEntity pl, BlockPos center,
                               ItemStack tool, int stage) {
        Vec3d look = pl.getRotationVec(1f);
        Direction axis = Direction.getFacing(look.x, look.y, look.z);
        List<BlockPos> targets = new ArrayList<>();

        if (stage == 2) {
            Direction side = axis.getAxis() == Direction.Axis.Y
                    ? pl.getHorizontalFacing().rotateYClockwise()
                    : axis.rotateYClockwise();
            targets.add(center.offset(side));
            targets.add(center.offset(side.getOpposite()));
        } else {
            for (int a = -1; a <= 1; a++) {
                for (int b = -1; b <= 1; b++) {
                    if (a == 0 && b == 0) continue;
                    targets.add(switch (axis.getAxis()) {
                        case Y -> center.add(a, 0, b);
                        case X -> center.add(0, a, b);
                        case Z -> center.add(a, b, 0);
                    });
                }
            }
        }

        int raw = 0;
        for (BlockPos p : targets) {
            if (tool.isEmpty()) break;
            raw += breakExtra(sw, pl, p, tool, 2, stage >= 3);
        }
        Jobs.addAreaXp(pl, Jobs.Job.MINEUR, raw);
    }

    // ═════════════════ 2. BÛCHERON — HACHE-SYLVE ══════════════════════════════

    public static class SylvanAxeItem extends AxeItem implements Relic {

        public SylvanAxeItem(ToolMaterial material, Settings settings) { super(material, settings); }

        @Override public Jobs.Job job() { return Jobs.Job.BUCHERON; }
        @Override public String relicName() { return "Hache-Sylve"; }
        @Override public String[] stageNames() {
            return new String[]{"Ébrancheuse", "Abatteuse", "Sylve"};
        }

        @Override
        public void inventoryTick(ItemStack stack, World world, Entity entity, int slot, boolean selected) {
            syncStage(stack, world, entity, this);
        }

        @Override
        public boolean canMine(BlockState state, World world, BlockPos pos, PlayerEntity miner) {
            return JobGatedItem.check(miner, this) && super.canMine(state, world, pos, miner);
        }

        @Override
        public void appendTooltip(ItemStack stack, TooltipContext ctx, List<Text> tooltip, TooltipType type) {
            relicTooltip(tooltip, this, stack, new String[]{
                    "3 bûches d'un coup",
                    "abat l'arbre entier",
                    "replante + pousses bonus"});
        }
    }

    private static void fell(ServerWorld sw, ServerPlayerEntity pl, BlockPos origin,
                             BlockState logState, ItemStack tool, int stage) {
        int raw = 0;

        if (stage == 1) {
            // 3 bûches EN TOUT : celle du joueur + 2 dans le tronc
            BlockPos p = origin;
            for (int i = 0; i < 2 && !tool.isEmpty(); i++) {
                p = p.up();
                if (!sw.getBlockState(p).isIn(BlockTags.LOGS)) break;
                raw += breakExtra(sw, pl, p, tool, 1, false);
            }
        } else {
            if (!looksLikeTree(sw, origin)) return;      // rondins de construction : coupe normale
            Set<BlockPos> seen = new HashSet<>();
            ArrayDeque<BlockPos> queue = new ArrayDeque<>();
            seen.add(origin);
            queue.add(origin);
            int felled = 0;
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
                            raw += breakExtra(sw, pl, p, tool, 1, false);
                            felled++;
                            queue.add(p);
                        }
                    }
                }
            }
        }

        if (stage >= 3) replant(sw, pl, origin, logState);
        Jobs.addAreaXp(pl, Jobs.Job.BUCHERON, raw);
    }

    /** stade 3 : une pousse au pied de la souche + 1 à 2 pousses en butin. */
    private static void replant(ServerWorld sw, ServerPlayerEntity pl, BlockPos stump, BlockState logState) {
        Block sapling = saplingFor(logState.getBlock());
        if (sapling == null) return;

        BlockState st = sapling.getDefaultState();
        if (sw.getBlockState(stump).isAir() && st.canPlaceAt(sw, stump)) {
            sw.setBlockState(stump, st, Block.NOTIFY_ALL);
            Jobs.markToolPlanted(sw, stump);          // pas d'XP sur ce qu'on a planté
        }
        int bonus = 1 + sw.random.nextInt(2);
        Block.dropStack(sw, stump, new ItemStack(sapling, bonus));
        sw.spawnParticles(ParticleTypes.HAPPY_VILLAGER, stump.getX() + 0.5, stump.getY() + 0.6,
                stump.getZ() + 0.5, 14, 0.4, 0.3, 0.4, 0.02);
        pl.sendMessage(Text.literal("🌱 La Sylve replante (+" + bonus + " pousse"
                + (bonus > 1 ? "s" : "") + ")").styled(s -> s.withColor(0x8FD24F)), true);
    }

    /** pousse correspondant à une bûche : {@code *_log} → {@code *_sapling}/{@code _propagule}/{@code _fungus}. */
    private static Block saplingFor(Block log) {
        Identifier id = Registries.BLOCK.getId(log);
        String base = id.getPath()
                .replace("stripped_", "")
                .replace("_log", "").replace("_wood", "")
                .replace("_stem", "").replace("_hyphae", "");
        for (String suffix : new String[]{"_sapling", "_propagule", "_fungus", "_seedling", "_seed"}) {
            Block b = Registries.BLOCK.get(Identifier.of(id.getNamespace(), base + suffix));
            if (b != Blocks.AIR) return b;
            if (!"minecraft".equals(id.getNamespace())) {
                Block v = Registries.BLOCK.get(Identifier.of("minecraft", base + suffix));
                if (v != Blocks.AIR) return v;
            }
        }
        return null;
    }

    /** vrai si la bûche visée appartient à un VRAI arbre (feuillage à la cime). */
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

    // ═════════════════ 3. CHASSEUR — GRIFFE DU TRAQUEUR ═══════════════════════

    public static class TrackerClawItem extends SwordItem implements Relic {

        public TrackerClawItem(ToolMaterial material, Settings settings) { super(material, settings); }

        @Override public Jobs.Job job() { return Jobs.Job.CHASSEUR; }
        @Override public String relicName() { return "Griffe du Traqueur"; }
        @Override public String[] stageNames() {
            return new String[]{"Pisteuse", "Saigneuse", "Faucheuse"};
        }

        @Override
        public void inventoryTick(ItemStack stack, World world, Entity entity, int slot, boolean selected) {
            syncStage(stack, world, entity, this);
            if (!selected || world.isClient) return;
            if (!(entity instanceof ServerPlayerEntity pl) || !(world instanceof ServerWorld sw)) return;
            if (world.getTime() % TRACK_PERIOD != 0) return;
            if (stage(pl, Jobs.Job.CHASSEUR) < 1) return;
            track(sw, pl);
        }

        @Override
        public boolean postHit(ItemStack stack, LivingEntity target, LivingEntity attacker) {
            boolean r = super.postHit(stack, target, attacker);
            if (attacker instanceof ServerPlayerEntity pl && target.isAlive()
                    && stage(pl, Jobs.Job.CHASSEUR) >= 2) {
                startBleed(target, pl);
            }
            return r;
        }

        @Override
        public void appendTooltip(ItemStack stack, TooltipContext ctx, List<Text> tooltip, TooltipType type) {
            relicTooltip(tooltip, this, stack, new String[]{
                    "surligne les mobs blessés (" + (int) TRACK_RADIUS + " blocs)",
                    "saignée : " + BLEED_PULSES + " × " + (int) BLEED_DAMAGE + " PV",
                    "exécute les mobs par paquets de " + PACK});
        }
    }

    /** pistage : tout mob BLESSÉ à portée s'illumine pour le porteur (et son équipage). */
    private static void track(ServerWorld sw, ServerPlayerEntity pl) {
        for (LivingEntity le : sw.getEntitiesByClass(LivingEntity.class,
                pl.getBoundingBox().expand(TRACK_RADIUS),
                e -> e.isAlive() && e != pl && !(e instanceof PlayerEntity)
                        && e.getHealth() < e.getMaxHealth())) {
            le.addStatusEffect(new StatusEffectInstance(StatusEffects.GLOWING, TRACK_PERIOD + 20, 0,
                    false, false, false));
        }
    }

    /** une saignée en cours : la victime, l'auteur, les salves restantes. */
    private static final class Bleed {
        final LivingEntity victim;
        final ServerPlayerEntity source;
        int pulses = BLEED_PULSES;
        int next = 20;
        Bleed(LivingEntity v, ServerPlayerEntity s) { victim = v; source = s; }
    }

    private static final List<Bleed> BLEEDS = new ArrayList<>();
    /** borne dure : jamais plus de saignées suivies que ça. */
    private static final int BLEED_CAP = 256;

    private static void startBleed(LivingEntity target, ServerPlayerEntity src) {
        for (Bleed b : BLEEDS) {
            if (b.victim == target) { b.pulses = BLEED_PULSES; return; }   // rafraîchit
        }
        if (BLEEDS.size() >= BLEED_CAP) return;
        BLEEDS.add(new Bleed(target, src));
        if (target.getWorld() instanceof ServerWorld sw) {
            sw.spawnParticles(ParticleTypes.DAMAGE_INDICATOR, target.getX(),
                    target.getBodyY(0.6), target.getZ(), 6, 0.25, 0.25, 0.25, 0.01);
        }
    }

    private static void tickBleeds() {
        if (BLEEDS.isEmpty()) return;
        Iterator<Bleed> it = BLEEDS.iterator();
        while (it.hasNext()) {
            Bleed b = it.next();
            if (!b.victim.isAlive() || b.victim.isRemoved() || b.pulses <= 0
                    || !(b.victim.getWorld() instanceof ServerWorld sw)) {
                it.remove();
                continue;
            }
            if (--b.next > 0) continue;
            b.next = 20;
            b.pulses--;
            b.victim.timeUntilRegen = 0;
            b.victim.damage(sw.getDamageSources().playerAttack(b.source), BLEED_DAMAGE);
            sw.spawnParticles(ParticleTypes.DAMAGE_INDICATOR, b.victim.getX(),
                    b.victim.getBodyY(0.6), b.victim.getZ(), 5, 0.2, 0.2, 0.2, 0.0);
        }
    }

    /**
     * Stade 3 — exécution par paquets de {@link #PACK}. Sur un mob EMPILÉ
     * ({@link StackMobs}), le kill vanilla vient d'en retirer 1 et de faire
     * renaître le reste : on retire 9 de plus à l'héritier. Hors pile, on
     * achève jusqu'à 9 mobs du même type très proches.
     */
    private static void executeGroup(ServerWorld sw, ServerPlayerEntity pl, LivingEntity dead) {
        if (StackMobs.stackOf(dead) > 1) {
            LivingEntity heir = null;
            for (LivingEntity e : sw.getEntitiesByClass(LivingEntity.class,
                    dead.getBoundingBox().expand(2.5),
                    x -> x != dead && x.isAlive() && x.getType() == dead.getType()
                            && StackMobs.isStacked(x))) {
                if (heir == null || StackMobs.stackOf(e) > StackMobs.stackOf(heir)) heir = e;
            }
            if (heir != null) {
                int left = StackMobs.stackOf(heir) - (PACK - 1);
                if (left <= 0) {
                    heir.discard();
                } else {
                    StackMobs.setStack(heir, left);
                }
                execFx(sw, pl, dead, PACK);
                return;
            }
        }

        int killed = 1;
        for (LivingEntity le : sw.getEntitiesByClass(LivingEntity.class,
                dead.getBoundingBox().expand(EXEC_RADIUS),
                e -> e != dead && e.isAlive() && e.getType() == dead.getType()
                        && !(e instanceof PlayerEntity))) {
            if (killed >= PACK) break;
            le.timeUntilRegen = 0;
            le.damage(sw.getDamageSources().playerAttack(pl), le.getMaxHealth() * 4f + 100f);
            killed++;
        }
        if (killed > 1) execFx(sw, pl, dead, killed);
    }

    private static void execFx(ServerWorld sw, ServerPlayerEntity pl, LivingEntity dead, int n) {
        sw.spawnParticles(ParticleTypes.SWEEP_ATTACK, dead.getX(), dead.getBodyY(0.7), dead.getZ(),
                12, 0.8, 0.4, 0.8, 0.0);
        sw.playSound(null, dead.getBlockPos(), SoundEvents.ENTITY_PLAYER_ATTACK_SWEEP,
                SoundCategory.PLAYERS, 1.0f, 0.7f);
        pl.sendMessage(Text.literal("☠ Exécution de groupe — " + n + " cibles")
                .styled(s -> s.withColor(0xC4462F)), true);
    }

    // ═════════════════ 4. PÊCHEUR — CANNE DES MARÉES ══════════════════════════

    public static class TidalRodItem extends Item implements Relic {

        private static final float CAST_SPEED = 1.35f;

        public TidalRodItem(Settings settings) { super(settings); }

        @Override public Jobs.Job job() { return Jobs.Job.PECHEUR; }
        @Override public String relicName() { return "Canne des Marées"; }
        @Override public String[] stageNames() {
            return new String[]{"Étale", "Flux", "Grande marée"};
        }

        @Override
        public void inventoryTick(ItemStack stack, World world, Entity entity, int slot, boolean selected) {
            syncStage(stack, world, entity, this);
        }

        @Override
        public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
            ItemStack stack = user.getStackInHand(hand);
            if (world.isClient) return TypedActionResult.success(stack);
            if (user.getItemCooldownManager().isCoolingDown(this)) return TypedActionResult.fail(stack);
            if (!JobGatedItem.check(user, this)) return TypedActionResult.fail(stack);
            if (!(world instanceof ServerWorld sw) || !(user instanceof ServerPlayerEntity pl)) {
                return TypedActionResult.pass(stack);
            }
            int st = stage(pl, Jobs.Job.PECHEUR);
            if (st < 1) return TypedActionResult.fail(stack);

            EquipmentSlot slot = hand == Hand.OFF_HAND ? EquipmentSlot.OFFHAND : EquipmentSlot.MAINHAND;
            List<TripleBobberEntity> lines = sw.getEntitiesByClass(TripleBobberEntity.class,
                    pl.getBoundingBox().expand(64), b -> b.fisher() == pl);

            if (!lines.isEmpty()) {                       // ── RELEVÉ ──
                Fishing.Bait bait = Fishing.baitOf(stack);
                boolean caught = false;
                for (TripleBobberEntity b : lines) caught |= b.reelIn(pl, bait);
                if (caught) {
                    Fishing.consumeBait(pl, stack);
                    Jobs.addFisherXp(pl, ROD_XP);
                    tidalBonus(sw, pl, stack, bait, st);
                    stack.damage(1, pl, slot);
                } else {
                    world.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_FISHING_BOBBER_RETRIEVE,
                            SoundCategory.PLAYERS, 0.7f, 0.85f);
                }
                pl.getItemCooldownManager().set(this, 10);
                return TypedActionResult.success(stack);
            }

            // ── LANCER : un bouchon, attente réduite selon le stade ──
            TripleBobberEntity bob = new TripleBobberEntity(Harbor.TRIPLE_BOBBER, pl, world);
            bob.setWaitMul(Fishing.waitMul(stack) * ROD_WAIT[st - 1]);
            Vec3d look = pl.getRotationVec(1f);
            bob.setPosition(pl.getEyePos().add(look.multiply(0.4)));
            bob.setVelocity(look.x, look.y, look.z, CAST_SPEED, 0.4f);
            world.spawnEntity(bob);
            world.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_FISHING_BOBBER_THROW,
                    SoundCategory.PLAYERS, 1.0f, 1.15f);
            stack.damage(1, pl, slot);
            pl.getItemCooldownManager().set(this, 10);
            return TypedActionResult.success(stack);
        }

        @Override
        public void appendTooltip(ItemStack stack, TooltipContext ctx, List<Text> tooltip, TooltipType type) {
            relicTooltip(tooltip, this, stack, new String[]{
                    "attente −" + Math.round((1 - ROD_WAIT[0]) * 100) + " %",
                    "−" + Math.round((1 - ROD_WAIT[1]) * 100) + " %, double prise "
                            + Math.round(ROD_DOUBLE[1] * 100) + " %",
                    "−" + Math.round((1 - ROD_WAIT[2]) * 100) + " %, trésors + espèces rares"});
        }
    }

    /** double prise / trésor / espèce rare, selon le stade de la canne. */
    private static void tidalBonus(ServerWorld sw, ServerPlayerEntity pl, ItemStack rod,
                                   Fishing.Bait bait, int stage) {
        float dbl = ROD_DOUBLE[stage - 1];
        if (dbl > 0 && pl.getRandom().nextFloat() < dbl) {
            give(pl, Fishing.rollCatch(pl, bait, false));
            Jobs.addFisherXp(pl, 5);
            pl.sendMessage(Text.literal("🎣 La marée double la prise !")
                    .styled(s -> s.withColor(0x5AC8E6)), true);
        }
        if (stage < 3) return;

        if (pl.getRandom().nextFloat() < ROD_RARE) {
            give(pl, Fishing.rollCatch(pl, bait, true));    // table des PROFONDEURS
            Jobs.addFisherXp(pl, 10);
            pl.sendMessage(Text.literal("🐡 Espèce rare remontée des fonds !")
                    .styled(s -> s.withColor(0x7BF3FF)), true);
        }
        if (pl.getRandom().nextFloat() < ROD_TREASURE) {
            give(pl, treasure(pl));
            sw.spawnParticles(ParticleTypes.END_ROD, pl.getX(), pl.getBodyY(1.0), pl.getZ(),
                    18, 0.4, 0.5, 0.4, 0.05);
            sw.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_PLAYER_LEVELUP,
                    SoundCategory.PLAYERS, 0.6f, 1.6f);
            pl.sendMessage(Text.literal("✨ Trésor accroché à la ligne !")
                    .styled(s -> s.withColor(0xF2B33D)), true);
        }
    }

    private static ItemStack treasure(ServerPlayerEntity pl) {
        int r = pl.getRandom().nextInt(100);
        if (r < 4) return new ItemStack(Items.HEART_OF_THE_SEA);
        if (r < 16) return new ItemStack(Items.DIAMOND);
        if (r < 40) return new ItemStack(Items.NAUTILUS_SHELL);
        if (r < 70) return new ItemStack(Items.EMERALD, 1 + pl.getRandom().nextInt(2));
        return new ItemStack(Items.GOLD_INGOT, 1 + pl.getRandom().nextInt(3));
    }

    private static void give(ServerPlayerEntity pl, ItemStack stack) {
        if (stack.isEmpty()) return;
        if (!pl.giveItemStack(stack)) pl.dropItem(stack, false);
    }

    // ═════════════════ 5. AGRICULTEUR — FAUX DE L'ABONDANCE ═══════════════════

    public static class BountyScytheItem extends HoeItem implements Relic {

        public BountyScytheItem(ToolMaterial material, Settings settings) { super(material, settings); }

        @Override public Jobs.Job job() { return Jobs.Job.AGRICULTEUR; }
        @Override public String relicName() { return "Faux de l'Abondance"; }
        @Override public String[] stageNames() {
            return new String[]{"Moisson", "Semailles", "Abondance"};
        }

        @Override
        public void inventoryTick(ItemStack stack, World world, Entity entity, int slot, boolean selected) {
            syncStage(stack, world, entity, this);
        }

        @Override
        public ActionResult useOnBlock(ItemUsageContext ctx) {
            World world = ctx.getWorld();
            PlayerEntity user = ctx.getPlayer();
            if (world.isClient || user == null) return super.useOnBlock(ctx);
            if (!JobGatedItem.check(user, this)) return ActionResult.FAIL;
            if (!(world instanceof ServerWorld sw) || !(user instanceof ServerPlayerEntity pl)) {
                return super.useOnBlock(ctx);
            }
            int st = stage(pl, Jobs.Job.AGRICULTEUR);
            if (st < 1) return ActionResult.FAIL;

            BlockPos center = ctx.getBlockPos();
            if (!isRipe(world.getBlockState(center)) && isRipe(world.getBlockState(center.up()))) {
                center = center.up();
            }

            ItemStack tool = ctx.getStack();
            int raw = 0, harvested = 0;
            for (int dx = -SCYTHE_R; dx <= SCYTHE_R; dx++) {
                for (int dz = -SCYTHE_R; dz <= SCYTHE_R; dz++) {
                    int got = harvest(sw, pl, center.add(dx, 0, dz), tool, st);
                    if (got >= 0) { raw += got; harvested++; }
                }
            }
            if (harvested == 0) return super.useOnBlock(ctx);   // rien de mûr → houe normale

            Jobs.addAreaXp(pl, Jobs.Job.AGRICULTEUR, raw);
            tool.damage(harvested, pl, ctx.getHand() == Hand.OFF_HAND
                    ? EquipmentSlot.OFFHAND : EquipmentSlot.MAINHAND);
            world.playSound(null, center, SoundEvents.BLOCK_CROP_BREAK, SoundCategory.BLOCKS, 0.9f, 1.05f);
            sw.spawnParticles(st >= 3 ? ParticleTypes.HAPPY_VILLAGER : ParticleTypes.COMPOSTER,
                    center.getX() + 0.5, center.getY() + 0.6, center.getZ() + 0.5,
                    12 + harvested * 2, 1.2, 0.2, 1.2, 0.02);
            if (st >= 3) {
                pl.sendMessage(Text.literal("🌾 Abondance — récolte doublée")
                        .styled(s -> s.withColor(0xF2B33D)), true);
            }
            return ActionResult.SUCCESS;
        }

        @Override
        public boolean canMine(BlockState state, World world, BlockPos pos, PlayerEntity miner) {
            return JobGatedItem.check(miner, this) && super.canMine(state, world, pos, miner);
        }

        @Override
        public void appendTooltip(ItemStack stack, TooltipContext ctx, List<Text> tooltip, TooltipType type) {
            relicTooltip(tooltip, this, stack, new String[]{
                    "récolte en 3×3",
                    "récolte + replante",
                    "récolte + replante + butin doublé"});
        }
    }

    private static boolean isRipe(BlockState st) {
        if (st.getBlock() instanceof CropBlock c) return c.isMature(st);
        return st.getBlock() instanceof NetherWartBlock && st.get(NetherWartBlock.AGE) >= 3;
    }

    /**
     * Récolte UNE case. Stade 1 : casse net. Stade 2+ : remet la pousse à zéro
     * (replant) en gardant une graine. Stade 3 : butin doublé.
     *
     * @return l'XP BRUTE du bloc, ou {@code -1} si rien n'était mûr.
     */
    private static int harvest(ServerWorld sw, ServerPlayerEntity pl, BlockPos p,
                               ItemStack tool, int stage) {
        BlockState st = sw.getBlockState(p);
        if (!isRipe(st)) return -1;

        int raw = Jobs.onAreaBlockBroken(pl, sw, p, st, null, tool);
        List<ItemStack> drops = Block.getDroppedStacks(st, sw, p, null, pl, tool);

        if (stage >= 2) {
            ItemStack seed = st.getBlock().getPickStack(sw, p, st);
            if (!seed.isEmpty()) {
                for (ItemStack s : drops) {
                    if (!s.isEmpty() && s.isOf(seed.getItem())) { s.decrement(1); break; }
                }
            }
        }
        for (ItemStack s : drops) {
            if (s.isEmpty()) continue;
            if (stage >= 3) s.setCount(s.getCount() * 2);
            Block.dropStack(sw, p, s);
        }

        if (stage >= 2) {
            BlockState replant = st.getBlock() instanceof CropBlock c
                    ? c.withAge(0)
                    : st.with(NetherWartBlock.AGE, 0);
            sw.setBlockState(p, replant, Block.NOTIFY_ALL);
            Jobs.markToolPlanted(sw, p);
        } else {
            sw.breakBlock(p, false, pl);
        }
        return raw;
    }

    // ═════════════════════ casse d'un bloc supplémentaire ═════════════════════

    /**
     * Casse UN bloc de plus : refuse l'incassable, les fluides et les blocs à
     * inventaire, fait tomber le butin NORMAL (Fortune / Toucher de soie du
     * talon appliqués) ou le TÉLÉPORTE dans l'inventaire, consomme l'outil.
     *
     * @return l'XP brute du bloc (à sommer, jamais créditée telle quelle).
     */
    private static int breakExtra(ServerWorld sw, ServerPlayerEntity pl, BlockPos p,
                                  ItemStack tool, int damage, boolean toInventory) {
        BlockState st = sw.getBlockState(p);
        if (st.isAir()) return 0;
        if (!sw.getWorldBorder().contains(p)) return 0;
        if (st.getHardness(sw, p) < 0) return 0;
        if (st.getBlock() instanceof net.minecraft.block.FluidBlock) return 0;
        if (st.isToolRequired() && !tool.isSuitableFor(st)) return 0;
        BlockEntity be = sw.getBlockEntity(p);
        if (be != null) return 0;                              // jamais de coffre cassé par erreur

        int raw = Jobs.onAreaBlockBroken(pl, sw, p, st, be, tool);
        if (toInventory) {
            for (ItemStack s : Block.getDroppedStacks(st, sw, p, be, pl, tool)) {
                if (s.isEmpty()) continue;
                if (!pl.giveItemStack(s)) Block.dropStack(sw, p, s);
            }
        } else {
            Block.dropStacks(st, sw, p, be, pl, tool);
        }
        sw.breakBlock(p, false, pl);                           // butin déjà traité ci-dessus
        tool.damage(damage, pl, EquipmentSlot.MAINHAND);
        return raw;
    }
}
