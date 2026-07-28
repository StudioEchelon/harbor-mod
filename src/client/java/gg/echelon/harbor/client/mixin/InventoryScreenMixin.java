package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.AccessoriesClientState;
import gg.echelon.harbor.client.CraftPanelOptions;
import gg.echelon.harbor.client.SurvivalInventorySkin;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.gui.screen.recipebook.RecipeBookWidget;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.client.gui.widget.TexturedButtonWidget;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.slot.Slot;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * INVENTAIRE SURVIE HARBOR — habillage complet de {@code InventoryScreen} sur
 * l'asset {@code inventaire_survie.png}.
 *
 * <h2>Stratégie : habiller, ne PAS réécrire</h2>
 * {@code InventoryScreen} / {@code PlayerScreenHandler} sont du vanilla très
 * sollicité (touche E, shift-clic, livre de recettes, aperçu du joueur, effets
 * de statut). On ne les remplace pas : on annule les deux passes de DESSIN
 * ({@code drawBackground}, {@code drawForeground}), on agrandit le panneau, et
 * on déplace les vrais {@link Slot} via {@link SlotPosAccessor}. Toute la
 * logique — quickMove, drag, molette, recettes — reste vanilla.
 *
 * <h2>Les zones de clic suivent le dessin, par construction</h2>
 * {@code HandledScreen} lit {@code slot.x}/{@code slot.y} pour le dessin
 * ({@code drawSlot}), pour le survol ET pour le clic
 * ({@code isPointOverSlot}). Déplacer le champ déplace les trois ensemble : il
 * n'existe pas de chemin où le rendu et la zone sensible divergent.
 *
 * <h2>Accessoires : cases DESSINÉES, pas de {@code Slot}</h2>
 * {@code Accessories} ne stocke pas des {@code ItemStack} mais un
 * {@code Effect[5]} serveur. De vrais slots exigeraient un pont
 * Effect ↔ ItemStack des deux côtés ET l'ajout de slots au
 * {@code PlayerScreenHandler} vanilla — or les clics voyagent en INDEX de slot :
 * le moindre écart client/serveur sur la liste de slots déplace la cible d'un
 * clic et duplique un objet. On affiche donc l'accessoire porté (miroir
 * {@link AccessoriesClientState}, lecture seule) et le clic ouvre
 * {@code /accessoires}, qui est déjà l'écran d'équipement, entièrement arbitré
 * par le serveur. <b>Aucun {@code ItemStack} ne transite par cet écran, donc
 * aucune duplication n'est possible.</b>
 *
 * <h2>Ordre des passes</h2>
 * formes/textures → {@code draw()} → items → {@code draw()} → texte, et le
 * mot-symbole re-blitté EN DERNIER dans {@code drawForeground} (qui s'exécute
 * après la boucle de slots, donc par-dessus tout le contenu).
 */
