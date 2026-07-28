package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.HarborShaders;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.CreativeInventoryScreen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.screen.slot.Slot;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.collection.DefaultedList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * INVENTAIRE CRÉATIF → habillage Harbor ({@code inventaire_crea.png}).
 *
 * <h2>Périmètre : le strict minimum, volontairement</h2>
 * Deux versions précédentes cassaient l'interaction (onglets non cliquables).
 * Celle-ci <b>n'intercepte plus AUCUNE méthode d'entrée ni de géométrie</b> :
 * ni {@code isClickInTab}, ni {@code getTabX}/{@code getTabY}, ni
 * {@code renderTabIcon}, ni {@code renderTabTooltipIfHovered}, ni
 * {@code isClickInScrollbar}, ni {@code mouseDragged} / {@code mouseClicked} /
 * {@code mouseScrolled} ; et <b>aucun {@code Slot} n'est déplacé</b>
 * ({@link SlotPosAccessor} n'est plus utilisé ici).
 * {@code backgroundWidth}/{@code backgroundHeight} gardent leurs valeurs
 * vanilla (195×136) : onglets, ascenseur, champ de recherche, bornes de
 * l'écran et pagination Fabric sont EXACTEMENT ceux de Mojang.
 *
 * <p>Il ne reste qu'un point de contact : le {@link Redirect} sur l'unique
 * appel {@code DrawContext.drawTexture(Identifier,IIIIII)} de
 * {@code drawBackground} — celui qui peint la planche du panneau. On peint le
 * cadre ambre à la place, puis les logements de cases (décoratifs, dessinés
 * SOUS les items, lus en seule lecture depuis {@code slot.x}/{@code slot.y}).
 * Tout le reste de {@code drawBackground} — onglets, recherche, ascenseur,
 * aperçu du joueur — continue de s'exécuter tel quel, dans l'ordre vanilla.
 *
 * <p>Effet de bord voulu : ce même appel était jusqu'ici capté par
 * {@code ContainerBackgroundMixin} (il matche {@code textures/gui/container/…}
 * en u=v=0 sur grande surface), qui repeignait le créatif en panneau navy — le
 * « on l'avait déjà modifié, il est laid » du patron. Le redirect le
 * court-circuite.
 *
 * <h2>Cadrage : c'est l'asset qui s'adapte à vanilla</h2>
 * Le cadre est mis à l'échelle sur la HAUTEUR du panneau vanilla, ratio
 * strictement préservé (jamais d'étirement), et centré sur lui. À cette échelle
 * (s ≈ 0,1068) la grande zone brune tombe naturellement autour de la grille
 * 9×5 et de l'ascenseur : zone x 6,5..188,5 / y 12,6..110,7 contre grille
 * x 8..172, ascenseur jusqu'à 189, y 17..107. Les imperfections restantes sont
 * listées en fin de classe.
 */
@Mixin(CreativeInventoryScreen.class)
public abstract class CreativeScreenMixin
        extends HandledScreen<CreativeInventoryScreen.CreativeScreenHandler> {

    protected CreativeScreenMixin(CreativeInventoryScreen.CreativeScreenHandler handler,
                                  PlayerInventory inventory, Text title) {
        super(handler, inventory, title);
    }

    @Unique private static final Identifier HARBOR$TEX =
            Identifier.of("harbor", "textures/gui/inventaire_crea.png");

    /** dimensions natives du PNG. */
    @Unique private static final int IMG_W = 2950, IMG_H = 1960;
    /** cadre = bande d'encre réelle, wordmark exclu : x 521..2388, y 424..1696
     *  (mesuré au pixel sur l'asset, ne pas ré-estimer). */
    @Unique private static final int FR_L = 521, FR_T = 424, FR_W = 1868, FR_H = 1273;

    /** creux des cases : brun sombre relevé dans l'asset. */
    @Unique private static final int BOARD_HOLE = 0xFF9A5F24;

    /** une seule alerte, pas un log par frame. */
    @Unique private static boolean harbor$skinFailed;

    /**
     * Remplace la planche vanilla par le cadre ambre. La signature reproduit
     * celle de {@code DrawContext.drawTexture(Identifier,int,int,int,int,int,int)} ;
     * les paramètres vanilla ne servent qu'au repli.
     */
    @Redirect(method = "drawBackground",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/DrawContext;drawTexture("
                            + "Lnet/minecraft/util/Identifier;IIIIII)V"))
    private void harbor$panel(DrawContext ctx, Identifier vanillaTex,
                              int px, int py, int u, int v, int w, int h) {
        if (harbor$skinFailed) {                       // repli : planche vanilla
            ctx.drawTexture(vanillaTex, px, py, u, v, w, h);
            return;
        }
        try {
            // ── passe TEXTURE : cadre à l'échelle de la hauteur du panneau,
            //    ratio préservé, centré horizontalement sur lui.
            int dh = this.backgroundHeight;
            int dw = Math.round(FR_W * (dh / (float) FR_H));
            int dx = this.x + (this.backgroundWidth - dw) / 2;
            ctx.drawTexture(HARBOR$TEX, dx, this.y, dw, dh,
                    FR_L, FR_T, FR_W, FR_H, IMG_W, IMG_H);
            ctx.draw();

            // ── passe FORMES : logements de cases. Purement décoratif —
            //    dessiné SOUS les items (drawBackground précède le rendu des
            //    slots) et lu en SEULE LECTURE depuis slot.x/slot.y, donc
            //    toujours pile sous la zone cliquable vanilla, par construction.
            DefaultedList<Slot> slots = this.handler.slots;
            for (int i = 0; i < slots.size(); i++) {
                Slot sl = slots.get(i);
                // vanilla parque les slots de craft de l'onglet inventaire à
                // (-2000,-2000) pour les masquer : pas de logement pour eux.
                if (!sl.isEnabled() || sl.x < -100) continue;
                int cx = this.x + sl.x - 1, cy = this.y + sl.y - 1;
                HarborShaders.rrect(ctx, cx, cy, 18, 18, 3.5f, BOARD_HOLE);
                HarborShaders.embossInset(ctx, cx, cy, 18, 18, 3.5f);
            }
            ctx.draw();
        } catch (Throwable t) {
            harbor$skinFailed = true;
            org.slf4j.LoggerFactory.getLogger("harbor")
                    .error("[harbor] habillage du creatif abandonne, retour a la planche vanilla", t);
        }
    }

    // ── IMPERFECTIONS ASSUMÉES (géométriques, pas des oublis) ───────────────
    //
    // 1. Les deux panneaux bas de la maquette ne peuvent pas accueillir la
    //    hotbar vanilla. À l'échelle où le cadre couvre le panneau (s ≈ 0,1068)
    //    le panneau bas large fait 1211·s ≈ 129 unités quand la rangée de
    //    9 slots en fait 164 ; et pour qu'il en fasse 164 il faudrait s ≥ 0,135,
    //    échelle à laquelle l'écart vertical zone→panneau de l'asset (952·s
    //    ≥ 129) dépasse l'écart vanilla grille→hotbar, figé à 94. Aucune
    //    échelle unique ne satisfait les deux : la hotbar déborde du panneau
    //    large vers la droite. Corriger exigerait de déplacer les slots, ce
    //    qui est précisément ce qui est interdit ici.
    //
    // 2. Le mot-symbole « INVENTAIRE » n'est PAS dessiné. Autour du bord haut
    //    du cadre il occupe la bande y ≈ −20…+21 ; la rangée d'onglets vanilla
    //    occupe y −28…+4, ses icônes y −19…−3. Les deux sont ancrées au même
    //    bord, à TOUTE échelle : le wordmark recouvrirait les icônes de trois
    //    onglets et le champ de recherche. Entre le logo et des onglets
    //    lisibles, le choix est fait pour les onglets — le cadre est donc
    //    blitté à partir de y = 424 de l'asset, le graffiti reste hors champ.
}
