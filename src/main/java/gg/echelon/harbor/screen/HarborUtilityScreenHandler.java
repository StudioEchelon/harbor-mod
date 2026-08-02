package gg.echelon.harbor.screen;

import gg.echelon.harbor.HarborMachines;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.ArrayPropertyDelegate;
import net.minecraft.screen.PropertyDelegate;
import net.minecraft.screen.ScreenHandler;

/**
 * ScreenHandler des machines à ÉTAT (spawner, écloserie, phares, totem,
 * épouvantail) : AUCUN slot — que des propriétés synchronisées et, pour le
 * spawner, trois boutons de réglage. <b>Le layout est calculé ici et réutilisé
 * par l'écran client</b> (même doctrine que {@link HarborMachineScreenHandler} :
 * une seule source de vérité pour les coordonnées).
 */
public class HarborUtilityScreenHandler extends ScreenHandler {

    // ── métriques (unités GUI, mêmes valeurs que l'écran machine) ─────────
    public static final int INSET = 13;
    public static final int BAND_H = 30;
    public static final int GAP = 6;
    public static final int ROW_H = 12;
    public static final int BTN_H = 16;
    public static final int HELP_H = 36;
    public static final int CONTENT_W = 216;
    /** jauge verticale dans la plaque d'état, collée à droite. */
    public static final int GAUGE_W = 8;

    // ── boutons du SPAWNER (ClickButtonC2SPacket) ─────────────────────────
    public static final int BTN_MAINTAIN = 0;
    public static final int BTN_INTERVAL = 1;
    public static final int BTN_RADIUS = 2;

    public final UtilityKind kind;
    private final PropertyDelegate props;
    private final UtilityMachine machine;   // null côté client

    /** ctor CLIENT. */
    public HarborUtilityScreenHandler(int syncId, PlayerInventory playerInventory, UtilityKind kind) {
        this(syncId, playerInventory, kind, new ArrayPropertyDelegate(UtilityKind.PROPS), null);
    }

    /** ctor SERVEUR : branché sur le vrai BlockEntity. */
    public HarborUtilityScreenHandler(int syncId, PlayerInventory playerInventory, UtilityKind kind,
                                      PropertyDelegate props, UtilityMachine machine) {
        super(HarborMachines.UTILITY_SCREEN_HANDLER, syncId);
        this.kind = kind;
        this.props = props;
        this.machine = machine;
        checkDataCount(props, UtilityKind.PROPS);
        addProperties(props);
    }

    /** propriété brute {@code 0..7} — la sémantique dépend du {@link #kind}. */
    public int prop(int index) { return props.get(index); }

    // ══ LAYOUT — mot-symbole à cheval, bandeau, plaque d'état, aide ═══════
    /** part de la largeur du cadre occupée par le mot-symbole (maquette). */
    private static final float WORD_RATIO = 0.60f;
    /** rapport hauteur/largeur de l'encre réelle du PNG (1877 × 717). */
    private static final float WORD_AR = 717f / 1877f;

    public int bgWidth() { return CONTENT_W + INSET * 2; }

    public int wordW() { return Math.round(bgWidth() * WORD_RATIO); }

    public int wordH() { return Math.round(wordW() * WORD_AR); }

    public int wordOverhang() { return wordH() / 2; }

    public int wordDip() { return wordH() - wordOverhang(); }

    public int bandY() { return Math.max(INSET, wordDip() + 5); }

    public int statsY() { return bandY() + BAND_H + GAP; }

    public int statsH() { return kind.rows() * ROW_H + 10; }

    public int btnY() { return statsY() + statsH() + GAP; }

    public int helpY() { return btnY() + (kind.hasButtons() ? BTN_H + GAP : 0); }

    public int bgHeight() { return helpY() + HELP_H + INSET; }

    /** jauge verticale, à droite DANS la plaque d'état. */
    public int gaugeX() { return INSET + CONTENT_W - GAUGE_W - 6; }

    public int gaugeY() { return statsY() + 5; }

    public int gaugeH() { return statsH() - 10; }

    /** trois boutons de réglage, répartis sur la largeur. */
    public int btnW() { return (CONTENT_W - 2 * GAP) / 3; }

    public int btnX(int i) { return INSET + i * (btnW() + GAP); }

    // ══ plomberie ScreenHandler ═══════════════════════════════════════════
    @Override
    public boolean onButtonClick(PlayerEntity player, int id) {
        return machine != null && machine.utilityButton(id);
    }

    @Override
    public ItemStack quickMove(PlayerEntity player, int slotIndex) { return ItemStack.EMPTY; }

    @Override
    public boolean canUse(PlayerEntity player) {
        return machine == null || machine.utilityCanUse(player);
    }
}