@Mixin(InventoryScreen.class)
public abstract class InventoryScreenMixin
        extends net.minecraft.client.gui.screen.ingame.AbstractInventoryScreen<
                net.minecraft.screen.PlayerScreenHandler> {

    /**
     * ⚠️ {@code x}, {@code y}, {@code backgroundWidth} et {@code backgroundHeight}
     * NE sont PAS déclarés par {@code InventoryScreen} mais par son ancêtre
     * {@code HandledScreen}. Les {@code @Shadow} échouaient donc au chargement
     * (« field x was not located in the target class ») et le client refusait de
     * démarrer. On déclare la hiérarchie réelle du mixin : les champs protégés
     * sont alors hérités normalement, sans ombre.
     */
    private InventoryScreenMixin() {
        super(null, null, null);   // jamais appelé : le corps du mixin est fusionné
    }
    @Shadow @Final private RecipeBookWidget recipeBook;

    /** état de repli réellement APPLIQUÉ aux slots (évite de relayouter chaque frame). */
    @Unique private boolean harbor$appliedCraftShown = true;
    @Unique private boolean harbor$laidOut = false;
    /** bouton du livre de recettes, retrouvé une fois en {@code init}. */
    @Unique private ClickableWidget harbor$recipeButton;

    // ══ MISE EN PLACE ════════════════════════════════════════════════════

    /** le panneau est le CADRE de l'asset : 200 × 225 au lieu de 176 × 166. */
    @Inject(method = "init", at = @At("HEAD"))
    private void harbor$resize(CallbackInfo ci) {
        CraftPanelOptions.load();
        this.backgroundWidth = SurvivalInventorySkin.PANEL_W;
        this.backgroundHeight = SurvivalInventorySkin.PANEL_H;
    }

    /** après le vanilla : on récupère le bouton du livre et on pose les slots. */
    @Inject(method = "init", at = @At("TAIL"))
    private void harbor$place(CallbackInfo ci) {
        InventoryScreen self = (InventoryScreen) (Object) this;
        harbor$recipeButton = null;
        for (var e : self.children())
            if (e instanceof TexturedButtonWidget b) { harbor$recipeButton = b; break; }
        harbor$laidOut = false;
        harbor$layout(harbor$craftShown());
    }

    /**
     * Le craft reste visible s'il contient quelque chose ou si le livre de
     * recettes est ouvert : jamais d'objet ni de recette hors d'atteinte.
     */
    @Unique
    private boolean harbor$craftShown() {
        if (!CraftPanelOptions.collapsed) return true;
        if (recipeBook != null && recipeBook.isOpen()) return true;
        return harbor$craftBusy();
    }

    @Unique
    private boolean harbor$craftBusy() {
        var slots = ((InventoryScreen) (Object) this).getScreenHandler().slots;
        for (int i = 1; i <= 4 && i < slots.size(); i++)
            if (slots.get(i).hasStack()) return true;
        return false;
    }

    /** replace TOUS les slots vanilla dans les zones de l'asset. */
    @Unique
    private void harbor$layout(boolean craftShown) {
        if (harbor$laidOut && harbor$appliedCraftShown == craftShown) return;
        harbor$laidOut = true;
        harbor$appliedCraftShown = craftShown;

        var slots = ((InventoryScreen) (Object) this).getScreenHandler().slots;
        int n = Math.min(slots.size(), 46);   // 0..45 = le PlayerScreenHandler vanilla
        for (int i = 0; i < n; i++) {
            int bx, by;
            if (i == 0) {                                  // résultat de craft
                bx = SurvivalInventorySkin.RESULT_BX;
                by = SurvivalInventorySkin.RESULT_BY;
                if (!craftShown) { bx = SurvivalInventorySkin.HIDDEN; by = SurvivalInventorySkin.HIDDEN; }
            } else if (i <= 4) {                           // grille 2×2
                int k = i - 1;
                bx = SurvivalInventorySkin.CRAFT_BX[k & 1];
                by = SurvivalInventorySkin.CRAFT_BY[k >> 1];
                if (!craftShown) { bx = SurvivalInventorySkin.HIDDEN; by = SurvivalInventorySkin.HIDDEN; }
            } else if (i <= 8) {                           // armure, tête → pieds
                bx = SurvivalInventorySkin.ARMOR_BX + (i - 5) * SurvivalInventorySkin.PITCH;
                by = SurvivalInventorySkin.ARMOR_BY;
            } else if (i <= 35) {                          // sac 3×9
                int k = i - 9;
                bx = SurvivalInventorySkin.GRID_BX + (k % 9) * SurvivalInventorySkin.PITCH;
                by = SurvivalInventorySkin.GRID_BY + (k / 9) * SurvivalInventorySkin.PITCH;
            } else if (i <= 44) {                          // barre d'action
                bx = SurvivalInventorySkin.GRID_BX + (i - 36) * SurvivalInventorySkin.PITCH;
                by = SurvivalInventorySkin.HOT_BY;
            } else {                                       // main secondaire
                bx = SurvivalInventorySkin.OFF_BX;
                by = SurvivalInventorySkin.OFF_BY;
            }
            SlotPosAccessor a = (SlotPosAccessor) slots.get(i);
            a.harbor$setX(bx + 1);
            a.harbor$setY(by + 1);
        }
    }

    // ══ RENDU ════════════════════════════════════════════════════════════

    @Inject(method = "drawBackground", at = @At("HEAD"), cancellable = true)
    private void harbor$bg(DrawContext ctx, float delta, int mouseX, int mouseY, CallbackInfo ci) {
        ci.cancel();
        boolean shown = harbor$craftShown();
        harbor$layout(shown);

        // le vanilla replace ce bouton à chaque bascule du livre : on le recadre
        if (harbor$recipeButton != null) {
            harbor$recipeButton.setX(x + SurvivalInventorySkin.RB_X);
            harbor$recipeButton.setY(y + SurvivalInventorySkin.RB_Y);
        }

        boolean locked = CraftPanelOptions.collapsed && shown;
        SurvivalInventorySkin.background(ctx, x, y, mouseX, mouseY, shown, locked,
                ((InventoryScreen) (Object) this).getScreenHandler().slots);
        SurvivalInventorySkin.accessoryItems(ctx,
                MinecraftClient.getInstance().textRenderer, x, y);
        ctx.draw();
    }

    /** repère déjà translaté de (x, y) : tout est en coordonnées PANNEAU ici. */
    @Inject(method = "drawForeground", at = @At("HEAD"), cancellable = true)
    private void harbor$fg(DrawContext ctx, int mouseX, int mouseY, CallbackInfo ci) {
        ci.cancel();
        SurvivalInventorySkin.labels(ctx, MinecraftClient.getInstance().textRenderer);
        ctx.draw();
        SurvivalInventorySkin.wordmark(ctx);   // EN DERNIER, par-dessus tout le contenu
    }

    /** infobulles des éléments Harbor — après le rendu vanilla et ses tooltips. */
    @Inject(method = "render", at = @At("TAIL"))
    private void harbor$tips(DrawContext ctx, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        InventoryScreen self = (InventoryScreen) (Object) this;
        MinecraftClient client = MinecraftClient.getInstance();
        if (!self.getScreenHandler().getCursorStack().isEmpty()) return;

        if (SurvivalInventorySkin.overToggle(x, y, mouseX, mouseY)) {
            boolean locked = CraftPanelOptions.collapsed && harbor$appliedCraftShown;
            ctx.drawTooltip(client.textRenderer,
                    locked ? SurvivalInventorySkin.T_TOG_LOCK
                            : CraftPanelOptions.collapsed ? SurvivalInventorySkin.T_TOG_SHOW
                            : SurvivalInventorySkin.T_TOG_HIDE,
                    mouseX, mouseY);
            return;
        }
        int acc = SurvivalInventorySkin.accessoryAt(x, y, mouseX, mouseY);
        if (acc >= 0) {
            ItemStack st = AccessoriesClientState.equipped(acc);
            if (st.isEmpty())
                ctx.drawTooltip(client.textRenderer, SurvivalInventorySkin.ACC_LABELS[acc],
                        mouseX, mouseY);
            else
                ctx.drawItemTooltip(client.textRenderer, st, mouseX, mouseY);
        }
    }

    // ══ INTERACTION ══════════════════════════════════════════════════════

    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    private void harbor$click(double mx, double my, int button, CallbackInfoReturnable<Boolean> cir) {
        if (button != 0) return;
        InventoryScreen self = (InventoryScreen) (Object) this;
        MinecraftClient client = MinecraftClient.getInstance();
        if (!self.getScreenHandler().getCursorStack().isEmpty()) return;

        if (SurvivalInventorySkin.overToggle(x, y, mx, my)) {
            CraftPanelOptions.collapsed = !CraftPanelOptions.collapsed;
            CraftPanelOptions.save();
            if (client.player != null)
                client.player.playSound(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 0.45f,
                        CraftPanelOptions.collapsed ? 0.9f : 1.15f);
            cir.setReturnValue(true);
            return;
        }
        if (SurvivalInventorySkin.accessoryAt(x, y, mx, my) >= 0) {
            // le serveur reste seul juge : on ouvre SON écran, on n'équipe rien ici
            if (client.getNetworkHandler() != null) client.getNetworkHandler().sendCommand("accessoires");
            if (client.player != null)
                client.player.playSound(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 0.45f, 1.05f);
            cir.setReturnValue(true);
        }
    }
}
