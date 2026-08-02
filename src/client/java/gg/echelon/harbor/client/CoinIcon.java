package gg.echelon.harbor.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Identifier;

/**
 * Icône officielle de la monnaie CoinZ (pièce 3D argent/or, clé en relief).
 *
 * <p>Elle remplace le {@code ❖} textuel ({@code CoinZ.SYMBOL}) dans les
 * contextes <b>visuels</b> : écrans, HUD, bandeaux. Le {@code ❖} reste en
 * place partout où le rendu est du <b>texte pur</b> — chat, fil d'infos,
 * toasts, logs, tooltips : on ne blit pas une texture dans une ligne de texte.
 *
 * <p>Contraintes de rendu du mod respectées :
 * <ul>
 *   <li>c'est une <b>texture</b> → à appeler dans la PASSE 1
 *       (formes/textures), avant le {@code ctx.draw()} qui précède les textes ;
 *       le texte du montant est ensuite décalé de {@link #ADVANCE} ;</li>
 *   <li><b>zéro allocation par frame</b> : aucun objet créé ici, l'Identifier
 *       est une constante ;</li>
 *   <li>aucun uniform de shader touché — {@code drawTexture} ne passe pas par
 *       {@code harbor_rrect.fsh}.</li>
 * </ul>
 *
 * <p>La texture servie est le dérivé <b>128×128</b>, pas la source 1024² :
 * l'icône s'affiche entre 9 et 16 px, charger un 1024² coûterait 4 Mo de
 * VRAM pour rien (cf. {@code assets/harbor/textures/gui/coinz/README.md}).
 */
public final class CoinIcon {

    private CoinIcon() { }

    private static final Identifier TEX = Identifier.of("harbor", "textures/gui/coinz/coin-128.png");
    private static final int SRC = 128;

    /** diamètre par défaut : la hauteur d'une ligne de texte ({@code TEXT_H = 9}). */
    public static final int SIZE = 9;

    /** largeur à réserver devant le montant : la pièce + sa gouttière. */
    public static final int ADVANCE = SIZE + 2;

    /** blit libre (taille choisie par l'appelant). PASSE 1 uniquement. */
    public static void blit(DrawContext ctx, int x, int y, int size) {
        ctx.drawTexture(TEX, x, y, size, size, 0, 0, SRC, SRC, SRC, SRC);
    }

    /**
     * Blit calé sur une ligne de texte posée par
     * {@code HarborLayout.left(ctx, tr, txt, x, y, h, color)} : même {@code x},
     * même {@code y}, même hauteur de ligne {@code h}. La pièce est centrée
     * verticalement dans la ligne — une forme ronde a besoin de ce calage pour
     * paraître alignée avec un chiffre.
     */
    public static void inline(DrawContext ctx, int x, int y, int h) {
        ctx.drawTexture(TEX, x, y + (h - SIZE) / 2, SIZE, SIZE, 0, 0, SRC, SRC, SRC, SRC);
    }

    /**
     * Blit atténué, pour les HUD qui apparaissent/disparaissent en fondu
     * (le bandeau de remerciement). {@code alpha} suit exactement celui du
     * texte voisin, sinon la pièce resterait opaque pendant le fondu.
     * La couleur du shader est remise à neutre juste après — sans quoi tous
     * les draws suivants hériteraient de l'atténuation.
     */
    public static void blitFaded(DrawContext ctx, int x, int y, int size, float alpha) {
        if (alpha <= 0f) return;
        ctx.setShaderColor(1f, 1f, 1f, alpha > 1f ? 1f : alpha);
        ctx.drawTexture(TEX, x, y, size, size, 0, 0, SRC, SRC, SRC, SRC);
        ctx.setShaderColor(1f, 1f, 1f, 1f);
    }
}
