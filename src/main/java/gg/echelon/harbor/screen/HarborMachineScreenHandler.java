package gg.echelon.harbor.screen;

import gg.echelon.harbor.HarborMachines;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.inventory.Inventory;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.ArrayPropertyDelegate;
import net.minecraft.screen.PropertyDelegate;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;

/**
 * ScreenHandler GÉNÉRIQUE des machines Harbor (grill, tamis, creusets, compost,
 * purificateur, récupérateur, filet, collecteur, vivier, alambic, table de
 * runes, grue).
 *
 * <p>Un seul handler paramétré par un {@link MachineKind} : n entrées filtrées,
 * m sorties en lecture seule, un PropertyDelegate {progress, max, fuel, fuelMax}
 * (8 valeurs pour la grue). <b>Le layout est calculé ici et RÉUTILISÉ par
 * l'écran client</b> — une seule source de vérité pour les coordonnées, et
 * surtout : {@code HandledScreen} lit {@code slot.x/y} à la fois pour dessiner
 * ET pour tester le clic, donc rendu et zone cliquable ne peuvent pas diverger.
 *
 * <p>LAYOUT PAYSAGE (cadre {@code machine_back.png}) — quatre zones :
 * <ol>
 *   <li>bandeau d'identité en haut (nom + phrase d'état), pleine largeur ;</li>
 *   <li>flux horizontal au centre-gauche : entrées → flèche → sorties ;</li>
 *   <li>carburant en bas-gauche : slot + jauge verticale collée ;</li>
 *   <li>zone libre à droite : encart d'aide, ou grille de butin (filet,
 *       collecteur, grue) + bouton de zone.</li>
 * </ol>
 * Les machines SANS entrée (filet, collecteur, grue) n'ont pas de flux : leur
 * grille de butin occupe toute la largeur du corps.
 *
 * <p>Toute la transformation reste dans le BlockEntity, côté serveur.
 */
public class HarborMachineScreenHandler extends ScreenHandler {

    // ── métriques de base (unités GUI) ───────────────────────────────────
    public static final int SLOT = 18;
    /** marge du bord du cadre à la surface plate intérieure (mesurée sur
     *  {@code machine_back.png} : bordure 20 px + biseau 35 px + rayon de coin
     *  ~74 px, à l'échelle de blit retenue). */
    public static final int INSET = 13;
    /** hauteur du bandeau d'identité (nom + phrase d'état). */
    public static final int BAND_H = 30;
    /** gouttière standard entre deux blocs. */
    public static final int GAP = 6;
    /** gouttière corps → inventaire joueur. */
    public static final int BODY_GAP = 8;
    /** inventaire joueur : 9 colonnes, 3 rangées + hotbar décollée de 4. */
    public static final int INV_W = 9 * SLOT;          // 162
    public static final int INV_H = 3 * SLOT + 4 + SLOT; // 76
    /** largeur de la flèche de progression (elle EST la barre). */
    public static final int ARROW_W = 30;
    /** respiration autour de la flèche. */
    public static final int FLOW_GAP = 7;
    /** jauge de carburant verticale : largeur + collage au slot. */
    public static final int GAUGE_W = 7;
    public static final int GAUGE_GAP = 3;
    /** largeur de l'encart d'aide (zone libre des machines à flux). */
    public static final int HELP_W = 118;
    public static final int HELP_GAP = 10;
    /** largeur minimale du contenu — garantit le format PAYSAGE du cadre. */
    public static final int CONTENT_MIN_W = 216;
    /** hauteur minimale du corps (sinon l'encart d'aide est une fente). */
    public static final int BODY_MIN_H = 46;

    // ── bandeau spécifique GRUE (bouton zone + panneau d'état) ───────────
    /** id de bouton « afficher / masquer l'anneau de zone » (ClickButtonC2SPacket). */
    public static final int BTN_ZONE = 0;
    public static final int BTN_H = 16;
    public static final int BTN_W = 96;
    /** hauteur réservée aux 2 lignes d'état de la grue, sous les slots. */
    public static final int CRANE_INFO_H = 22;

