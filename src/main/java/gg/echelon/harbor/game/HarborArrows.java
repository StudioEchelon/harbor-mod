package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.entity.HarborArrowEntity;
import gg.echelon.harbor.entity.HarborArrowEntity.Kind;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.SpawnGroup;
import net.minecraft.entity.projectile.PersistentProjectileEntity;
import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.item.ArrowItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.tooltip.TooltipType;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Position;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * LES 15 FLÈCHES DE HARBOR — de vrais {@link ArrowItem}, donc compatibles
 * <b>arc vanilla</b>, arcs Harbor ({@code HarborBows}), arbalète et
 * distributeur, sans une ligne de code chez eux : {@code BowItem} délègue la
 * création du trait à {@link ArrowItem#createArrow}, qu'on redéfinit ici.
 *
 * <p>Un seul type d'entité ({@link HarborArrowEntity}) porte les 15
 * comportements — donc un seul renderer client, avec une texture par munition.</p>
 *
 * <table>
 *   <tr><th>flèche</th><th>effet</th></tr>
 *   <tr><td>explosive</td><td>déflagration 1,7 (aucun bloc cassé)</td></tr>
 *   <tr><td>incendiaire</td><td>cible en feu 6 s + foyer 1,6 bloc</td></tr>
 *   <tr><td>givrante</td><td>Lenteur III + Fatigue I, 6 s</td></tr>
 *   <tr><td>empoisonnée</td><td>Poison II, 8 s</td></tr>
 *   <tr><td>foudroyante</td><td>éclair à l'impact</td></tr>
 *   <tr><td>perçante</td><td>traverse 3 cibles</td></tr>
 *   <tr><td>ricochet</td><td>2 rebonds sur les blocs</td></tr>
 *   <tr><td>harpon</td><td>tire la cible vers le tireur</td></tr>
 *   <tr><td>lestée</td><td>chute ×2, jusqu'à +9 dégâts de plongée</td></tr>
 *   <tr><td>fumigène</td><td>Cécité + Lenteur 6 s dans 4,5 blocs</td></tr>
 *   <tr><td>de soin</td><td>+6 PV à un allié (ne le blesse pas)</td></tr>
 *   <tr><td>de saut</td><td>téléporte le tireur à l'impact</td></tr>
 *   <tr><td>aimant</td><td>rappelle les objets dans 12 blocs</td></tr>
 *   <tr><td>marquante</td><td>Lueur 15 s + 30 % de dégâts reçus en plus</td></tr>
 *   <tr><td>appât</td><td>rappelle les mobs vers son point de chute, 13 s</td></tr>
 * </table>
 */
public final class HarborArrows {

    private HarborArrows() {}

    /** majoration de dégâts subie par une cible marquée. */
    public static final float MARK_BONUS = 0.30f;

    public static EntityType<HarborArrowEntity> ARROW_ENTITY;

    /** item de chaque munition, indexé par comportement. */
    private static final Map<Kind, Item> ITEMS = new EnumMap<>(Kind.class);

    /** cibles marquées : id d'entité → tick d'expiration. */
    private static final Map<Integer, Long> MARKED = new HashMap<>();
    /** garde ré-entrante du coup majoré. */
    private static boolean reentrant = false;

    /** identifiant d'enregistrement de chaque munition (aussi la clé de texture). */
    private static final Map<Kind, String> IDS = new EnumMap<>(Kind.class);
    static {
        IDS.put(Kind.EXPLOSIVE, "explosive_arrow");
        IDS.put(Kind.FIRE, "fire_arrow");
        IDS.put(Kind.FROST, "frost_arrow");
        IDS.put(Kind.VENOM, "venom_arrow");
        IDS.put(Kind.STORM, "storm_arrow");
        IDS.put(Kind.PIERCING, "piercing_arrow");
        IDS.put(Kind.RICOCHET, "ricochet_arrow");
        IDS.put(Kind.HARPOON, "harpoon_arrow");
        IDS.put(Kind.WEIGHTED, "weighted_arrow");
        IDS.put(Kind.SMOKE, "smoke_arrow");
        IDS.put(Kind.MENDING, "mending_arrow");
        IDS.put(Kind.WARP, "warp_arrow");
        IDS.put(Kind.MAGNET, "magnet_arrow");
        IDS.put(Kind.MARKING, "marking_arrow");
        IDS.put(Kind.LURE, "lure_arrow");
    }

    public static String idOf(Kind k) { return IDS.get(k); }

    public static Item itemOf(Kind k) {
        Item i = ITEMS.get(k);
        return i != null ? i : net.minecraft.item.Items.ARROW;
    }

    public static void init() {
        ARROW_ENTITY = Registry.register(Registries.ENTITY_TYPE,
                Identifier.of(Harbor.MOD_ID, "harbor_arrow"),
                EntityType.Builder.<HarborArrowEntity>create(HarborArrowEntity::new, SpawnGroup.MISC)
                        .dimensions(0.5f, 0.5f)
                        .maxTrackingRange(4).trackingTickInterval(20).build());

        List<Item> all = new ArrayList<>();
        for (Kind k : Kind.values()) {
            Item item = Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, IDS.get(k)),
                    new HarborArrowItem(new Item.Settings(), k));
            ITEMS.put(k, item);
            all.add(item);
        }

        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"))).register(entries -> {
            for (Item i : all) entries.add(i);
        });

        // ── flèche marquante : la cible encaisse MARK_BONUS de plus, toutes sources ──
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            if (reentrant || blocked || taken <= 0f) return;
            if (!(entity.getWorld() instanceof ServerWorld world)) return;
            Long until = MARKED.get(entity.getId());
            if (until == null || world.getTime() > until) return;
            // le coup de la flèche marquante elle-même ne se majore pas
            if (source.getSource() instanceof HarborArrowEntity ha && ha.kind() == Kind.MARKING) return;
            reentrant = true;
            try {
                entity.timeUntilRegen = 0;
                entity.damage(world.getDamageSources().magic(), taken * MARK_BONUS);
            } finally {
                reentrant = false;
            }
        });

        // purge des marques (toutes les 5 s, coût nul)
        ServerTickEvents.END_SERVER_TICK.register(srv -> {
            if (srv.getTicks() % 100 != 0 || MARKED.isEmpty()) return;
            long now = srv.getOverworld().getTime();
            MARKED.entrySet().removeIf(e -> e.getValue() < now);
        });
    }

    /** marque une cible pour {@code ticks} (appelé par la flèche marquante). */
    public static void mark(LivingEntity target, int ticks) {
        if (target.getWorld() instanceof ServerWorld sw) {
            MARKED.put(target.getId(), sw.getTime() + ticks);
        }
    }

    public static boolean isMarked(LivingEntity target) {
        Long until = MARKED.get(target.getId());
        return until != null && target.getWorld() instanceof ServerWorld sw && sw.getTime() <= until;
    }

    // ═════════════════════════════ l'item ═════════════════════════════════════

    /** munition Harbor : une flèche vanilla dont le trait est un {@link HarborArrowEntity}. */
    public static final class HarborArrowItem extends ArrowItem {

        private final Kind kind;

        HarborArrowItem(Item.Settings settings, Kind kind) {
            super(settings);
            this.kind = kind;
        }

        public Kind kind() { return kind; }

        /** appelé par {@code BowItem}/{@code CrossbowItem} : c'est LE point d'accroche. */
        @Override
        public PersistentProjectileEntity createArrow(World world, ItemStack stack,
                                                      LivingEntity shooter, ItemStack weaponStack) {
            return new HarborArrowEntity(world, shooter, stack.copyWithCount(1), weaponStack, kind);
        }

        /** tir par distributeur. */
        @Override
        public ProjectileEntity createEntity(World world, Position pos, ItemStack stack, Direction dir) {
            return new HarborArrowEntity(world, pos.getX(), pos.getY(), pos.getZ(),
                    stack.copyWithCount(1), kind);
        }

        @Override
        public void appendTooltip(ItemStack stack, TooltipContext ctx, List<Text> tooltip, TooltipType type) {
            switch (kind) {
                case EXPLOSIVE -> {
                    tooltip.add(Text.literal("💥 Déflagration à l'impact").formatted(Formatting.GOLD));
                    tooltip.add(Text.literal("Ne casse aucun bloc.").formatted(Formatting.DARK_GRAY));
                }
                case FIRE -> tooltip.add(Text.literal("🔥 Enflamme la cible 6 s (+ foyer)").formatted(Formatting.GOLD));
                case FROST -> tooltip.add(Text.literal("❄ Lenteur III + Fatigue, 6 s").formatted(Formatting.AQUA));
                case VENOM -> tooltip.add(Text.literal("☠ Poison II, 8 s").formatted(Formatting.DARK_GREEN));
                case STORM -> tooltip.add(Text.literal("⚡ Appelle la foudre à l'impact").formatted(Formatting.YELLOW));
                case PIERCING -> tooltip.add(Text.literal("➤ Traverse 3 cibles").formatted(Formatting.WHITE));
                case RICOCHET -> tooltip.add(Text.literal("⟳ Rebondit 2 fois sur les blocs").formatted(Formatting.GREEN));
                case HARPOON -> tooltip.add(Text.literal("🪝 Tire la cible vers toi").formatted(Formatting.GRAY));
                case WEIGHTED -> {
                    tooltip.add(Text.literal("⬇ Chute rapide").formatted(Formatting.DARK_GRAY));
                    tooltip.add(Text.literal("Jusqu'à +9 dégâts de plongée.").formatted(Formatting.GRAY));
                }
                case SMOKE -> tooltip.add(Text.literal("💨 Nuage aveuglant, 4,5 blocs").formatted(Formatting.DARK_GRAY));
                case MENDING -> tooltip.add(Text.literal("❤ Soigne un allié de 3 cœurs").formatted(Formatting.LIGHT_PURPLE));
                case WARP -> tooltip.add(Text.literal("🌀 Te téléporte à l'impact").formatted(Formatting.DARK_PURPLE));
                case MAGNET -> tooltip.add(Text.literal("🧲 Rappelle les objets dans 12 blocs").formatted(Formatting.RED));
                case MARKING -> tooltip.add(Text.literal("🎯 Lueur 15 s · +30 % de dégâts reçus").formatted(Formatting.YELLOW));
                case LURE -> tooltip.add(Text.literal("🔔 Rappelle les mobs 13 s à son point de chute").formatted(Formatting.GOLD));
            }
            tooltip.add(Text.literal("Dégâts de base d'une flèche normale.").formatted(Formatting.DARK_GRAY));
        }
    }
}
