package gg.echelon.harbor.client;

import gg.echelon.harbor.HarborArmor;
import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.HarborExNihilo;
import gg.echelon.harbor.HarborOres;
import gg.echelon.harbor.HarborRaftItems;
import gg.echelon.harbor.game.Market;
import gg.echelon.harbor.item.CanteenItem;
import gg.echelon.harbor.item.HammerItem;
import gg.echelon.harbor.item.JuiceItem;
import gg.echelon.harbor.item.PirateGunItem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.FoodComponent;
import net.minecraft.component.type.ItemEnchantmentsComponent;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.ArmorItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * Lignes d'info Harbor du tooltip : petit registre extensible de
 * « fournisseurs » (nourriture/soif, armes à poudre, bonus de set, enchants
 * Émeraude, marteaux, descriptions de blocs, prix de vente marché).
 *
 * Les lignes sont CACHÉES par ItemStack (le tooltip se rend chaque frame) :
 * on ne reconstruit qu'au changement de stack, au toggle ⇧ Maj, ou toutes
 * les ~20 frames (pour suivre le chargeur d'une arme, etc.). Les détails
 * verbeux passent derrière « ⇧ Maj pour les détails ».
 */
public final class HarborTooltipInfo {

    /** une ligne prête à dessiner ; text == null ⇒ séparateur de section. */
    public record Line(OrderedText text, int argb) {}

    private static final Line SEP = new Line(null, 0);

    // palette cohérente avec la DA du tooltip
    private static final int BODY = 0xFF6B5B48;      // texte courant (encre douce sur crème)
    private static final int ACTIVE = 0xFF3E8A55;    // bonus actif (vert profond)
    private static final int INACTIVE = 0xFF8A7A62;  // bonus inactif / hint
    private static final int GOLD = 0xFFA8792E;      // économie (or foncé lisible sur crème)
    private static final int STAT = 0xFF3D2A1C;      // chiffres (encre principale)
    private static final int LOCKED = 0xFFA3372A;    // prérequis non atteint (rouge brique)

    private static final Style FONT =
            Style.EMPTY.withFont(Identifier.of("harbor", "smooth"));
    private static final int WRAP_WIDTH = 200;

    /** fournisseur : ajoute ses lignes pour un stack (shift = détails). */
    public interface Provider {
        void append(ItemStack stack, boolean shift);
    }

    private static final List<Provider> PROVIDERS = new ArrayList<>();

    // ── cache par stack ───────────────────────────────────────────────
    private static ItemStack lastStack;
    private static boolean lastShift;
    private static int staleFrames;
    private static final List<Line> LINES = new ArrayList<>();
    private static boolean sectionOpen;   // vrai dès qu'une ligne de la section courante existe
    private static boolean hasHidden;     // des détails existent derrière ⇧

    private HarborTooltipInfo() {}

    /** lignes à afficher pour ce stack — liste cachée, ne pas modifier. */
    public static List<Line> get(ItemStack stack) {
        boolean shift = Screen.hasShiftDown();
        if (stack == lastStack && shift == lastShift && ++staleFrames < 20) return LINES;
        lastStack = stack;
        lastShift = shift;
        staleFrames = 0;
        LINES.clear();
        hasHidden = false;
        if (PROVIDERS.isEmpty()) registerDefaults();
        for (Provider p : PROVIDERS) {
            sectionOpen = false;
            p.append(stack, shift);
        }
        if (hasHidden && !shift) {
            sectionOpen = false;
            add(Text.translatable("harbor.tooltip.more").setStyle(FONT), INACTIVE);
        }
        return LINES;
    }

    // ── helpers de construction ───────────────────────────────────────

    private static void add(Text t, int argb) {
        if (!sectionOpen) {
            if (!LINES.isEmpty()) LINES.add(SEP);
            sectionOpen = true;
        }
        LINES.add(new Line(t.asOrderedText(), argb));
    }

    /** ligne longue : wrap sur la largeur du tooltip. */
    private static void addWrapped(Text t, int argb) {
        var tr = MinecraftClient.getInstance().textRenderer;
        for (OrderedText o : tr.wrapLines(t, WRAP_WIDTH)) {
            if (!sectionOpen) {
                if (!LINES.isEmpty()) LINES.add(SEP);
                sectionOpen = true;
            }
            LINES.add(new Line(o, argb));
        }
    }

    private static Text tr(String key, Object... args) {
        return Text.translatable(key, args).setStyle(FONT);
    }

    private static Text lit(String s) {
        return Text.literal(s).setStyle(FONT);
    }

    private static String fmt(double v) {
        String s = String.format("%.1f", v);
        return s.endsWith(".0") || s.endsWith(",0") ? s.substring(0, s.length() - 2) : s;
    }

    // ── fournisseurs par défaut ───────────────────────────────────────

    private static void registerDefaults() {
        PROVIDERS.add(HarborTooltipInfo::jobGate);
        PROVIDERS.add(HarborTooltipInfo::gun);
        PROVIDERS.add(HarborTooltipInfo::foodAndDrink);
        PROVIDERS.add(HarborTooltipInfo::armorSet);
        PROVIDERS.add(HarborTooltipInfo::emeraldEnchants);
        PROVIDERS.add(HarborTooltipInfo::hammer);
        PROVIDERS.add(HarborTooltipInfo::staticDesc);
        PROVIDERS.add(HarborTooltipInfo::marketSell);
    }

    // ── déblocage par métier ──────────────────────────────────────────

    /**
     * UNE ligne, jamais trois : « ⛏ Mineur · niv. 15 requis (tu es niv. 9) ».
     * Verte si le joueur y a droit, rouge sinon. Si son niveau n'est pas connu
     * côté client (aucun /metiers ouvert ni gain d'XP depuis la connexion), on
     * n'affiche QUE le prérequis — mieux vaut moins que faux.
     */
    private static void jobGate(ItemStack stack, boolean shift) {
        int job = JobTooltipStyle.jobOf(stack);
        if (job < 0) return;
        int req = JobTooltipStyle.reqLevel(stack);
        int have = JobTooltipStyle.playerLevel(job);
        String head = JobsUi.EMOJI[job] + " " + JobTooltipStyle.name(job) + " · ";
        if (have < 0) {
            add(lit(head + "niv. " + req + " requis"), JobTooltipStyle.color(job));
        } else if (have >= req) {
            add(lit(head + "débloqué (niv. " + have + ")"), ACTIVE);
        } else {
            add(lit(head + "niv. " + req + " requis (tu es niv. " + have + ")"), LOCKED);
        }
    }

    // ── armes à poudre ────────────────────────────────────────────────

    private static void gun(ItemStack stack, boolean shift) {
        if (!(stack.getItem() instanceof PirateGunItem gun)) return;

        // dégâts (× plombs) + portée
        if (gun.pellets() > 1) {
            add(tr("harbor.tooltip.gun.pellets", fmt(gun.damage()), gun.pellets(),
                    fmt(gun.damage() * gun.pellets())), STAT);
        } else {
            add(tr("harbor.tooltip.gun.damage", fmt(gun.damage()), fmt(gun.range())), STAT);
        }

        // chargeur + munition consommée
        Item ammo = gun.ammo();
        add(tr("harbor.tooltip.gun.mag", PirateGunItem.loadedAmmo(stack), gun.magSize(),
                ammo != null ? ammo.getName() : lit("—")), BODY);

        if (shift) {
            // cadence + recharge
            double rate = 20.0 / Math.max(1, gun.cooldownTicks());
            add(tr("harbor.tooltip.gun.rate", fmt(rate), fmt(gun.reloadTicks() / 20.0)), BODY);
            // précision hanche → visée + zoom
            add(tr("harbor.tooltip.gun.ads", fmt(gun.spreadDeg()),
                    fmt(gun.spreadDeg() * gun.adsSpreadFactor()),
                    Math.round(gun.adsZoom() * 100)), BODY);
            if (gun.burstCount() > 1) {
                add(tr("harbor.tooltip.gun.burst", gun.burstCount()), BODY);
            }
        } else {
            hasHidden = true;
        }
    }

    // ── nourriture & boissons ─────────────────────────────────────────

    private static void foodAndDrink(ItemStack stack, boolean shift) {
        FoodComponent food = stack.get(DataComponentTypes.FOOD);
        if (food != null) {
            add(tr("harbor.tooltip.food", food.nutrition(), fmt(food.saturation())), STAT);
            for (FoodComponent.StatusEffectEntry e : food.effects()) {
                var inst = e.effect();
                String secs = fmt(inst.getDuration() / 20.0);
                Text name = inst.getEffectType().value().getName();
                if (e.probability() < 1f) {
                    add(tr("harbor.tooltip.food.effect.chance", name, secs,
                            Math.round(e.probability() * 100)), INACTIVE);
                } else {
                    add(tr("harbor.tooltip.food.effect", name, secs), ACTIVE);
                }
            }
        }
        // hydratation (système de soif)
        if (stack.getItem() instanceof JuiceItem juice) {
            add(tr("harbor.tooltip.hydration", fmt(juice.hydration())), STAT);
        } else if (stack.getItem() instanceof CanteenItem canteen) {
            // gourde : on distingue TOUJOURS l'eau douce de l'eau salée — se
            // tromper de gourde en pleine mer doit être impossible.
            if (CanteenItem.isSalt(stack)) {
                add(tr("harbor.tooltip.sips.salt", CanteenItem.water(stack), canteen.capacity()), GOLD);
                add(tr("harbor.tooltip.salt.fix"), BODY);
            } else {
                add(tr("harbor.tooltip.sips", CanteenItem.water(stack), canteen.capacity()), STAT);
                if (shift) add(tr("harbor.tooltip.sips.detail"), BODY);
                else hasHidden = true;
            }
        } else if (stack.getItem() instanceof gg.echelon.harbor.item.WaterFlaskItem flask) {
            if (flask.salty()) {
                add(tr("harbor.tooltip.saltwater"), GOLD);
                add(tr("harbor.tooltip.salt.fix"), BODY);
            } else {
                add(tr("harbor.tooltip.hydration", fmt(flask.hydration())), STAT);
                add(tr("harbor.tooltip.freshwater"), BODY);
            }
        }
    }

    // ── bonus de set d'armure ─────────────────────────────────────────

    /** id du set d'une pièce : sets Harbor (+zircon) puis les 5 sets gemme. */
    private static String setIdOf(Item item) {
        String s = HarborArmor.setOf(item);
        if (s != null) return s;
        if (item instanceof ArmorItem armor) {
            for (HarborOres.OreSet os : HarborOres.SETS) {
                if (armor.getMaterial() == os.armorMat()) return os.id();
            }
        }
        return null;
    }

    private static void armorSet(ItemStack stack, boolean shift) {
        String set = setIdOf(stack.getItem());
        if (set == null) return;

        // pièces du même set actuellement portées
        int worn = 0;
        var pl = MinecraftClient.getInstance().player;
        if (pl != null) {
            for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD,
                    EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
                if (set.equals(setIdOf(pl.getEquippedStack(slot).getItem()))) worn++;
            }
        }
        boolean active = worn >= 4;
        int color = active ? ACTIVE : INACTIVE;
        add(tr("harbor.tooltip.set", worn), color);
        addWrapped(tr("harbor.set." + set), color);
        if ("wetsuit".equals(set)) {
            addWrapped(tr("harbor.tooltip.set.wetsuit.extra"), color);
        }
    }

    // ── enchantements Émeraude : la mécanique, pas juste le nom ───────

    private static void emeraldEnchants(ItemStack stack, boolean shift) {
        appendHarborEnchants(stack.get(DataComponentTypes.ENCHANTMENTS), shift);
        appendHarborEnchants(stack.get(DataComponentTypes.STORED_ENCHANTMENTS), shift);
    }

    private static void appendHarborEnchants(ItemEnchantmentsComponent ench, boolean shift) {
        if (ench == null || ench.isEmpty()) return;
        for (var e : ench.getEnchantmentEntries()) {
            RegistryEntry<Enchantment> entry = e.getKey();
            Identifier id = entry.getKey().map(k -> k.getValue()).orElse(null);
            if (id == null || !"harbor".equals(id.getNamespace())) continue;
            if (!shift) {
                hasHidden = true;
                continue;
            }
            // « Nom — effet » : le nom garde sa couleur verte, la description
            // hérite du gris du corps (drawText ne colore que le non-stylé).
            Text line = Text.empty().setStyle(FONT)
                    .append(Enchantment.getName(entry, e.getIntValue()).copy()
                            .setStyle(FONT.withColor(ACTIVE & 0xFFFFFF)))
                    .append(lit(" — "))
                    .append(tr("harbor.enchant." + id.getPath() + ".desc"));
            addWrapped(line, BODY);
        }
    }

    // ── marteaux Ex Nihilo ────────────────────────────────────────────

    private static void hammer(ItemStack stack, boolean shift) {
        if (!(stack.getItem() instanceof HammerItem h)) return;
        addWrapped(tr("harbor.tooltip.hammer"), BODY);
        if (h.doubleChance() > 0) {
            add(tr("harbor.tooltip.hammer.double", Math.round(h.doubleChance() * 100)), ACTIVE);
        }
    }

    // ── descriptions « ce que ça fait » (blocs & outils spéciaux) ─────

    private static Map<Item, String> descMap;

    private static void buildDescMap() {
        descMap = new HashMap<>();
        BiConsumer<Item, String> d = (item, key) -> {
            if (item != null) descMap.put(item, "harbor.tooltip.desc." + key);
        };
        // machines & blocs à mécanique
        d.accept(HarborRaftItems.GRILL_ITEM, "grill");
        d.accept(HarborRaftItems.RAIN_COLLECTOR_ITEM, "rain_collector");
        d.accept(HarborRaftItems.HAMMOCK_ITEM, "hammock");
        d.accept(HarborBlocks.PURIFIER_ITEM, "purifier");
        d.accept(gg.echelon.harbor.HarborNewItems.DARK_BEACON_ITEM, "dark_beacon");
        d.accept(HarborBlocks.COLLECTOR_ITEM, "collector");
        d.accept(HarborExNihilo.SIEVE_ITEM, "sieve");
        d.accept(HarborExNihilo.CRUCIBLE_ITEM, "crucible");
        d.accept(HarborExNihilo.WOOD_CRUCIBLE_ITEM, "wood_crucible");
        d.accept(HarborExNihilo.COMPOST_BARREL_ITEM, "compost_barrel");
        d.accept(HarborExNihilo.DUST, "dust");
        d.accept(HarborBlocks.GREEN_REDSTONE_ITEM, "green_redstone");
        d.accept(HarborBlocks.SONAR_ITEM, "sonar");
        d.accept(HarborBlocks.HELM_ITEM, "helm");
        d.accept(HarborBlocks.COMPUTER_ITEM, "computer");
        d.accept(HarborBlocks.ANTENNA_ITEM, "antenna");
        d.accept(HarborBlocks.CANNON_ITEM, "cannon");
        d.accept(HarborBlocks.FISHING_NET_ITEM, "fishing_net");
        d.accept(HarborBlocks.SEA_PLANTER_ITEM, "sea_planter");
        d.accept(HarborBlocks.OFFSHORE_RIG_ITEM, "offshore_rig");
        d.accept(HarborBlocks.EXPLOSIVE_BARREL_ITEM, "explosive_barrel");
        d.accept(HarborBlocks.BANANA_PALM_ITEM, "banana_palm");
        d.accept(HarborBlocks.CRATE_ITEM, "crate");
        d.accept(gg.echelon.harbor.HarborFoods.WHOLE_COCONUT, "whole_coconut");
        d.accept(gg.echelon.harbor.HarborFoods.COCONUT_MILK, "coconut_milk");
        // systèmes longtemps restés MUETS : le tooltip est souvent le seul
        // endroit où le joueur peut apprendre qu'ils existent.
        d.accept(HarborBlocks.LAB_ITEM, "lab");
        d.accept(gg.echelon.harbor.HarborRunes.RUNE_TABLE_ITEM, "rune_table");
        d.accept(gg.echelon.harbor.game.RelicForge.RELIC_FORGE_ITEM, "relic_forge");
        d.accept(gg.echelon.harbor.game.CombatTower.GATE_ITEM, "tower_gate");
        d.accept(gg.echelon.harbor.HarborNewItems.LIGHTHOUSE_ITEM, "lighthouse");
        d.accept(gg.echelon.harbor.HarborNewItems.HATCHERY_ITEM, "hatchery");
        d.accept(gg.echelon.harbor.HarborCrane.CRANE_ITEM, "crane");
        d.accept(gg.echelon.harbor.HarborLuckyBlock.LUCKY_BLOCK_ITEM, "lucky_block");
        d.accept(gg.echelon.harbor.HarborNewItems.LAB_TOKEN, "lab_token");
        // outils & objets spéciaux
        d.accept(HarborBlocks.CRATE_KEY, "crate_key");
        d.accept(HarborBlocks.TREASURE_MAP, "treasure_map");
        d.accept(HarborBlocks.DUNGEON_MAP, "dungeon_map");
        d.accept(HarborBlocks.RUM_BOTTLE, "rum_bottle");
        d.accept(HarborBlocks.FLOAT_VEST, "float_vest");
        d.accept(HarborBlocks.DIVING_HELMET, "diving_helmet");
        d.accept(HarborBlocks.HARPOON, "harpoon");
        d.accept(HarborBlocks.HARPOON_GUN, "harpoon_gun");
        d.accept(HarborBlocks.RAFT_HOOK, "raft_hook");
        d.accept(HarborRaftItems.LIFEBUOY, "lifebuoy");
        d.accept(HarborRaftItems.BACKPACK, "backpack");
        d.accept(HarborRaftItems.PAINT_BRUSH, "paint_brush");
        // munitions : quelles armes s'en servent
        d.accept(HarborBlocks.LIGHT_BULLETS, "ammo_light");
        d.accept(HarborBlocks.HEAVY_BULLETS, "ammo_heavy");
        d.accept(HarborBlocks.CARTRIDGES, "ammo_cartridges");
        // ressources notables : d'où ça vient
        d.accept(HarborBlocks.ECHELONIUM, "echelonium");
        d.accept(HarborBlocks.GOLDEN_TREASURE, "golden_treasure");
    }

    /**
     * Clé i18n « ce que ça fait » de cet item, ou {@code null}. Exposée pour
     * que le WAILA (Lunette d'inspection) réutilise CE corpus au lieu d'en
     * recréer un second qui divergerait.
     */
    public static String descKey(Item item) {
        if (descMap == null) buildDescMap();
        return descMap.get(item);
    }

    private static void staticDesc(ItemStack stack, boolean shift) {
        if (descMap == null) buildDescMap();
        String key = descMap.get(stack.getItem());
        if (key != null) addWrapped(tr(key), BODY);
    }

    // ── économie : prix de vente HarborOS ─────────────────────────────

    private static Map<Item, Integer> sellUnit;
    private static int sellCatalogSize = -1;

    private static void buildSellMap() {
        sellUnit = new HashMap<>();
        sellCatalogSize = Market.CATALOG.size();
        for (Market.Entry e : Market.CATALOG) {
            int unit = Math.max(1, Math.round(e.basePrice() * 0.4f / e.stack().getCount()));
            sellUnit.putIfAbsent(e.stack().getItem(), unit);
        }
        if (HarborBlocks.ECHELONIUM != null) sellUnit.put(HarborBlocks.ECHELONIUM, 12);
    }

    private static void marketSell(ItemStack stack, boolean shift) {
        // le catalogue est rempli à l'init : on (re)construit s'il a changé
        if (sellUnit == null || sellCatalogSize != Market.CATALOG.size()) buildSellMap();
        Integer unit = sellUnit.get(stack.getItem());
        if (unit == null) return;
        add(tr("harbor.tooltip.sell", unit), GOLD);
    }
}
