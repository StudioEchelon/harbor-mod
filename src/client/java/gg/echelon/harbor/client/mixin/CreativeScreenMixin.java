package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.HarborShaders;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.Element;
import net.minecraft.client.gui.screen.ingame.CreativeInventoryScreen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemGroup;
import net.minecraft.item.ItemGroups;
import net.minecraft.screen.slot.Slot;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.collection.DefaultedList;
import net.minecraft.util.math.MathHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * INVENTAIRE CRÉATIF → DA HARBOR (cadre ambre {@code inventaire_crea.png}).
 *
 * <p><b>Aucune logique vanilla n'est réécrite</b> : contenu des onglets,
 * recherche, pagination Fabric, glisser-déposer, molette, clic-milieu,
 * transfert rapide, slot de destruction — tout reste le code de Mojang. On ne
 * touche qu'à la <i>géométrie</i> et au <i>rendu</i> :
 *
 * <ul>
 *   <li>{@code drawBackground} annulé → blit de l'asset + formes vectorielles ;</li>
 *   <li>les slots sont réellement <b>déplacés</b> (via {@link SlotPositionAccessor})
 *       et non pas juste redessinés ailleurs : dessin et détection de survol
 *       lisent les mêmes {@code Slot.x/y}, la désync est structurellement
 *       impossible ;</li>
 *   <li>les onglets passent par {@code getTabX}/{@code getTabY} <b>et</b>
 *       {@code isClickInTab}, tous deux réécrits sur la même formule →
 *       pastille dessinée == zone cliquée ;</li>
 *   <li>l'ascenseur : {@code isClickInScrollbar} et {@code mouseDragged}
 *       réécrits sur la même piste que celle qui est peinte.</li>
 * </ul>
 *
 * <p>Priorité 1500 : les injections de fabric-item-group-api (filtrage des
 * onglets hors page courante, {@code renderTabIcon} / {@code isClickInTab} en
 * HEAD annulable) doivent s'exécuter AVANT les nôtres, sinon on dessinerait les
 * onglets de la page 2 par-dessus ceux de la page 1.
 *
 * <p>MESURES de l'asset (pixels SOURCE, relevées au pixel, ne pas ré-estimer) —
 * voir les constantes {@code FR_*}, {@code ZN_*}, {@code HB_*}, {@code TR_*}.
 */
