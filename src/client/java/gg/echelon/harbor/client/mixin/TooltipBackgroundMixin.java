package gg.echelon.harbor.client.mixin;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.tooltip.TooltipBackgroundRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * TOOLTIPS Harbor — DA « timbre ». Remplace le cadre violet vanilla partout
 * (inventaire, coffres, boutique, HDV…).
 *
 * <p>Même langage de forme que les panneaux et les touches : coins
 * <b>chanfreinés</b> et material toon (contour, biseau et grain dérivés de la
 * seule couleur). Une infobulle à coins ronds au-dessus d'un dossier chanfreiné
 * trahissait immédiatement le placage.
 *
 * <p>Deux éléments de la DA sont volontairement ÉCARTÉS ici :
 * <ul>
 *   <li><b>le poinçon</b> — ses trous sont réellement transparents ; sur une
 *       infobulle flottante on verrait le monde à travers, derrière le texte ;</li>
 *   <li><b>la hachure</b> — des lignes gravées tous les 4,5 px sous un texte
 *       dense et petit le rendent illisible. Le grain du material suffit.</li>
 * </ul>
 * Les deux restent réservés aux grands panneaux, où ils ont la place de se lire.
 */
@Mixin(TooltipBackgroundRenderer.class)
public class TooltipBackgroundMixin {

    /** JADE TRÈS PROFOND, presque neutre — et c'est un choix mesuré, pas un
     *  manque d'audace. Les couleurs de rareté de Minecraft sont sombres par
     *  nature : {@code #AA00AA} (épique) plafonne à <b>3,29:1 même sur du noir
     *  pur</b>. Sur un jade franc ({@code #0B4136}) il tombait à 1,8:1, très
     *  en dessous du vanilla (3,2:1) — on aurait sacrifié une info de jeu à un
     *  effet de style. Ici : violet 2,7:1 · bleu 3,4:1 · blanc 17:1.
     *
     *  <p>L'identité d'une infobulle vient donc de sa SILHOUETTE (chanfrein,
     *  biseau, grain) et du filet d'accent teal — pas du fond, qui a un texte
     *  à porter. */
    private static final int BODY = 0xF6061F19;
    /** filet de tête en teal vif : petite surface, fort contraste — c'est là
     *  qu'on dépense la couleur de marque, pas dans le fond. */
    private static final int ACCENT = 0x8C2AA88C;

    /** réglages du material, à l'échelle d'une infobulle (le panneau plein écran
     *  utilise 12 / 4,5 / 17 / 5). */
    private static final float CHAMFER = 7f, HACHURE = 4.5f, PUNCH_PERIOD = 11f, PUNCH_R = 3.2f;

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private static void harbor$modernTooltip(DrawContext ctx, int x, int y, int width, int height, int z,
                                             CallbackInfo ci) {
        ci.cancel();
        float x0 = x - 4, y0 = y - 4;
        float w2 = width + 8, h2 = height + 8;
        float ch = Math.min(CHAMFER, Math.min(w2, h2) * 0.22f);
        // sous ~26 px de petit côté, la dentelure grignoterait toute la bordure :
        // on garde alors le chanfrein et la hachure, mais sans poinçon.
        boolean punch = Math.min(w2, h2) >= 26f;

        var m = ctx.getMatrices();
        m.push();
        m.translate(0, 0, z);

        // AUCUNE ombre portée — le poinçon perce vraiment l'alpha, une ombre
        // derrière se verrait à travers chaque trou (demi-disques noirs).
        // Une impression ne projette pas d'ombre : le relief vient du biseau.
        gg.echelon.harbor.client.HarborShaders.stamp(ctx, x0, y0, w2, h2, BODY,
                ch, HACHURE, punch ? PUNCH_PERIOD : 0f, punch ? PUNCH_R : 0f);
        gg.echelon.harbor.client.HarborShaders.vignette(ctx, x0, y0, w2, h2, ch);
        // filet de tête teal : petite surface, fort contraste — c'est là qu'on
        // dépense la couleur de marque, pas dans un fond qui porte du texte.
        gg.echelon.harbor.client.HarborShaders.rrect(ctx, x0 + ch, y0 + 2f,
                Math.max(0f, w2 - ch * 2f), 1.5f, 0.75f, ACCENT);

        m.pop();
    }
}