    public final MachineKind kind;
    private final Inventory inventory;
    private final PropertyDelegate props;

    /** slot de sortie : on peut prendre, jamais poser. */
    private static class OutputSlot extends Slot {
        OutputSlot(Inventory inv, int index, int x, int y) { super(inv, index, x, y); }
        @Override public boolean canInsert(ItemStack stack) { return false; }
    }

    /** slot d'entrée : filtré par le MachineKind (état « invalide » lisible). */
    private static class InputSlot extends Slot {
        private final MachineKind kind;
        private final int machineIndex;
        InputSlot(Inventory inv, int index, int x, int y, MachineKind kind) {
            super(inv, index, x, y);
            this.kind = kind;
            this.machineIndex = index;
        }
        @Override public boolean canInsert(ItemStack stack) {
            return !stack.isEmpty() && kind.acceptsAt(machineIndex, stack);
        }
    }

    /** ctor CLIENT : inventaire fantôme de la bonne taille. */
    public HarborMachineScreenHandler(int syncId, PlayerInventory playerInventory, MachineKind kind) {
        this(syncId, playerInventory, new SimpleInventory(kind.slotCount()), kind,
                new ArrayPropertyDelegate(kind.propCount()));
    }

    /** ctor SERVEUR : branché sur le vrai BlockEntity. */
    public HarborMachineScreenHandler(int syncId, PlayerInventory playerInventory, Inventory inventory,
                                      MachineKind kind, PropertyDelegate props) {
        super(HarborMachines.MACHINE_SCREEN_HANDLER, syncId);
        this.kind = kind;
        this.inventory = inventory;
        this.props = props;
        checkSize(inventory, kind.slotCount());
        checkDataCount(props, kind.propCount());
        inventory.onOpen(playerInventory.player);

        // ── entrées : ingrédients sur la ligne de flux, carburant en dessous ──
        int ingY = bodyY() + (flowH() - SLOT) / 2;
        for (int i = 0; i < kind.inputs(); i++) {
            int cx, cy;
            if (i == fuelIndex()) { cx = fuelCellX(); cy = fuelCellY(); }
            else { cx = flowX() + ingOrdinal(i) * SLOT; cy = ingY; }
            addSlot(new InputSlot(inventory, i, cx + 1, cy + 1, kind));
        }

        // ── sorties : après la flèche (flux), ou grille de butin (zone libre) ──
        for (int j = 0; j < kind.outputs(); j++) {
            int cx, cy;
            if (flowMode()) {
                int c = Math.max(1, flowOutCols());
                cx = outFlowX() + (j % c) * SLOT;
                cy = bodyY() + (j / c) * SLOT;
            } else {
                int c = Math.max(1, freeCols());
                cx = freeX() + (j % c) * SLOT;
                cy = freeY() + (j / c) * SLOT;
            }
            addSlot(new OutputSlot(inventory, kind.inputs() + j, cx + 1, cy + 1));
        }

        // ── inventaire joueur 9×3 + hotbar ───────────────────────────
        int invX = invX();
        int invY = invY();
        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 9; c++) {
                addSlot(new Slot(playerInventory, c + r * 9 + 9, invX + c * SLOT + 1, invY + r * SLOT + 1));
            }
        }
        for (int c = 0; c < 9; c++) {
            addSlot(new Slot(playerInventory, c, invX + c * SLOT + 1, invY + 3 * SLOT + 4 + 1));
        }

        addProperties(props);
    }

    // ══ LAYOUT — source de vérité partagée avec l'écran client ═══════════
    // Tout ne dépend que de `kind` : appelable dès le constructeur.

    /** la machine a-t-elle un flux entrée → flèche → sortie ? */
    public boolean flowMode() { return kind.inputs() > 0; }

    /** index du slot carburant parmi les entrées (-1 si aucun). */
    public int fuelIndex() { return kind.fuelSlot(); }

    public boolean hasFuelSlot() { return fuelIndex() >= 0; }

    /** entrées « ingrédient » : toutes les entrées sauf le carburant. */
    public int ingCount() { return kind.inputs() - (hasFuelSlot() ? 1 : 0); }

    /** rang d'une entrée sur la ligne de flux (le carburant n'y figure pas). */
    private int ingOrdinal(int inputIndex) {
        int f = fuelIndex();
        return (f >= 0 && inputIndex > f) ? inputIndex - 1 : inputIndex;
    }

    /** colonnes de la grille de sortie POSÉE DANS LE FLUX (≤ 4 sorties). */
    public int flowOutCols() {
        int o = kind.outputs();
        if (o == 0) return 0;
        return o <= 2 ? 1 : (o <= 4 ? 2 : 3);
    }

    public int flowOutRows() {
        int c = flowOutCols();
        return c == 0 ? 0 : (kind.outputs() + c - 1) / c;
    }

    /** colonnes de la grille de BUTIN (zone libre, machines sans entrée). */
    public int freeCols() {
        int o = kind.outputs();
        if (o == 0) return 0;
        if (kind == MachineKind.CRANE || o == 9) return 9;   // grue, foreuse : une seule rangée
        return o <= 5 ? o : 8;
    }

    public int freeRows() {
        int c = freeCols();
        return c == 0 ? 0 : (kind.outputs() + c - 1) / c;
    }

    /** hauteur de la ligne de flux (au moins un slot). */
    public int flowH() { return Math.max(SLOT, flowOutRows() * SLOT); }

    /** jauge de CHARGES posée SOUS le flux (concasseur / scie : carburant versé
     *  par clic droit sur le bloc, pas de slot). Horizontale, pleine largeur. */
    public boolean chargeGaugeBelowFlow() {
        return flowMode() && !hasFuelSlot() && kind.chargeFuel();
    }

    public int bodyH() {
        if (flowMode()) {
            int extra = hasFuelSlot() ? GAP + SLOT
                    : chargeGaugeBelowFlow() ? GAP + GAUGE_W + 2 : 0;
            return Math.max(BODY_MIN_H, flowH() + extra);
        }
        // bandeau haut commun : flèche de progression (+ bouton de zone pour la grue)
        int h = BTN_H + GAP + freeRows() * SLOT;
        if (kind == MachineKind.CRANE) h += GAP + CRANE_INFO_H;
        return Math.max(BODY_MIN_H, h);
    }

    /** largeur de la ligne de flux (ingrédients + flèche + sorties). */
    public int flowRowW() {
        int w = ingCount() * SLOT + FLOW_GAP + ARROW_W;
        if (flowOutCols() > 0) w += FLOW_GAP + flowOutCols() * SLOT;
        return w;
    }

    /** largeur de la colonne de flux (la ligne, ou le bloc carburant). */
    public int flowW() {
        return Math.max(flowRowW(), hasFuelSlot() ? SLOT + GAUGE_GAP + GAUGE_W : 0);
    }

    public int bodyW() {
        if (flowMode()) return flowW() + HELP_GAP + HELP_W;
        int w = freeCols() * SLOT;
        if (kind == MachineKind.CRANE) w = Math.max(w, BTN_W + GAUGE_W + GAUGE_GAP);
        return w;
    }

    /** largeur utile intérieure : jamais moins que l'inventaire ni que le
     *  minimum paysage — c'est ce qui garantit un cadre plus large que haut. */
    public int contentW() {
        return Math.max(Math.max(CONTENT_MIN_W, INV_W), bodyW());
    }

    public int contentX() { return INSET; }

    // ── MOT-SYMBOLE À CHEVAL SUR LE BORD HAUT ────────────────────────────
    // Même traitement que le logo du menu échap / du wiki : le graffiti n'est
    // pas posé DANS le cadre, il l'enjambe. Proportions de la maquette du
    // patron : largeur = 60 % du cadre, moitié au-dessus / moitié dedans.
    // Ne dépend QUE de bgWidth() (donc de contentW()) : aucun cycle avec
    // bandY(), qui en dépend.

    /** part de la largeur du cadre occupée par le mot-symbole (maquette). */
    public static final float WORD_RATIO = 0.60f;
    /** rapport hauteur/largeur de l'ENCRE RÉELLE du PNG (1877 × 717). */
    private static final float WORD_AR = 717f / 1877f;

    public int wordW() { return Math.round(bgWidth() * WORD_RATIO); }

    public int wordH() { return Math.round(wordW() * WORD_AR); }

    /** moitié qui DÉPASSE au-dessus du bord haut du cadre. */
    public int wordOverhang() { return wordH() / 2; }

    /** moitié qui REPLONGE dans le cadre : le contenu commence dessous. */
    public int wordDip() { return wordH() - wordOverhang(); }

    /** Y du bandeau d'identité — SOUS la partie du graffiti qui replonge,
     *  sinon le mot-symbole mange le nom de la machine (bug déjà vécu sur
     *  l'écran échap : « tagline noyée sous le navire »). */
    public int bandY() { return Math.max(INSET, wordDip() + 5); }

    public int bodyY() { return INSET + BAND_H + GAP; }

    public int invY() { return bodyY() + bodyH() + BODY_GAP; }

    public int invX() { return INSET + (contentW() - INV_W) / 2; }

    public int flowX() { return INSET; }

    /** coin gauche de la flèche de progression. */
    public int arrowX() { return flowX() + ingCount() * SLOT + FLOW_GAP; }

    public int arrowY() { return bodyY() + (flowH() - SLOT) / 2; }

    public int outFlowX() { return arrowX() + ARROW_W + FLOW_GAP; }

    /** encart d'aide / zone libre des machines à flux. */
    public int helpX() { return INSET + contentW() - HELP_W; }

    public int helpY() { return bodyY(); }

    public int helpW() { return HELP_W; }

    public int helpH() { return bodyH(); }

    /** grille de butin (machines sans entrée), centrée dans le corps. */
    public int freeX() { return INSET + (contentW() - freeCols() * SLOT) / 2; }

    public int freeY() { return bodyY() + BTN_H + GAP; }

    /** bandeau haut du corps des machines SANS entrée : la flèche de progression
     *  occupe toute la largeur libre, le bouton de zone (grue) tient la droite. */
    public int stripX() { return INSET; }

    public int stripY() { return bodyY(); }

    public int stripW() {
        int w = contentW();
        if (kind == MachineKind.CRANE) w -= BTN_W + HELP_GAP;
        return Math.max(SLOT, w);
    }

    // ── carburant ────────────────────────────────────────────────────────
    public int fuelCellX() { return flowX(); }

    public int fuelCellY() { return bodyY() + flowH() + GAP; }

    /** jauge verticale : collée au slot pour les machines à flux, collée à la
     *  grille de butin pour la grue (qui n'a pas de slot carburant). */
    public int gaugeX() {
        if (hasFuelSlot()) return fuelCellX() + SLOT + GAUGE_GAP;
        if (chargeGaugeBelowFlow()) return flowX();
        return freeX() - GAUGE_GAP - GAUGE_W;
    }

    public int gaugeY() {
        if (hasFuelSlot()) return fuelCellY();
        if (chargeGaugeBelowFlow()) return bodyY() + flowH() + GAP;
        return freeY();
    }

    /** largeur de la jauge : verticale par défaut, HORIZONTALE sous le flux. */
    public int gaugeW() { return chargeGaugeBelowFlow() ? flowRowW() : GAUGE_W; }

    public int gaugeH() {
        if (hasFuelSlot()) return SLOT;
        if (chargeGaugeBelowFlow()) return GAUGE_W;
        return Math.max(SLOT, freeRows() * SLOT);
    }

    // ── bandeau grue ─────────────────────────────────────────────────────
    /** coin haut-gauche du bouton « Zone » (coords locales au panneau). */
    public int zoneButtonX() { return INSET + contentW() - BTN_W; }

    public int zoneButtonY() { return bodyY(); }

    /** première ligne d'état, sous la rangée de butin. */
    public int infoY() { return freeY() + freeRows() * SLOT + GAP; }

    public int bgWidth() { return contentW() + INSET * 2; }

    public int bgHeight() { return invY() + INV_H + INSET; }

    public int machineSize() { return kind.slotCount(); }

    // ── progression (synchronisée par le PropertyDelegate) ───────────
    public int progress() { return props.get(0); }

    public int progressMax() { return Math.max(1, props.get(1)); }

    /** 0..1 pour la barre. */
    public float progressRatio() {
        return Math.min(1f, Math.max(0f, progress() / (float) progressMax()));
    }

    // ── carburant (grill, purificateur, alambic, grue) ────────────────
    public boolean hasFuelGauge() { return kind.hasFuelGauge(); }

    /** 0..1 pour la jauge de carburant (0 si machine sans carburant). */
    public float fuelRatio() {
        int max = props.get(3);
        return max <= 0 ? 0f : Math.min(1f, Math.max(0f, props.get(2) / (float) max));
    }

    /** vrai si la machine à carburant est à sec (jauge rouge / état arrêté). */
    public boolean fuelEmpty() { return hasFuelGauge() && props.get(2) <= 0; }

    // ── état GRUE (props 2..7, cf. CraneBlockEntity.props) ───────────
    /** charges de carburant restantes. */
    public int craneFuel() { return props.get(2); }

    /** capacité de la réserve de carburant. */
    public int craneFuelMax() { return Math.max(1, props.get(3)); }

    /** l'anneau de zone est-il affiché dans le monde ? */
    public boolean craneZone() { return props.get(4) != 0; }

    /** débris récupérables repérés au dernier scan. */
    public int craneSeen() { return props.get(5); }

    /** secondes avant la prochaine tentative. */
    public int craneEta() { return props.get(6); }

    /** les 9 slots sont-ils saturés ? */
    public boolean craneFull() { return props.get(7) != 0; }

    /**
     * BOUTON DE L'ÉCRAN (ClickButtonC2SPacket) — seule la grue en a un.
     * Le serveur reste seul juge : il bascule l'état sur le BlockEntity, qui
     * le persiste en NBT et le repousse au client (l'anneau est dessiné par le
     * BER, pas par l'écran).
     */
    @Override
    public boolean onButtonClick(PlayerEntity player, int id) {
        if (id == BTN_ZONE && kind == MachineKind.CRANE
                && inventory instanceof gg.echelon.harbor.block.CraneBlockEntity crane) {
            crane.toggleZone();
            return true;
        }
        return false;
    }

    @Override
    public ItemStack quickMove(PlayerEntity player, int slotIndex) {
        ItemStack moved = ItemStack.EMPTY;
        Slot slot = this.slots.get(slotIndex);
        if (slot != null && slot.hasStack()) {
            ItemStack original = slot.getStack();
            moved = original.copy();
            int size = machineSize();
            if (slotIndex < size) {
                if (!insertItem(original, size, this.slots.size(), true)) return ItemStack.EMPTY;
                slot.onQuickTransfer(original, moved);
            } else if (kind.inputs() > 0) {
                // routage PAR SLOT : le carburant va au slot carburant, jamais
                // dans l'entrée (et inversement) — insertItem ignore canInsert.
                boolean any = false;
                for (int i = 0; i < kind.inputs() && !original.isEmpty(); i++) {
                    if (kind.acceptsAt(i, original) && insertItem(original, i, i + 1, false)) any = true;
                }
                if (!any) return ItemStack.EMPTY;
            } else {
                return ItemStack.EMPTY;
            }
            if (original.isEmpty()) slot.setStack(ItemStack.EMPTY);
            else slot.markDirty();
        }
        return moved;
    }

    @Override
    public boolean canUse(PlayerEntity player) { return inventory.canPlayerUse(player); }

    @Override
    public void onClosed(PlayerEntity player) {
        super.onClosed(player);
        inventory.onClose(player);
    }
}
