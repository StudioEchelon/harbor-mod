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
 * transfert rapide, barres d'outils sauvegardées — tout reste le code de
 * Mojang. On ne touche qu'à la <i>géométrie</i> et au <i>rendu</i>.
 *
 * <h2>Ce que dit le bytecode de {@code setSelectedTab} (vérifié, pas supposé)</h2>
 * <ul>
 *   <li>Le handler naît avec <b>exactement 54 slots</b> : 45 {@code LockableSlot}
 *       en 9×5 à {@code (9+18c, 18+18r)} puis 9 slots de hotbar à
 *       {@code (9+18i, 112)}. Indices 0..44 = grille, 45..53 = hotbar.</li>
 *   <li>Onglet INVENTAIRE : la liste est <b>vidée et reconstruite</b> à chaque
 *       sélection, un {@code CreativeSlot} par slot du {@code PlayerScreenHandler} —
 *       0..4 craft (parqués à −2000/−2000 par vanilla, donc invisibles),
 *       5..8 armure, 9..35 inventaire principal, 36..44 hotbar, 45 main gauche.</li>
 *   <li>Le <b>slot de destruction n'existe QUE sur l'onglet inventaire</b>
 *       ({@code new Slot(INVENTORY, 0, 173, 112)} ajouté à la fin de cette
 *       branche). La v1 le cherchait à l'index 54 des onglets d'objets : il n'y
 *       est jamais, et le petit panneau bas-droit de la maquette restait vide.</li>
 *   <li>En quittant l'onglet inventaire, la liste des 54 est restaurée telle
 *       quelle depuis une copie immuable.</li>
 * </ul>
 *
 * <h2>Pourquoi le placement est sûr cette fois</h2>
 * Chaque position est calculée à partir de <b>l'INDEX du slot</b>, jamais de sa
 * position courante : rejouer le placement N fois donne le même résultat. La v1
 * décalait l'onglet inventaire d'un delta <i>relatif</i>, protégé par une garde
 * d'identité — dès que l'hypothèse « vanilla reconstruit » tombait, le décalage
 * s'accumulait et l'inventaire du joueur partait hors cadre. Il n'y a plus ni
 * delta relatif ni garde.
 *
 * <p>Filet de sécurité : si le placement lève quoi que ce soit, on le signale
 * une fois et on laisse les positions vanilla — l'écran reste jouable, juste
 * mal cadré. Un créatif moche vaut mieux qu'un créatif mort.
 *
 * <p>Priorité 1500 : les injections de fabric-item-group-api (filtrage des
 * onglets hors page courante, en HEAD annulable sur {@code renderTabIcon} et
 * {@code isClickInTab}) doivent passer AVANT les nôtres.
 *
 * <p>MESURES de l'asset (pixels SOURCE, relevées au pixel) → constantes
 * {@code FR_*}, {@code ZN_*}, {@code HB_*}, {@code TR_*}.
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

    @Unique private static final int IMG_W = 2950, IMG_H = 1960;
    /** cadre, hors wordmark : x 521..2388, y 424..1696. */
    @Unique private static final int FR_L = 521, FR_T = 424, FR_W = 1868, FR_H = 1273;
    /** grande zone brune (le plateau), relative au coin du cadre. */
    @Unique private static final int ZN_L = 89, ZN_T = 118, ZN_W = 1704, ZN_H = 918;
    /** panneau bas LARGE (la hotbar). */
    @Unique private static final int HB_L = 96, HB_T = 1070, HB_W = 1211, HB_H = 137;
    /** panneau bas ÉTROIT (le slot de destruction). */
    @Unique private static final int TR_L = 1351, TR_W = 442;
    /** bande d'encre du wordmark : x 1149..1820, replonge dans le cadre jusqu'à y≈615. */
    @Unique private static final int WM_U = 1110, WM_UW = 750, WM_VH = 630;

    // ── encres relevées dans l'asset ────────────────────────────────────────
    @Unique private static final int INK_DARK   = 0xFF3D201C;
    @Unique private static final int BOARD_HOLE = 0xFF9A5F24;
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
    @Unique private int harbor$invMainX, harbor$invMainY, harbor$invArmX, harbor$invArmY, harbor$invOffY;
    @Unique private int harbor$prevX, harbor$prevY, harbor$prevW, harbor$prevH;
    @Unique private int harbor$wmX, harbor$wmY, harbor$wmW, harbor$wmH;
    @Unique private int harbor$searchX, harbor$searchY, harbor$searchW;
    /** mémorisé pour le survol des onglets (renderTabIcon ne reçoit pas la souris). */
    @Unique private int harbor$mx, harbor$my;
    /** le filet de sécurité ne doit pas spammer la console à 60 fps. */
    @Unique private static boolean harbor$placementFailed;

    /** Toute la géométrie dérive d'UNE échelle proportionnelle : jamais d'étirement.
     *  Bornes : sous 0,140 le panneau bas ne peut plus tenir 9 slots ; au-delà de
     *  0,175 l'écran déborderait sur les petites fenêtres. */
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

        // pas commun à TOUS les slots : imposé par le panneau bas, le plus étroit
        harbor$pitch = MathHelper.clamp(Math.round((hotR - hotL - 10) / 9f), 18, 24);
        final int p = harbor$pitch;
        int blockW = 8 * p + 16, blockH = 4 * p + 16;

        harbor$hotX = hotL + ((hotR - hotL) - blockW) / 2;
        harbor$hotY = hotT + ((hotB - hotT) - 16) / 2;
        harbor$trashX = trL + ((trR - trL) - 16) / 2;
        harbor$trashY = harbor$hotY;

        // rails d'onglets : 7 pastilles par bord, DANS la zone brune — c'est la
        // largeur excédentaire du plateau par rapport au panneau bas qui les
        // héberge, sinon elle resterait vide.
        harbor$railW = MathHelper.clamp(Math.round(190 * s), 22, 32);
        harbor$railY = harbor$zoneT;
        harbor$railPitch = (harbor$zoneB - harbor$zoneT) / 7;
        harbor$railCellH = harbor$railPitch - 2;
        harbor$railLX = harbor$zoneL + 2;
        harbor$railRX = harbor$zoneR - 2 - harbor$railW;

        final int inX0 = harbor$railLX + harbor$railW + 3;
        final int inX1 = harbor$railRX - 3;

        harbor$barW = 9;
        int need = blockW + 3 + harbor$barW;
        harbor$gridX = inX0 + ((inX1 - inX0) - need) / 2;
        harbor$gridY = harbor$zoneT + ((harbor$zoneB - harbor$zoneT) - blockH) / 2;
        harbor$barX = harbor$gridX + blockW + 3;
        harbor$barY = harbor$gridY - 2;
        harbor$barH = blockH + 4;
        harbor$thumbH = Math.max(12, harbor$barH / 5);

        // ── onglet INVENTAIRE : sa propre mise en page dans les MÊMES zones ──
        // 3×9 en bas du plateau ; hotbar et destruction dans les deux panneaux
        // bas, donc exactement là où ils sont sur les onglets d'objets ; armure,
        // main gauche et aperçu du joueur dans le haut resté libre.
        harbor$invMainX = inX0 + ((inX1 - inX0) - blockW) / 2;
        harbor$invMainY = harbor$zoneB - 6 - 16 - 2 * p;
        harbor$invArmX = harbor$invMainX;
        harbor$invArmY = harbor$zoneT + 10;
        harbor$invOffY = harbor$invArmY + 2 * p + 4;
        harbor$prevX = harbor$invArmX + 2 * p + 12;
        harbor$prevY = harbor$invArmY;
        harbor$prevW = 3 * p;
        harbor$prevH = harbor$invOffY + 16 - harbor$invArmY;

        harbor$wmX = Math.round((WM_U - FR_L) * s);
        harbor$wmY = -Math.round(FR_T * s);
        harbor$wmW = Math.round(WM_UW * s);
        harbor$wmH = Math.round(WM_VH * s);

        harbor$searchX = harbor$zoneL + 3;
        harbor$searchY = Math.max(3, (harbor$zoneT - 9) / 2);
        harbor$searchW = Math.max(40, harbor$wmX - 6 - harbor$searchX);
    }

    @Unique
    private void harbor$ensureLayout() {
        if (harbor$pitch == 0) harbor$layout();
    }

    // ── INIT : taille du cadre AVANT que HandledScreen ne calcule x/y ───────
    @Inject(method = "init", at = @At("HEAD"))
    private void harbor$sizeFrame(CallbackInfo ci) {
        harbor$layout();
    }

    /** replace le champ de recherche et les flèches de page Fabric dans la
     *  bande dorée haute : leurs coordonnées vanilla (x+82 / x+171) tombaient
     *  sous le wordmark, re-blitté en dernier, qui les aurait effacées. */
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
        if (harbor$placementFailed) return;
        harbor$ensureLayout();
        try {
            harbor$applyLayout(group);
        } catch (Throwable t) {
            harbor$placementFailed = true;   // positions vanilla : mal cadré, mais jouable
            org.slf4j.LoggerFactory.getLogger("harbor")
                    .error("[harbor] placement des slots du creatif abandonne, retour au layout vanilla", t);
        }
    }

    /** Positions dérivées de l'INDEX uniquement → rejouable à l'infini. */
    @Unique
    private void harbor$applyLayout(ItemGroup group) {
        DefaultedList<Slot> slots = this.handler.slots;
        final int p = harbor$pitch;

        if (group.getType() == ItemGroup.Type.INVENTORY) {
            for (int i = 0; i < slots.size(); i++) {
                Slot sl = slots.get(i);
                if (sl == this.deleteItemSlot) {                  // panneau bas ÉTROIT
                    harbor$move(sl, harbor$trashX, harbor$trashY);
                } else if (i < 5) {                               // craft : parqué par vanilla
                    continue;
                } else if (i < 9) {                               // armure 2×2
                    int m = i - 5;
                    harbor$move(sl, harbor$invArmX + (m / 2) * p, harbor$invArmY + (m % 2) * p);
                } else if (i < 36) {                              // 3×9 principal
                    int m = i - 9;
                    harbor$move(sl, harbor$invMainX + (m % 9) * p, harbor$invMainY + (m / 9) * p);
                } else if (i < 45) {                              // hotbar → panneau bas LARGE
                    harbor$move(sl, harbor$hotX + (i - 36) * p, harbor$hotY);
                } else if (i == 45) {                             // main gauche
                    harbor$move(sl, harbor$invArmX, harbor$invOffY);
                }
            }
            return;
        }

        // onglets d'objets / recherche / barres sauvegardées : toujours 54 slots
        for (int i = 0; i < slots.size(); i++) {
            Slot sl = slots.get(i);
            if (i < 45) {
                harbor$move(sl, harbor$gridX + (i % 9) * p, harbor$gridY + (i / 9) * p);
            } else if (i < 54) {
                harbor$move(sl, harbor$hotX + (i - 45) * p, harbor$hotY);
            }
        }
    }

    @Unique
    private void harbor$move(Slot slot, int x, int y) {
        ((SlotPosAccessor) slot).harbor$setX(x);
        ((SlotPosAccessor) slot).harbor$setY(y);
    }

    // ── FOND ────────────────────────────────────────────────────────────────
    @Inject(method = "drawBackground", at = @At("HEAD"), cancellable = true)
    private void harbor$drawBackground(DrawContext ctx, float delta, int mouseX, int mouseY, CallbackInfo ci) {
        ci.cancel();
        harbor$ensureLayout();
        harbor$mx = mouseX; harbor$my = mouseY;

        final int fx = this.x, fy = this.y;
        final float s = harbor$s;
        boolean inv = selectedTab != null && selectedTab.getType() == ItemGroup.Type.INVENTORY;

        // 1 ── passe TEXTURES
        ctx.drawTexture(HARBOR$TEX, fx - Math.round(FR_L * s), fy - Math.round(FR_T * s),
                Math.round(IMG_W * s), Math.round(IMG_H * s), 0, 0, IMG_W, IMG_H, IMG_W, IMG_H);
        ctx.draw();

        // 2 ── passe FORMES (vectoriel, un seul shader)
        int railStrip = harbor$railPitch * 7 + 2;
        HarborShaders.rrect(ctx, fx + harbor$railLX - 2, fy + harbor$railY - 1,
                harbor$railW + 4, railStrip, 6, RAIL_BG);
        HarborShaders.rrect(ctx, fx + harbor$railRX - 2, fy + harbor$railY - 1,
                harbor$railW + 4, railStrip, 6, RAIL_BG);

        DefaultedList<Slot> slots = this.handler.slots;
        int cell = harbor$pitch <= 19 ? 18 : harbor$pitch - 1;
        int off = (cell - 16) / 2;

        // la grille d'objets est la seule partie défilante : bornée à sa zone.
        // Sur l'onglet inventaire il n'y a pas de défilement — pas de scissor,
        // sinon on masquerait des cases parfaitement légitimes.
        if (!inv) {
            ctx.enableScissor(fx + harbor$zoneL, fy + harbor$zoneT, fx + harbor$zoneR, fy + harbor$zoneB);
            for (int i = 0; i < slots.size() && i < 45; i++) {
                Slot sl = slots.get(i);
                if (sl.isEnabled()) harbor$cell(ctx, fx + sl.x - off, fy + sl.y - off, cell);
            }
            ctx.disableScissor();
            for (int i = 45; i < slots.size(); i++) {
                Slot sl = slots.get(i);
                if (sl.isEnabled()) harbor$cell(ctx, fx + sl.x - off, fy + sl.y - off, cell);
            }
            if (selectedTab != null && selectedTab.hasScrollbar()) {
                HarborShaders.rrect(ctx, fx + harbor$barX, fy + harbor$barY,
                        harbor$barW, harbor$barH, harbor$barW / 2f, BOARD_HOLE);
                int ty = fy + harbor$barY + Math.round((harbor$barH - harbor$thumbH) * this.scrollPosition);
                HarborShaders.rrect(ctx, fx + harbor$barX, ty, harbor$barW, harbor$thumbH,
                        harbor$barW / 2f, this.handler.shouldShowScrollbar() ? GOLD : GOLD_DIM);
            }
        } else {
            HarborShaders.rrect(ctx, fx + harbor$prevX, fy + harbor$prevY,
                    harbor$prevW, harbor$prevH, 5, BOARD_HOLE);
            for (int i = 0; i < slots.size(); i++) {
                Slot sl = slots.get(i);
                // les slots de craft sont parqués à −2000 par vanilla : pas de case
                if (sl.isEnabled() && sl.x > -100) harbor$cell(ctx, fx + sl.x - off, fy + sl.y - off, cell);
            }
        }
        if (this.searchBox != null && this.searchBox.isVisible()) {
            HarborShaders.rrect(ctx, fx + harbor$searchX - 4, fy + harbor$searchY - 3,
                    harbor$searchW + 8, 15, 7, INK_DARK);
        }
        ctx.draw();

        // 3 ── onglets. renderTabIcon porte TOUT le dessin d'un onglet : quel
        //      que soit l'appelant, la pastille et son icône restent solidaires.
        List<ItemGroup> groups = ItemGroups.getGroupsToDisplay();
        for (int i = 0; i < groups.size(); i++) this.renderTabIcon(ctx, groups.get(i));
        ctx.draw();

        // 4 ── widgets et aperçu du joueur (logique vanilla intacte)
        if (this.searchBox != null) this.searchBox.render(ctx, mouseX, mouseY, delta);
        if (inv && this.client != null && this.client.player != null) {
            InventoryScreen.drawEntity(ctx, fx + harbor$prevX + 2, fy + harbor$prevY + 2,
                    fx + harbor$prevX + harbor$prevW - 2, fy + harbor$prevY + harbor$prevH - 2,
                    harbor$prevH / 2, 0.0625F, mouseX, mouseY, this.client.player);
        }
    }

    @Unique
    private void harbor$cell(DrawContext ctx, int x, int y, int size) {
        HarborShaders.rrect(ctx, x, y, size, size, 3.5f, BOARD_HOLE);
        HarborShaders.embossInset(ctx, x, y, size, size, 3.5f);
    }

    // ── WORDMARK : re-blit EN DERNIER, après items et surbrillances ─────────
    // drawForeground s'exécute sous la matrice translate(x, y) → coordonnées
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
        return this.y + harbor$railY + MathHelper.clamp(group.getColumn(), 0, 6) * harbor$railPitch;
    }

    @Inject(method = "getTabX", at = @At("HEAD"), cancellable = true)
    private void harbor$getTabX(ItemGroup group, CallbackInfoReturnable<Integer> cir) {
        harbor$ensureLayout();
        cir.setReturnValue(harbor$tabX(group));
    }

    @Inject(method = "getTabY", at = @At("HEAD"), cancellable = true)
    private void harbor$getTabY(ItemGroup group, CallbackInfoReturnable<Integer> cir) {
        harbor$ensureLayout();
        cir.setReturnValue(harbor$tabY(group));
    }

    @Inject(method = "isClickInTab", at = @At("HEAD"), cancellable = true)
    private void harbor$isClickInTab(ItemGroup group, double mx, double my,
                                     CallbackInfoReturnable<Boolean> cir) {
        harbor$ensureLayout();
        int tx = harbor$tabX(group), ty = harbor$tabY(group);
        cir.setReturnValue(mx >= tx && mx < tx + harbor$railW
                && my >= ty && my < ty + harbor$railCellH);
    }

    @Inject(method = "renderTabIcon", at = @At("HEAD"), cancellable = true)
    private void harbor$renderTabIcon(DrawContext ctx, ItemGroup group, CallbackInfo ci) {
        ci.cancel();
        harbor$ensureLayout();
        int tx = harbor$tabX(group), ty = harbor$tabY(group);
        boolean sel = group == selectedTab;
        boolean hov = harbor$mx >= tx && harbor$mx < tx + harbor$railW
                && harbor$my >= ty && harbor$my < ty + harbor$railCellH;
        HarborShaders.rrect(ctx, tx, ty, harbor$railW, harbor$railCellH,
                harbor$railCellH / 3f, sel ? GOLD : hov ? GOLD_DIM : BOARD_HOLE);
        if (sel) HarborShaders.outline(ctx, tx, ty, harbor$railW, harbor$railCellH,
                harbor$railCellH / 3f, 1.5f, INK_DARK);
        ctx.drawItem(group.getIcon(), tx + (harbor$railW - 16) / 2, ty + (harbor$railCellH - 16) / 2);
    }

    // ── ASCENSEUR : même piste peinte, cliquée et glissée ───────────────────
    @Inject(method = "isClickInScrollbar", at = @At("HEAD"), cancellable = true)
    private void harbor$isClickInScrollbar(double mx, double my, CallbackInfoReturnable<Boolean> cir) {
        harbor$ensureLayout();
        int bx = this.x + harbor$barX, by = this.y + harbor$barY;
        cir.setReturnValue(mx >= bx && my >= by && mx < bx + harbor$barW && my < by + harbor$barH);
    }

    @Inject(method = "mouseDragged", at = @At("HEAD"), cancellable = true)
    private void harbor$mouseDragged(double mx, double my, int button, double dx, double dy,
                                     CallbackInfoReturnable<Boolean> cir) {
        if (!this.scrolling) return;
        harbor$ensureLayout();
        float top = this.y + harbor$barY;
        float span = harbor$barH - harbor$thumbH;
        this.scrollPosition = span <= 0 ? 0f
                : MathHelper.clamp(((float) my - top - harbor$thumbH / 2f) / span, 0f, 1f);
        this.handler.scrollItems(this.scrollPosition);
        cir.setReturnValue(true);
    }
}
