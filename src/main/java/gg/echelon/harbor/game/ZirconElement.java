package gg.echelon.harbor.game;

import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.DyedColorComponent;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.text.Text;
import net.minecraft.util.TypedActionResult;

import java.util.HashSet;
import java.util.Set;

/**
 * THÈME ÉLÉMENTAIRE DU MATÉRIEL EN ZIRCON — système ADDITIF et INDÉPENDANT du
 * système de modes MARÉE/TEMPÊTE/ABYSSE/BRUME de {@link Zircon} (touche Z,
 * armure complète uniquement). Ici : chaque PIÈCE (arme, outil, arc, bâton,
 * pièce d'armure) porte son propre thème fire/ice/magic, stocké dans son
 * propre NBT ({@link #KEY}) via CUSTOM_DATA — ne collisionne jamais avec la
 * clé de mode de {@code Zircon.java}.
 *
 * <p>Bascule : SNEAK + clic-droit sur n'importe quel item en zircon THÉMÉ
 * (enregistré via {@link #registerThemed(Item)}) fait cycler
 * fire → ice → magic → fire, avec message action-bar. Capté via
 * {@link UseItemCallback}, qui s'exécute AVANT {@code Item#use()} : un item
 * qui gère lui-même son clic-droit (arc, bâton) n'est donc jamais atteint
 * quand le joueur est accroupi, ce qui sert aussi de trigger distinct pour
 * le bâton (sneak = cycle thème, clic simple = incantation).</p>
 */
public final class ZirconElement {

    private ZirconElement() {}

    public static final String KEY = "zircon_element";

    public enum El { FIRE, ICE, MAGIC }

    private static final Set<Item> THEMED = new HashSet<>();

    /**
     * Items dont le thème doit AUSSI se voir : leur {@code DYED_COLOR} suit le
     * thème. Le matériau d'armure zircon déclare sa couche {@code dyeable=true}
     * (HarborBlocks:366-367), donc la pièce PORTÉE se teinte réellement sur le
     * corps du joueur ; l'icône d'inventaire est teintée côté client par le
     * fournisseur de couleur de {@code ZirconDyeClient}.
     */
    private static final Set<Item> DYED = new HashSet<>();

    /** un item en zircon qui supporte le thème s'enregistre ici (une fois, à l'init). */
    public static void registerThemed(Item item) {
        THEMED.add(item);
    }

    /** en plus du thème : la pièce CHANGE DE COULEUR (armure). */
    public static void registerDyed(Item item) {
        DYED.add(item);
    }

    public static boolean isDyed(Item item) { return DYED.contains(item); }

    /** teinte associée à un thème — la même à l'écran et sur le corps. */
    public static int color(El el) {
        return switch (el) {
            case FIRE -> 0xE2542B;   // braise
            case ICE -> 0x4FC3E8;    // glace
            case MAGIC -> 0xB559E0;  // arcane
        };
    }

    /**
     * (Ré)aligne la teinte d'une pièce sur son thème. Idempotent et sans écriture
     * si rien ne change — appelé au cycle ET par le tick d'aura, pour rattraper
     * les pièces fabriquées avant l'existence de la teinte.
     *
     * @return true si la pile a été modifiée
     */
    public static boolean syncDye(ItemStack stack) {
        if (!DYED.contains(stack.getItem())) return false;
        int want = color(get(stack));
        DyedColorComponent cur = stack.get(DataComponentTypes.DYED_COLOR);
        if (cur != null && cur.rgb() == want && !cur.showInTooltip()) return false;
        stack.set(DataComponentTypes.DYED_COLOR, new DyedColorComponent(want, false));
        return true;
    }

    public static El get(ItemStack stack) {
        NbtComponent c = stack.get(DataComponentTypes.CUSTOM_DATA);
        if (c == null) return El.FIRE;
        String v = c.copyNbt().getString(KEY);
        if (v == null || v.isEmpty()) return El.FIRE;
        try {
            return El.valueOf(v);
        } catch (IllegalArgumentException e) {
            return El.FIRE;
        }
    }

    public static void set(ItemStack stack, El el) {
        NbtComponent c = stack.get(DataComponentTypes.CUSTOM_DATA);
        NbtCompound nbt = c != null ? c.copyNbt() : new NbtCompound();
        nbt.putString(KEY, el.name());
        stack.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(nbt));
    }

    public static El cycle(ItemStack stack) {
        El cur = get(stack);
        El next = switch (cur) {
            case FIRE -> El.ICE;
            case ICE -> El.MAGIC;
            case MAGIC -> El.FIRE;
        };
        set(stack, next);
        syncDye(stack);           // l'armure change VISIBLEMENT de couleur
        return next;
    }

    public static String icon(El el) {
        return switch (el) {
            case FIRE -> "🔥";   // 🔥
            case ICE -> "❄";          // ❄
            case MAGIC -> "✨";        // ✨
        };
    }

    public static String label(El el) {
        return switch (el) {
            case FIRE -> "§cFeu";
            case ICE -> "§bGlace";
            case MAGIC -> "§dMagie";
        };
    }

    public static void init() {
        UseItemCallback.EVENT.register((player, world, hand) -> {
            ItemStack stack = player.getStackInHand(hand);
            if (!player.isSneaking() || !THEMED.contains(stack.getItem())) {
                return TypedActionResult.pass(stack);
            }
            if (!world.isClient) {
                El el = cycle(stack);
                player.sendMessage(Text.literal(icon(el) + " Thème " + label(el)), true);
            }
            return TypedActionResult.success(stack, world.isClient);
        });
    }
}