@Mixin(value = CreativeInventoryScreen.class, priority = 1500)
public abstract class CreativeScreenMixin
        extends HandledScreen<CreativeInventoryScreen.CreativeScreenHandler> {

    protected CreativeScreenMixin(CreativeInventoryScreen.CreativeScreenHandler handler,
                                  PlayerInventory inventory, Text title) {
        super(handler, inventory, title);
    }

    // ── ASSET ───────────────────────────────────────────────────────────────
    @Unique private static final Identifier HARBOR$TEX =
            Identifier.of("harbor", "textures/gui/inventaire_crea.png");

    /** dimensions natives du PNG. */
    @Unique private static final int IMG_W = 2950, IMG_H = 1960;
    /** cadre (bande d'encre réelle, hors wordmark) : x 521..2388, y 424..1696. */
    @Unique private static final int FR_L = 521, FR_T = 424, FR_W = 1868, FR_H = 1273;
    /** grande zone brune (la grille), relative au coin du cadre. */
    @Unique private static final int ZN_L = 89, ZN_T = 118, ZN_W = 1704, ZN_H = 918;
    /** panneau bas LARGE (la hotbar), relatif au cadre. */
    @Unique private static final int HB_L = 96, HB_T = 1070, HB_W = 1211, HB_H = 137;
    /** panneau bas ÉTROIT (le slot de destruction), relatif au cadre. */
    @Unique private static final int TR_L = 1351, TR_W = 442;
    /** bande d'encre du wordmark « INVENTAIRE » : x 1149..1820, plonge jusqu'à y≈615. */
    @Unique private static final int WM_U = 1110, WM_UW = 750, WM_VH = 630;

    // ── encres relevées dans l'asset ────────────────────────────────────────
    @Unique private static final int INK_DARK   = 0xFF3D201C;
    @Unique private static final int BOARD_HOLE = 0xFF9A5F24;   // case creusée sur le brun
    @Unique private static final int RAIL_BG    = 0xFF8E5520;
    @Unique private static final int GOLD       = 0xFFF4A832;
    @Unique private static final int GOLD_DIM   = 0xFFD98C2A;

    // ── vanilla ─────────────────────────────────────────────────────────────
    @Shadow private static ItemGroup selectedTab;
    @Shadow private TextFieldWidget searchBox;
    @Shadow private Slot deleteItemSlot;
    @Shadow private float scrollPosition;
    @Shadow private boolean scrolling;
    @Shadow protected abstract void renderTabIcon(DrawContext context, ItemGroup group);

    // ── layout (unités GUI, RELATIVES au coin du cadre) ─────────────────────
    @Unique private float harbor$s;
    @Unique private int harbor$zoneL, harbor$zoneT, harbor$zoneR, harbor$zoneB;
    @Unique private int harbor$pitch;
    @Unique private int harbor$gridX, harbor$gridY;
    @Unique private int harbor$hotX, harbor$hotY;
    @Unique private int harbor$trashX, harbor$trashY;
    @Unique private int harbor$barX, harbor$barY, harbor$barW, harbor$barH, harbor$thumbH;
    @Unique private int harbor$railLX, harbor$railRX, harbor$railW, harbor$railY, harbor$railPitch, harbor$railCellH;
    @Unique private int harbor$invDX, harbor$invDY;
    @Unique private int harbor$wmX, harbor$wmY, harbor$wmW, harbor$wmH;
    @Unique private int harbor$searchX, harbor$searchY, harbor$searchW;
    /** mémorisé pour le survol des onglets (renderTabIcon ne reçoit pas la souris). */
    @Unique private int harbor$mx, harbor$my;
    /** garde d'idempotence du décalage de l'onglet inventaire (slots recréés à chaque fois). */
    @Unique private Slot harbor$lastInvFirst;

    /** Toute la géométrie dérive d'UNE échelle proportionnelle : jamais d'étirement.
     *  Bornes : en dessous de 0,140 le panneau bas ne peut plus tenir 9 slots,
     *  au-dessus de 0,175 l'écran écraserait le HUD sur les grandes fenêtres. */
    @Unique
    private void harbor$layout() {
        float s = Math.min(0.84f * this.height / IMG_H, 0.90f * this.width / IMG_W);
        s = MathHelper.clamp(s, 0.140f, 0.175f);
        harbor$s = s;

        int fw = Math.round(FR_W * s), fh = Math.round(FR_H * s);
        this.backgroundWidth = fw;
        this.backgroundHeight = fh;

        harbor$zoneL = Math.round(ZN_L * s);
        harbor$zoneT = Math.round(ZN_T * s);
        harbor$zoneR = Math.round((ZN_L + ZN_W) * s);
        harbor$zoneB = Math.round((ZN_T + ZN_H) * s);

        int hotL = Math.round(HB_L * s), hotR = Math.round((HB_L + HB_W) * s);
        int hotT = Math.round(HB_T * s), hotB = Math.round((HB_T + HB_H) * s);
        int trL = Math.round(TR_L * s), trR = Math.round((TR_L + TR_W) * s);

        // pas commun grille/hotbar : imposé par le panneau bas, le plus étroit
        harbor$pitch = MathHelper.clamp(Math.round((hotR - hotL - 10) / 9f), 18, 24);
        int blockW = 8 * harbor$pitch + 16, blockH = 4 * harbor$pitch + 16;

        harbor$hotX = hotL + ((hotR - hotL) - blockW) / 2;
        harbor$hotY = hotT + ((hotB - hotT) - 16) / 2;
        harbor$trashX = trL + ((trR - trL) - 16) / 2;
        harbor$trashY = harbor$hotY;

        // rails d'onglets : 7 pastilles par bord, DANS la zone brune (c'est la
        // largeur excédentaire de la grande zone par rapport au panneau bas qui
        // les héberge — sinon elle resterait vide).
        harbor$railW = MathHelper.clamp(Math.round(190 * s), 22, 32);
        harbor$railY = harbor$zoneT;
        harbor$railPitch = (harbor$zoneB - harbor$zoneT) / 7;
        harbor$railCellH = harbor$railPitch - 2;
        harbor$railLX = harbor$zoneL + 2;
        harbor$railRX = harbor$zoneR - 2 - harbor$railW;

        harbor$barW = 9;
        int gx0 = harbor$railLX + harbor$railW + 3, gx1 = harbor$railRX - 3;
        int need = blockW + 3 + harbor$barW;
        harbor$gridX = gx0 + ((gx1 - gx0) - need) / 2;
        harbor$gridY = harbor$zoneT + ((harbor$zoneB - harbor$zoneT) - blockH) / 2;
        harbor$barX = harbor$gridX + blockW + 3;
        harbor$barY = harbor$gridY - 2;
        harbor$barH = blockH + 4;
        harbor$thumbH = Math.max(12, harbor$barH / 5);

        // onglet « inventaire du joueur » : la disposition vanilla 195×136 est
        // simplement recentrée dans le cadre agrandi (aucun slot recalculé).
        harbor$invDX = (fw - 195) / 2;
        harbor$invDY = (fh - 136) / 2;

        harbor$wmX = Math.round((WM_U - FR_L) * s);
        harbor$wmY = -Math.round(FR_T * s);
        harbor$wmW = Math.round(WM_UW * s);
        harbor$wmH = Math.round(WM_VH * s);

        harbor$searchX = harbor$zoneL + 3;
        harbor$searchY = Math.max(3, (harbor$zoneT - 9) / 2);
        harbor$searchW = Math.max(40, harbor$wmX - 6 - harbor$searchX);
    }

    // ── INIT : taille du cadre AVANT que HandledScreen ne calcule x/y ───────
    @Inject(method = "init", at = @At("HEAD"))
    private void harbor$sizeFrame(CallbackInfo ci) {
        harbor$layout();
    }

    /** replace le champ de recherche et les flèches de page Fabric dans la
     *  bande dorée haute — leurs coordonnées vanilla (x+82 / x+171) tombaient
     *  sous le wordmark, qui est re-blitté en dernier et les aurait effacées. */
    @Inject(method = "init", at = @At("TAIL"))
    private void harbor$placeWidgets(CallbackInfo ci) {
        if (this.searchBox != null) {
            this.searchBox.setX(this.x + harbor$searchX);
            this.searchBox.setY(this.y + harbor$searchY);
            this.searchBox.setWidth(harbor$searchW);
            this.searchBox.setEditableColor(0xFFF0DC);
        }
        ClickableWidget a = null, b = null;
        List<? extends Element> kids = this.children();
        for (int i = 0; i < kids.size(); i++) {
            if (!(kids.get(i) instanceof ClickableWidget w)) continue;
            if (!w.getClass().getName().contains("ItemGroupButtonWidget")) continue;
            if (a == null) a = w; else if (b == null) b = w;
        }
        if (a != null && b != null) {
            ClickableWidget prev = a.getX() <= b.getX() ? a : b;
            ClickableWidget next = prev == a ? b : a;
            prev.setX(this.x + harbor$zoneR - 23); prev.setY(this.y + 3);
            next.setX(this.x + harbor$zoneR - 11); next.setY(this.y + 3);
        }
    }

    // ── SLOTS : on déplace les vrais slots, donc les zones de clic suivent ──
    @Inject(method = "setSelectedTab", at = @At("TAIL"))
    private void harbor$placeSlots(ItemGroup group, CallbackInfo ci) {
        if (harbor$pitch == 0) harbor$layout();
        DefaultedList<Slot> slots = this.handler.slots;
        if (slots.isEmpty()) return;

        if (group.getType() == ItemGroup.Type.INVENTORY) {
            // vanilla reconstruit la liste à chaque passage : on ne décale
            // qu'une fois par reconstruction (sinon le décalage s'accumule).
            Slot first = slots.get(0);
            if (first == harbor$lastInvFirst) return;
            harbor$lastInvFirst = first;
            for (int i = 0; i < slots.size(); i++) {
                Slot s = slots.get(i);
                ((SlotPositionAccessor) s).harbor$setX(s.x + harbor$invDX);
                ((SlotPositionAccessor) s).harbor$setY(s.y + harbor$invDY);
            }
            return;
        }

        harbor$lastInvFirst = null;
        // positions dérivées de l'INDEX (0..44 grille, 45..53 hotbar) : rejouer
        // cette boucle est idempotent, même après un aller-retour d'onglet.
        for (int i = 0; i < slots.size(); i++) {
            Slot s = slots.get(i);
            int nx, ny;
            if (s == this.deleteItemSlot) {
                nx = harbor$trashX; ny = harbor$trashY;
            } else if (i < 45) {
                nx = harbor$gridX + (i % 9) * harbor$pitch;
                ny = harbor$gridY + (i / 9) * harbor$pitch;
            } else if (i < 54) {
                nx = harbor$hotX + (i - 45) * harbor$pitch;
                ny = harbor$hotY;
            } else {
                continue;
            }
            ((SlotPositionAccessor) s).harbor$setX(nx);
            ((SlotPositionAccessor) s).harbor$setY(ny);
        }
    }

    // ── FOND ────────────────────────────────────────────────────────────────
    @Inject(method = "drawBackground", at = @At("HEAD"), cancellable = true)
    private void harbor$drawBackground(DrawContext ctx, float delta, int mouseX, int mouseY, CallbackInfo ci) {
        ci.cancel();
        if (harbor$pitch == 0) harbor$layout();
        harbor$mx = mouseX; harbor$my = mouseY;

        final int fx = this.x, fy = this.y;
        final float s = harbor$s;

        // 1 ── passe TEXTURES
        int dw = Math.round(IMG_W * s), dh = Math.round(IMG_H * s);
        ctx.drawTexture(HARBOR$TEX, fx - Math.round(FR_L * s), fy - Math.round(FR_T * s),
                dw, dh, 0, 0, IMG_W, IMG_H, IMG_W, IMG_H);
        ctx.draw();

        // 2 ── passe FORMES (vectoriel, un seul shader)
        boolean inv = selectedTab != null && selectedTab.getType() == ItemGroup.Type.INVENTORY;
        if (!inv) {
            HarborShaders.rrect(ctx, fx + harbor$railLX - 2, fy + harbor$railY - 1,
                    harbor$railW + 4, harbor$railPitch * 7 + 2, 6, RAIL_BG);
            HarborShaders.rrect(ctx, fx + harbor$railRX - 2, fy + harbor$railY - 1,
                    harbor$railW + 4, harbor$railPitch * 7 + 2, 6, RAIL_BG);
        }

        DefaultedList<Slot> slots = this.handler.slots;
        int cell = harbor$pitch <= 19 ? 18 : harbor$pitch - 1;
        int off = (cell - 16) / 2;
        if (!inv) {
            // la grille est la seule partie défilante : on la borne à sa zone
            ctx.enableScissor(fx + harbor$zoneL, fy + harbor$zoneT, fx + harbor$zoneR, fy + harbor$zoneB);
            for (int i = 0; i < slots.size() && i < 45; i++) {
                Slot sl = slots.get(i);
                if (!sl.isEnabled()) continue;
                harbor$cell(ctx, fx + sl.x - off, fy + sl.y - off, cell);
            }
            ctx.disableScissor();
            for (int i = 45; i < slots.size(); i++) {
                Slot sl = slots.get(i);
                if (!sl.isEnabled()) continue;
                harbor$cell(ctx, fx + sl.x - off, fy + sl.y - off, cell);
            }
            if (selectedTab != null && selectedTab.hasScrollbar()) {
                HarborShaders.rrect(ctx, fx + harbor$barX, fy + harbor$barY,
                        harbor$barW, harbor$barH, harbor$barW / 2f, BOARD_HOLE);
                int ty = fy + harbor$barY + Math.round((harbor$barH - harbor$thumbH) * this.scrollPosition);
                HarborShaders.rrect(ctx, fx + harbor$barX, ty, harbor$barW, harbor$thumbH,
                        harbor$barW / 2f, this.handler.shouldShowScrollbar() ? GOLD : GOLD_DIM);
            }
        } else {
            for (int i = 0; i < slots.size(); i++) {
                Slot sl = slots.get(i);
                if (!sl.isEnabled()) continue;
                harbor$cell(ctx, fx + sl.x - off, fy + sl.y - off, cell);
            }
        }
        if (this.searchBox != null && this.searchBox.isVisible()) {
            HarborShaders.rrect(ctx, fx + harbor$searchX - 4, fy + harbor$searchY - 3,
                    harbor$searchW + 8, 15, 7, INK_DARK);
        }
        ctx.draw();

        // 3 ── onglets (pastille + icône). renderTabIcon porte tout le dessin :
        //      n'importe quel appelant obtient un onglet cohérent.
        List<ItemGroup> groups = ItemGroups.getGroupsToDisplay();
        for (int i = 0; i < groups.size(); i++) this.renderTabIcon(ctx, groups.get(i));
        ctx.draw();

        // 4 ── widgets et aperçu du joueur (logique vanilla intacte)
        if (this.searchBox != null) this.searchBox.render(ctx, mouseX, mouseY, delta);
        if (inv && this.client != null && this.client.player != null) {
            InventoryScreen.drawEntity(ctx, fx + harbor$invDX + 73, fy + harbor$invDY + 6,
                    fx + harbor$invDX + 105, fy + harbor$invDY + 49,
                    20, 0.0625F, mouseX, mouseY, this.client.player);
        }
    }

    @Unique
    private void harbor$cell(DrawContext ctx, int x, int y, int size) {
        HarborShaders.rrect(ctx, x, y, size, size, 3.5f, BOARD_HOLE);
        HarborShaders.embossInset(ctx, x, y, size, size, 3.5f);
    }

    // ── WORDMARK : re-blit EN DERNIER, après items et surbrillances ─────────
    // drawForeground est appelé sous la matrice translate(x, y) : coordonnées
    // relatives au cadre. Reste AVANT l'infobulle, qui doit rester au-dessus.
    @Inject(method = "drawForeground", at = @At("TAIL"))
    private void harbor$wordmark(DrawContext ctx, int mouseX, int mouseY, CallbackInfo ci) {
        ctx.drawTexture(HARBOR$TEX, harbor$wmX, harbor$wmY, harbor$wmW, harbor$wmH,
                WM_U, 0, WM_UW, WM_VH, IMG_W, IMG_H);
    }

    // ── ONGLETS : une seule formule pour le dessin ET le clic ───────────────
    @Unique
    private int harbor$tabX(ItemGroup group) {
        return this.x + (group.getRow() == ItemGroup.Row.TOP ? harbor$railLX : harbor$railRX);
    }

    @Unique
    private int harbor$tabY(ItemGroup group) {
        int c = MathHelper.clamp(group.getColumn(), 0, 6);
        return this.y + harbor$railY + c * harbor$railPitch;
    }

    @Inject(method = "getTabX", at = @At("HEAD"), cancellable = true)
    private void harbor$getTabX(ItemGroup group, CallbackInfoReturnable<Integer> cir) {
        if (harbor$pitch == 0) harbor$layout();
        cir.setReturnValue(harbor$tabX(group));
    }

    @Inject(method = "getTabY", at = @At("HEAD"), cancellable = true)
    private void harbor$getTabY(ItemGroup group, CallbackInfoReturnable<Integer> cir) {
        if (harbor$pitch == 0) harbor$layout();
        cir.setReturnValue(harbor$tabY(group));
    }

    @Inject(method = "isClickInTab", at = @At("HEAD"), cancellable = true)
    private void harbor$isClickInTab(ItemGroup group, double mx, double my,
                                     CallbackInfoReturnable<Boolean> cir) {
        if (harbor$pitch == 0) harbor$layout();
        int tx = harbor$tabX(group), ty = harbor$tabY(group);
        cir.setReturnValue(mx >= tx && mx < tx + harbor$railW
                && my >= ty && my < ty + harbor$railCellH);
    }

    @Inject(method = "renderTabIcon", at = @At("HEAD"), cancellable = true)
    private void harbor$renderTabIcon(DrawContext ctx, ItemGroup group, CallbackInfo ci) {
        ci.cancel();
        if (harbor$pitch == 0) harbor$layout();
        int tx = harbor$tabX(group), ty = harbor$tabY(group);
        boolean sel = group == selectedTab;
        boolean hov = harbor$mx >= tx && harbor$mx < tx + harbor$railW
                && harbor$my >= ty && harbor$my < ty + harbor$railCellH;
        int col = sel ? GOLD : hov ? GOLD_DIM : BOARD_HOLE;
        HarborShaders.rrect(ctx, tx, ty, harbor$railW, harbor$railCellH,
                harbor$railCellH / 3f, col);
        if (sel) HarborShaders.outline(ctx, tx, ty, harbor$railW, harbor$railCellH,
                harbor$railCellH / 3f, 1.5f, INK_DARK);
        ctx.drawItem(group.getIcon(), tx + (harbor$railW - 16) / 2, ty + (harbor$railCellH - 16) / 2);
    }

    // ── ASCENSEUR : même piste peinte, cliquée et glissée ───────────────────
    @Inject(method = "isClickInScrollbar", at = @At("HEAD"), cancellable = true)
    private void harbor$isClickInScrollbar(double mx, double my, CallbackInfoReturnable<Boolean> cir) {
        if (harbor$pitch == 0) harbor$layout();
        int bx = this.x + harbor$barX, by = this.y + harbor$barY;
        cir.setReturnValue(mx >= bx && my >= by && mx < bx + harbor$barW && my < by + harbor$barH);
    }

    @Inject(method = "mouseDragged", at = @At("HEAD"), cancellable = true)
    private void harbor$mouseDragged(double mx, double my, int button, double dx, double dy,
                                     CallbackInfoReturnable<Boolean> cir) {
        if (!this.scrolling) return;
        float top = this.y + harbor$barY;
        float span = harbor$barH - harbor$thumbH;
        this.scrollPosition = span <= 0 ? 0f
                : MathHelper.clamp(((float) my - top - harbor$thumbH / 2f) / span, 0f, 1f);
        this.handler.scrollItems(this.scrollPosition);
        cir.setReturnValue(true);
    }
}
