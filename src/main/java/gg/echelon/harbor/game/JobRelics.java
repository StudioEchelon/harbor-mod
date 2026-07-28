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
import net.minecraft.component.type.NbtComponent;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.util.math.MathHelper;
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
 * LES 5 RELIQUES DE MÉTIER — un objet ÉVOLUTIF par profession, en
 * <b>5 paliers</b> que le joueur ACHÈTE à la {@link RelicForge}.
 *
 * <p><b>Le niveau de métier n'est plus le déclencheur, c'est le prérequis.</b>
 * Avant, la relique montait toute seule aux niveaux 10 / 25 / 40 : le joueur
 * subissait sa progression. Désormais le palier est une donnée PORTÉE PAR
 * L'OBJET ({@code harbor_relic_tier} dans {@code CUSTOM_DATA}, miroir dans
 * {@code CustomModelData} pour le modèle), et il ne bouge que si le joueur
 * apporte sa relique à la Forge et paie (Or + matériaux du métier).</p>
 *
 * <table>
 *   <caption>les 5 paliers</caption>
 *   <tr><th>relique</th><th>P1 (niv. 10)</th><th>P2 (18)</th><th>P3 (26)</th><th>P4 (34)</th><th>P5 (42)</th></tr>
 *   <tr><td>Pic-Sismographe</td><td>sonar 7</td><td>sonar 10</td><td>mine 3×1</td><td>mine 3×3</td><td>3×3 + butin téléporté</td></tr>
 *   <tr><td>Hache-Sylve</td><td>3 bûches</td><td>6 bûches</td><td>arbre entier</td><td>+ replante</td><td>+ pousses bonus</td></tr>
 *   <tr><td>Griffe du Traqueur</td><td>pistage 20</td><td>pistage 28</td><td>saignée 4×2 PV</td><td>exécution ×5</td><td>exécution ×10</td></tr>
 *   <tr><td>Canne des Marées</td><td>attente −38 %</td><td>−50 %</td><td>+ double prise 35 %</td><td>−62 %, double 55 %</td><td>+ trésors + espèces rares</td></tr>
 *   <tr><td>Faux de l'Abondance</td><td>récolte 3×3</td><td>récolte 5×5</td><td>+ replante</td><td>+ butin doublé 1 fois sur 2</td><td>+ butin toujours doublé</td></tr>
 * </table>
 *
 * <p><b>Migration</b> : une relique d'avant ne porte pas le marqueur de palier.
 * Au premier tick dans l'inventaire d'un joueur, on lui accorde le palier
 * équivalent à ce que l'ancien système lui donnait — ancien stade 1/2/3 →
 * palier 1/3/5 — en prenant le MAXIMUM entre le stade gravé sur l'objet et le
 * stade que le niveau du porteur autorisait. Personne ne perd rien.</p>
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

    /** nombre de paliers. */
    public static final int MAX_TIER = 5;

    /** niveau de métier requis pour ACHETER le palier 1..5 (P1 = à la fabrication). */
    public static final int[] TIER_LEVEL = {10, 18, 26, 34, 42};

    /** clé du palier dans le {@code CUSTOM_DATA} de la relique. */
    public static final String TIER_KEY = "harbor_relic_tier";

    /** rayon du sonar à minerais du Pic-Sismographe (palier 1 / 2+). */
    private static final int SONAR_RADIUS = 7;
    private static final int SONAR_RADIUS_HI = 10;
    /** période du sonar, en ticks (3 s). */
    private static final int SONAR_PERIOD = 60;
    /** minerais signalés au maximum par balayage (borne serveur). */
    private static final int SONAR_CAP = 40;

    /** bûches abattues au maximum par la Hache-Sylve (borne anti-freeze). */
    private static final int FELL_CAP = 180;

    /** bûches abattues par la Hache-Sylve avant l'abattage complet (P1 / P2). */
    private static final int[] LIMB_LOGS = {2, 5};

    /** période du pistage de la Griffe (2 s). */
    private static final int TRACK_PERIOD = 40;
    /** portée du pistage (palier 1 / 2+). */
    private static final double TRACK_RADIUS = 20.0;
    private static final double TRACK_RADIUS_HI = 28.0;
    /** saignée : 4 salves de 2 PV, une par seconde. */
    private static final int BLEED_PULSES = 4;
    private static final float BLEED_DAMAGE = 2.0f;
    /** taille du paquet exécuté (palier 4 / 5). */
    private static final int PACK_4 = 5;
    private static final int PACK_5 = 10;
    /** rayon de l'exécution de groupe hors mobs empilés. */
    private static final double EXEC_RADIUS = 4.0;

    /** multiplicateur d'attente de la Canne des Marées, par palier (1..5). */
    private static final float[] ROD_WAIT = {0.62f, 0.50f, 0.50f, 0.38f, 0.38f};
    /** chance de double prise, par palier (1..5). */
    private static final float[] ROD_DOUBLE = {0f, 0f, 0.35f, 0.55f, 0.55f};
    /** chance de trésor (palier 5). */
    private static final float ROD_TREASURE = 0.15f;
    /** chance d'espèce rare, table des profondeurs (palier 5). */
    private static final float ROD_RARE = 0.20f;
    /** XP pêcheur d'une prise à la Canne des Marées. */
    private static final int ROD_XP = 15;

    /** rayon de la Faux : 1 → 3×3 (P1), 2 → 5×5 (P2+). */
    private static final int SCYTHE_R = 1;
    private static final int SCYTHE_R_HI = 2;

    /** anti-réentrance des casses de zone. */
    private static final ThreadLocal<Boolean> BUSY = ThreadLocal.withInitial(() -> false);
    /** anti-réentrance de l'exécution de groupe. */
    private static final ThreadLocal<Boolean> EXEC = ThreadLocal.withInitial(() -> false);

    public static Item SEISMIC_PICK, SYLVAN_AXE, TRACKER_CLAW, TIDAL_ROD, BOUNTY_SCYTHE;

    // ═══════════════════════════ contrat de relique ═══════════════════════════

    /** relique = outil de métier verrouillé au niveau 10, à 5 paliers achetés. */
    public interface Relic extends JobGatedItem {
        @Override default int reqLevel() { return TIER_LEVEL[0]; }
        /** nom affiché à la montée de palier. */
        String relicName();
        /** libellé des 5 paliers. */
        String[] stageNames();
        /** résumé d'une ligne de chaque palier (tooltip + Forge). */
        String[] tierLines();
    }

    /** vrai si l'item est une relique. */
    public static Relic relicOf(ItemStack stack) {
        return stack.getItem() instanceof Relic r ? r : null;
    }

    // ── le palier vit SUR L'OBJET ────────────────────────────────────────────

    /**
     * Palier gravé sur l'objet, ou {@code 0} si l'objet n'a jamais été migré
     * (relique d'avant la Forge, ou fraîchement fabriquée).
     */
    public static int rawTier(ItemStack stack) {
        NbtComponent data = stack.get(DataComponentTypes.CUSTOM_DATA);
        if (data == null) return 0;
        NbtCompound nbt = data.copyNbt();
        if (!nbt.contains(TIER_KEY)) return 0;
        return MathHelper.clamp(nbt.getInt(TIER_KEY), 1, MAX_TIER);
    }

    /** palier EFFECTIF : celui de l'objet (créatif = tout débloqué). */
    public static int tier(PlayerEntity pl, ItemStack stack) {
        if (pl instanceof ServerPlayerEntity spl && spl.isCreative()) return MAX_TIER;
        int t = rawTier(stack);
        return t == 0 ? 1 : t;
    }

    /** palier LU SUR L'OBJET sans contexte joueur (tooltip client). */
    public static int tierOf(ItemStack stack) {
        int t = rawTier(stack);
        if (t > 0) return t;
        // pas encore migré : le CustomModelData d'avant vaut 1/2/3 → 1/3/5
        CustomModelDataComponent c = stack.get(DataComponentTypes.CUSTOM_MODEL_DATA);
        return legacyToTier(c == null ? 1 : c.value());
    }

    /** ancien stade 1 / 2 / 3 → nouveau palier 1 / 3 / 5. */
    private static int legacyToTier(int legacyStage) {
        return switch (MathHelper.clamp(legacyStage, 1, 3)) {
            case 3 -> 5;
            case 2 -> 3;
            default -> 1;
        };
    }

    /** grave le palier sur l'objet ET bascule le modèle. Autorité serveur. */
    public static void setTier(ItemStack stack, int tierValue) {
        int t = MathHelper.clamp(tierValue, 1, MAX_TIER);
        NbtComponent.set(DataComponentTypes.CUSTOM_DATA, stack, nbt -> nbt.putInt(TIER_KEY, t));
        stack.set(DataComponentTypes.CUSTOM_MODEL_DATA, new CustomModelDataComponent(t));
        // palier MAX : glint doré (cf. gg.echelon.harbor.item.HarborGlint)
        if (t >= MAX_TIER) gg.echelon.harbor.item.HarborGlint.tint(stack, gg.echelon.harbor.item.HarborGlint.GOLD);
        else if (gg.echelon.harbor.item.HarborGlint.tintOf(stack) != 0)
            gg.echelon.harbor.item.HarborGlint.clear(stack);
    }

    /**
     * MIGRATION — appelée une fois par seconde depuis {@code inventoryTick},
     * elle ne fait quelque chose que si l'objet n'a pas encore de palier gravé.
     *
     * <p>On accorde le MAXIMUM entre :
     * <ul><li>le stade déjà gravé dans l'ancien {@code CustomModelData} ;</li>
     *     <li>le stade que l'ancien système donnait au porteur pour son niveau
     *         (10 / 25 / 40) — une relique restée au coffre n'avait jamais été
     *         estampillée, son propriétaire y avait pourtant droit.</li></ul>
     * Personne ne perd de progression, et l'opération est idempotente.</p>
     */
    private static void migrate(ItemStack stack, World world, Entity holder) {
        if (world.isClient || !(holder instanceof ServerPlayerEntity pl)) return;
        if (world.getTime() % 20 != 0) return;
        if (rawTier(stack) > 0) return;                      // déjà migré
        if (!(stack.getItem() instanceof Relic relic)) return;

        CustomModelDataComponent c = stack.get(DataComponentTypes.CUSTOM_MODEL_DATA);
        int fromItem = legacyToTier(c == null ? 1 : c.value());
        int lv = Jobs.level(pl.getUuid(), relic.job());
        int fromLevel = lv >= 40 ? 5 : lv >= 25 ? 3 : 1;     // anciens paliers 10/25/40
        int t = Math.max(fromItem, fromLevel);
        setTier(stack, t);
        if (t > 1) {
            pl.sendMessage(Text.literal("✦ " + relic.relicName()
                            + " — progression convertie : palier " + t + "/" + MAX_TIER
                            + " acquis définitivement.")
                    .styled(s -> s.withColor(0x5AC8E6)), false);
        }
    }

    /** titre + sous-titre + son + gerbe de particules : la relique s'éveille. */
    public static void announce(ServerPlayerEntity pl, Relic relic, int tierValue) {
        pl.networkHandler.sendPacket(new TitleS2CPacket(
                Text.literal("§b✦ " + relic.relicName())));
        pl.networkHandler.sendPacket(new SubtitleS2CPacket(
                Text.literal("§7Palier " + tierValue + "/" + MAX_TIER + " — §f"
                        + relic.stageNames()[tierValue - 1])));
        ServerWorld sw = pl.getServerWorld();
        sw.playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_BEACON_POWER_SELECT,
                SoundCategory.PLAYERS, 1.0f, 0.9f + 0.12f * tierValue);
        sw.playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_ANVIL_USE,
                SoundCategory.BLOCKS, 0.8f, 0.9f);
        if (tierValue >= MAX_TIER) {
            sw.playSound(null, pl.getBlockPos(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE,
                    SoundCategory.PLAYERS, 0.8f, 1.0f);
        }
        sw.spawnParticles(ParticleTypes.END_ROD, pl.getX(), pl.getBodyY(1.1), pl.getZ(),
                50 + 20 * tierValue, 0.45, 0.75, 0.45, 0.10);
        sw.spawnParticles(ParticleTypes.ENCHANT, pl.getX(), pl.getBodyY(1.1), pl.getZ(),
                60 + 20 * tierValue, 0.6, 0.9, 0.6, 0.8);
        sw.spawnParticles(ParticleTypes.GLOW, pl.getX(), pl.getBodyY(1.0), pl.getZ(),
                30, 0.5, 0.6, 0.5, 0.05);
        pl.sendMessage(Text.literal("✦ " + relic.relicName() + " — palier " + tierValue + " : "
                + relic.stageNames()[tierValue - 1]).styled(s -> s.withColor(0x5AC8E6)), false);
    }

    /** ligne de tooltip commune à toutes les reliques. */
    private static void relicTooltip(List<Text> tooltip, Relic relic, ItemStack stack, String[] lines) {
        int t = tierOf(stack);
        tooltip.add(Text.literal("✦ Relique de " + Jobs.displayName(relic.job())
                        + " — palier " + t + "/" + MAX_TIER)
                .formatted(Formatting.AQUA));
        for (int i = 0; i < MAX_TIER; i++) {
            boolean on = t >= i + 1;
            tooltip.add(Text.literal((on ? "▸ " : "🔒 ") + "P" + (i + 1) + " — " + lines[i])
                    .formatted(on ? Formatting.WHITE : Formatting.DARK_GRAY));
        }
        if (t < MAX_TIER) {
            tooltip.add(Text.literal("⚒ Forge des Reliques : palier " + (t + 1)
                            + " — niv. " + TIER_LEVEL[t] + ", "
                            + Gold.format(RelicForge.goldCost(t + 1)) + " Or + matériaux")
                    .formatted(Formatting.GOLD));
        } else {
            tooltip.add(Text.literal("★ Relique accomplie").formatted(Formatting.GOLD));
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
                    int t = tier(pl, tool);
                    if (t >= 3) quarry(sw, pl, pos, tool, t);
                } else if (tool.getItem() instanceof SylvanAxeItem && state.isIn(BlockTags.LOGS)) {
                    fell(sw, pl, pos, state, tool, tier(pl, tool));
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
            int t = tier(pl, pl.getMainHandStack());
            if (t < 4) return;
            EXEC.set(true);
            try {
                executeGroup(sw, pl, dead, t >= 5 ? PACK_5 : PACK_4);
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
            return new String[]{"Sondeur", "Prospecteur", "Percuteur", "Faille", "Grande Veine"};
        }
        @Override public String[] tierLines() {
            return new String[]{
                    "sonar à minerais (" + SONAR_RADIUS + " blocs)",
                    "sonar élargi (" + SONAR_RADIUS_HI + " blocs)",
                    "mine en 3×1",
                    "mine en 3×3",
                    "mine en 3×3, butin téléporté"};
        }

        @Override
        public void inventoryTick(ItemStack stack, World world, Entity entity, int slot, boolean selected) {
            migrate(stack, world, entity);
            if (!selected || world.isClient) return;
            if (!(entity instanceof ServerPlayerEntity pl) || !(world instanceof ServerWorld sw)) return;
            if (world.getTime() % SONAR_PERIOD != 0) return;
            sonar(sw, pl, tier(pl, stack) >= 2 ? SONAR_RADIUS_HI : SONAR_RADIUS);
        }

        @Override
        public boolean canMine(BlockState state, World world, BlockPos pos, PlayerEntity miner) {
            return JobGatedItem.check(miner, this) && super.canMine(state, world, pos, miner);
        }

        @Override
        public void appendTooltip(ItemStack stack, TooltipContext ctx, List<Text> tooltip, TooltipType type) {
            relicTooltip(tooltip, this, stack, tierLines());
        }
    }

    /** balayage de minerais : particules envoyées AU SEUL porteur. */
    private static void sonar(ServerWorld sw, ServerPlayerEntity pl, int radius) {
        BlockPos c = pl.getBlockPos();
        BlockPos.Mutable m = new BlockPos.Mutable();
        int found = 0;
        for (int dy = -radius; dy <= radius; dy++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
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

    /** palier 3 : ligne de 3 ; palier 4+ : plan 3×3 ; palier 5 : butin téléporté. */
    private static void quarry(ServerWorld sw, ServerPlayerEntity pl, BlockPos center,
                               ItemStack tool, int tier) {
        Vec3d look = pl.getRotationVec(1f);
        Direction axis = Direction.getFacing(look.x, look.y, look.z);
        List<BlockPos> targets = new ArrayList<>();

        if (tier == 3) {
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
            raw += breakExtra(sw, pl, p, tool, 2, tier >= 5);
        }
        Jobs.addAreaXp(pl, Jobs.Job.MINEUR, raw);
    }

    // ═════════════════ 2. BÛCHERON — HACHE-SYLVE ══════════════════════════════

    public static class SylvanAxeItem extends AxeItem implements Relic {

        public SylvanAxeItem(ToolMaterial material, Settings settings) { super(material, settings); }

        @Override public Jobs.Job job() { return Jobs.Job.BUCHERON; }
        @Override public String relicName() { return "Hache-Sylve"; }
        @Override public String[] stageNames() {
            return new String[]{"Ébrancheuse", "Élagueuse", "Abatteuse", "Semeuse", "Sylve"};
        }
        @Override public String[] tierLines() {
            return new String[]{
                    (LIMB_LOGS[0] + 1) + " bûches d'un coup",
                    (LIMB_LOGS[1] + 1) + " bûches d'un coup",
                    "abat l'arbre entier",
                    "abat l'arbre + replante la souche",
                    "abat, replante + pousses bonus"};
        }

        @Override
        public void inventoryTick(ItemStack stack, World world, Entity entity, int slot, boolean selected) {
            migrate(stack, world, entity);
        }

        @Override
        public boolean canMine(BlockState state, World world, BlockPos pos, PlayerEntity miner) {
            return JobGatedItem.check(miner, this) && super.canMine(state, world, pos, miner);
        }

        @Override
        public void appendTooltip(ItemStack stack, TooltipContext ctx, List<Text> tooltip, TooltipType type) {
            relicTooltip(tooltip, this, stack, tierLines());
        }
    }

    private static void fell(ServerWorld sw, ServerPlayerEntity pl, BlockPos origin,
                             BlockState logState, ItemStack tool, int tier) {
        int raw = 0;

        if (tier <= 2) {
            // ébranchage : la bûche du joueur + N dans le tronc
            int extra = LIMB_LOGS[tier - 1];
            BlockPos p = origin;
            for (int i = 0; i < extra && !tool.isEmpty(); i++) {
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

        if (tier >= 4) replant(sw, pl, origin, logState, tier >= 5);
        Jobs.addAreaXp(pl, Jobs.Job.BUCHERON, raw);
    }

    /** palier 4 : une pousse au pied de la souche ; palier 5 : + 1 à 2 pousses en butin. */
    private static void replant(ServerWorld sw, ServerPlayerEntity pl, BlockPos stump,
                                BlockState logState, boolean bonusDrop) {
        Block sapling = saplingFor(logState.getBlock());
        if (sapling == null) return;

        BlockState st = sapling.getDefaultState();
        if (sw.getBlockState(stump).isAir() && st.canPlaceAt(sw, stump)) {
            sw.setBlockState(stump, st, Block.NOTIFY_ALL);
            Jobs.markToolPlanted(sw, stump);          // pas d'XP sur ce qu'on a planté
        }
        sw.spawnParticles(ParticleTypes.HAPPY_VILLAGER, stump.getX() + 0.5, stump.getY() + 0.6,
                stump.getZ() + 0.5, 14, 0.4, 0.3, 0.4, 0.02);
        if (!bonusDrop) {
            pl.sendMessage(Text.literal("🌱 La Sylve replante la souche")
                    .styled(s -> s.withColor(0x8FD24F)), true);
            return;
        }
        int bonus = 1 + sw.random.nextInt(2);
        Block.dropStack(sw, stump, new ItemStack(sapling, bonus));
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
            return new String[]{"Pisteuse", "Limier", "Saigneuse", "Faucheuse", "Hécatombe"};
        }
        @Override public String[] tierLines() {
            return new String[]{
                    "surligne les mobs blessés (" + (int) TRACK_RADIUS + " blocs)",
                    "pistage élargi (" + (int) TRACK_RADIUS_HI + " blocs)",
                    "saignée : " + BLEED_PULSES + " × " + (int) BLEED_DAMAGE + " PV",
                    "exécute les mobs par paquets de " + PACK_4,
                    "exécute les mobs par paquets de " + PACK_5};
        }

        @Override
        public void inventoryTick(ItemStack stack, World world, Entity entity, int slot, boolean selected) {
            migrate(stack, world, entity);
            if (!selected || world.isClient) return;
            if (!(entity instanceof ServerPlayerEntity pl) || !(world instanceof ServerWorld sw)) return;
            if (world.getTime() % TRACK_PERIOD != 0) return;
            track(sw, pl, tier(pl, stack) >= 2 ? TRACK_RADIUS_HI : TRACK_RADIUS);
        }

        @Override
        public boolean postHit(ItemStack stack, LivingEntity target, LivingEntity attacker) {
            boolean r = super.postHit(stack, target, attacker);
            if (attacker instanceof ServerPlayerEntity pl && target.isAlive()
                    && tier(pl, stack) >= 3) {
                startBleed(target, pl);
            }
            return r;
        }

        @Override
        public void appendTooltip(ItemStack stack, TooltipContext ctx, List<Text> tooltip, TooltipType type) {
            relicTooltip(tooltip, this, stack, tierLines());
        }
    }

    /** pistage : tout mob BLESSÉ à portée s'illumine pour le porteur (et son équipage). */
    private static void track(ServerWorld sw, ServerPlayerEntity pl, double radius) {
        for (LivingEntity le : sw.getEntitiesByClass(LivingEntity.class,
                pl.getBoundingBox().expand(radius),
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
     * Paliers 4/5 — exécution par paquets de {@code pack}. Sur un mob EMPILÉ
     * ({@link StackMobs}), le kill vanilla vient d'en retirer 1 et de faire
     * renaître le reste : on retire {@code pack−1} de plus à l'héritier. Hors
     * pile, on achève jusqu'à {@code pack−1} mobs du même type très proches.
     */
    private static void executeGroup(ServerWorld sw, ServerPlayerEntity pl, LivingEntity dead, int pack) {
        if (StackMobs.stackOf(dead) > 1) {
            LivingEntity heir = null;
            for (LivingEntity e : sw.getEntitiesByClass(LivingEntity.class,
                    dead.getBoundingBox().expand(2.5),
                    x -> x != dead && x.isAlive() && x.getType() == dead.getType()
                            && StackMobs.isStacked(x))) {
                if (heir == null || StackMobs.stackOf(e) > StackMobs.stackOf(heir)) heir = e;
            }
            if (heir != null) {
                int left = StackMobs.stackOf(heir) - (pack - 1);
                if (left <= 0) {
                    heir.discard();
                } else {
                    StackMobs.setStack(heir, left);
                }
                execFx(sw, pl, dead, pack);
                return;
            }
        }

        int killed = 1;
        for (LivingEntity le : sw.getEntitiesByClass(LivingEntity.class,
                dead.getBoundingBox().expand(EXEC_RADIUS),
                e -> e != dead && e.isAlive() && e.getType() == dead.getType()
                        && !(e instanceof PlayerEntity))) {
            if (killed >= pack) break;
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
            return new String[]{"Étale", "Flux", "Reflux", "Marée", "Grande marée"};
        }
        @Override public String[] tierLines() {
            return new String[]{
                    "attente −" + Math.round((1 - ROD_WAIT[0]) * 100) + " %",
                    "attente −" + Math.round((1 - ROD_WAIT[1]) * 100) + " %",
                    "double prise " + Math.round(ROD_DOUBLE[2] * 100) + " %",
                    "attente −" + Math.round((1 - ROD_WAIT[3]) * 100) + " %, double "
                            + Math.round(ROD_DOUBLE[3] * 100) + " %",
                    "trésors + espèces rares des profondeurs"};
        }

        @Override
        public void inventoryTick(ItemStack stack, World world, Entity entity, int slot, boolean selected) {
            migrate(stack, world, entity);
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
            int st = tier(pl, stack);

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
            relicTooltip(tooltip, this, stack, tierLines());
        }
    }

    /** double prise / trésor / espèce rare, selon le palier de la canne. */
    private static void tidalBonus(ServerWorld sw, ServerPlayerEntity pl, ItemStack rod,
                                   Fishing.Bait bait, int tier) {
        float dbl = ROD_DOUBLE[tier - 1];
        if (dbl > 0 && pl.getRandom().nextFloat() < dbl) {
            give(pl, Fishing.rollCatch(pl, bait, false));
            Jobs.addFisherXp(pl, 5);
            pl.sendMessage(Text.literal("🎣 La marée double la prise !")
                    .styled(s -> s.withColor(0x5AC8E6)), true);
        }
        if (tier < MAX_TIER) return;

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
            return new String[]{"Moisson", "Fenaison", "Semailles", "Glanage", "Abondance"};
        }
        @Override public String[] tierLines() {
            return new String[]{
                    "récolte en 3×3",
                    "récolte en 5×5",
                    "récolte 5×5 + replante",
                    "+ butin doublé 1 fois sur 2",
                    "+ butin toujours doublé"};
        }

        @Override
        public void inventoryTick(ItemStack stack, World world, Entity entity, int slot, boolean selected) {
            migrate(stack, world, entity);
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
            ItemStack held = ctx.getStack();
            int st = tier(pl, held);

            BlockPos center = ctx.getBlockPos();
            if (!isRipe(world.getBlockState(center)) && isRipe(world.getBlockState(center.up()))) {
                center = center.up();
            }

            ItemStack tool = held;
            int r = st >= 2 ? SCYTHE_R_HI : SCYTHE_R;
            int raw = 0, harvested = 0;
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    int got = harvest(sw, pl, center.add(dx, 0, dz), tool, st);
                    if (got >= 0) { raw += got; harvested++; }
                }
            }
            if (harvested == 0) return super.useOnBlock(ctx);   // rien de mûr → houe normale

            Jobs.addAreaXp(pl, Jobs.Job.AGRICULTEUR, raw);
            tool.damage(harvested, pl, ctx.getHand() == Hand.OFF_HAND
                    ? EquipmentSlot.OFFHAND : EquipmentSlot.MAINHAND);
            world.playSound(null, center, SoundEvents.BLOCK_CROP_BREAK, SoundCategory.BLOCKS, 0.9f, 1.05f);
            sw.spawnParticles(st >= 4 ? ParticleTypes.HAPPY_VILLAGER : ParticleTypes.COMPOSTER,
                    center.getX() + 0.5, center.getY() + 0.6, center.getZ() + 0.5,
                    12 + harvested * 2, 1.2, 0.2, 1.2, 0.02);
            if (st >= 5) {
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
            relicTooltip(tooltip, this, stack, tierLines());
        }
    }

    private static boolean isRipe(BlockState st) {
        if (st.getBlock() instanceof CropBlock c) return c.isMature(st);
        return st.getBlock() instanceof NetherWartBlock && st.get(NetherWartBlock.AGE) >= 3;
    }

    /**
     * Récolte UNE case. Paliers 1-2 : casse net. Palier 3+ : remet la pousse à
     * zéro (replant) en gardant une graine. Palier 4 : butin doublé une fois
     * sur deux. Palier 5 : butin toujours doublé.
     *
     * @return l'XP BRUTE du bloc, ou {@code -1} si rien n'était mûr.
     */
    private static int harvest(ServerWorld sw, ServerPlayerEntity pl, BlockPos p,
                               ItemStack tool, int tier) {
        BlockState st = sw.getBlockState(p);
        if (!isRipe(st)) return -1;

        int raw = Jobs.onAreaBlockBroken(pl, sw, p, st, null, tool);
        List<ItemStack> drops = Block.getDroppedStacks(st, sw, p, null, pl, tool);
        boolean doubled = tier >= 5 || (tier == 4 && pl.getRandom().nextFloat() < 0.5f);

        if (tier >= 3) {
            ItemStack seed = st.getBlock().getPickStack(sw, p, st);
            if (!seed.isEmpty()) {
                for (ItemStack s : drops) {
                    if (!s.isEmpty() && s.isOf(seed.getItem())) { s.decrement(1); break; }
                }
            }
        }
        for (ItemStack s : drops) {
            if (s.isEmpty()) continue;
            if (doubled) s.setCount(s.getCount() * 2);
            Block.dropStack(sw, p, s);
        }

        if (tier >= 3) {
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
