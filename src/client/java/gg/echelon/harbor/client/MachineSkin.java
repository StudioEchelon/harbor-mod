package gg.echelon.harbor.client;

import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;

/**
 * HABILLAGE COMMUN DES ÉCRANS DE BLOC / MACHINE — la « DA métal » du patron,
 * livrée d'abord sur {@link HarborMachineScreen} puis étendue ici à TOUS les
 * écrans ouverts par un bloc, pour qu'ils soient visuellement frères.
 *
 * <p>Elle ne réinvente rien : elle consomme les assets fournis
 * ({@code textures/gui/machine/machine_back.png}, {@code machine_shadow.png},
 * {@code machine_word.png}) via les blits 9-tranches de
 * {@link HarborMachineScreen} — <b>aucune imitation vectorielle du cadre</b>.
 * Seuls les remplissages internes (plaques, touches) sont au shader, dans la
 * palette RELEVÉE sur le PNG du cadre.
 *
 * <p>Interdits respectés : {@code HarborUi} / {@code HarborShaders} /
 * {@code HarborLayout} / {@code harbor_rrect.fsh} sont seulement consommés.
 *
 * <p>Discipline de rendu : formes/textures → {@code ctx.draw()} → items →
 * {@code ctx.draw()} → texte ; le mot-symbole se blit EN DERNIER.
 */
public final class MachineSkin {

    private MachineSkin() { }

    // palette re-exportée (relevée sur machine_back.png par HarborMachineScreen)
    public static final int BORDER = HarborMachineScreen.BORDER;
    public static final int FACE = HarborMachineScreen.FACE;
    public static final int BEVEL_HI = HarborMachineScreen.BEVEL_HI;
    public static final int BEVEL_LO = HarborMachineScreen.BEVEL_LO;
    public static final int SEAM = HarborMachineScreen.SEAM;
    public static final int PLATE = HarborMachineScreen.PLATE;
    public static final int WELL = HarborMachineScreen.WELL;
    public static final int DEEP = HarborMachineScreen.DEEP;

    /** encres de texte lisibles sur le métal (mêmes tokens que l'écran machine). */
    public static final int CREAM = HarborUi.CREAM;
    public static final int CREAM_DIM = 0xC0F2E9DA;
    public static final int CREAM_FAINT = 0x8CF2E9DA;
    /** voile posé sur le monde, identique à celui de HarborUtilityScreen. */
    public static final int VEIL = 0x901A1512;

    /** hauteur de la bande d'onglets — MÊME valeur que {@link HarborUi#TAB_H}
     *  pour que les hit-tests déjà écrits dans les écrans restent valides. */
    public static final int TAB_H = HarborUi.TAB_H;

    /** Y du corps d'un dossier métal ouvert en {@code y} (même contrat que
     *  {@link HarborUi#bodyY}). */
    public static int bodyY(int y) { return HarborUi.bodyY(y); }

    /**
     * DÉBORD RÉSERVÉ AU MOT-SYMBOLE au-dessus du cadre : moitié de sa hauteur.
     * Un écran doit descendre son cadre d'autant pour que le graffiti ne sorte
     * pas de la fenêtre (même calcul que {@code HarborMachineScreenHandler}).
     */
    public static int wordOverhang(int frameW) { return wordH(frameW) / 2; }

    /** largeur du mot-symbole : 60 % du cadre (maquette du patron). */
    public static int wordW(int frameW) { return Math.round(frameW * 0.60f); }

    /** hauteur déduite du RATIO DE L'ENCRE RÉELLE du PNG (1877 × 717). */
    public static int wordH(int frameW) {
        return Math.round(wordW(frameW)
                * (HarborMachineScreen.WORD_RH / (float) HarborMachineScreen.WORD_RW));
    }

    /** voile sur le monde, en forme SDF grainée (jamais un fill dur). */
    public static void veil(DrawContext ctx, int screenW, int screenH) {
        HarborShaders.rrect(ctx, -8, -8, screenW + 16, screenH + 16, 0, VEIL, 0, 0, 0.05f);
    }

    /** socle d'ombre du patron ({@code machine_shadow.png}). */
    public static void shadowPlate(DrawContext ctx, int px, int py, int pw, int ph) {
        HarborMachineScreen.shadowPlate(ctx, px, py, pw, ph);
    }

    /**
     * CADRE EN STRUCTURE — {@code machine_back.png} blité en 9-tranches, posé
     * sur sa plaque d'ombre. C'est LE conteneur commun à tous les écrans de
     * bloc : « ça en structure, avec le logo en haut ».
     */
    public static void frame(DrawContext ctx, int fx, int fy, int fw, int fh) {
        shadowPlate(ctx, fx - 6, fy - 2, fw + 12, fh + 14);
        HarborMachineScreen.nineSlice(ctx, HarborMachineScreen.TEX_BACK, fx, fy, fw, fh,
                HarborMachineScreen.BACK_U, HarborMachineScreen.BACK_V,
                HarborMachineScreen.BACK_RW, HarborMachineScreen.BACK_RH,
                HarborMachineScreen.BACK_SLICE, HarborMachineScreen.BACK_CORNER);
    }

    /** sous-panneau creusé dans la palette du cadre. */
    public static void plate(DrawContext ctx, float px, float py, float pw, float ph, float r) {
        HarborMachineScreen.plate(ctx, px, py, pw, ph, r, PLATE);
    }

    /** logement creusé (fond de case / de piste). */
    public static void well(DrawContext ctx, float px, float py, float pw, float ph, float r) {
        HarborMachineScreen.plate(ctx, px, py, pw, ph, r, WELL);
    }

    /** case d'inventaire à la DA métal — géométrie identique à HarborUi.slot(). */
    public static void slot(DrawContext ctx, float sx, float sy, float size) {
        HarborShaders.rrect(ctx, sx - 0.5f, sy - 0.5f, size + 1f, size + 1f, 4f, BORDER);
        HarborShaders.rrect(ctx, sx, sy, size, size, 3.5f, WELL);
        HarborShaders.embossInset(ctx, sx, sy, size, size, 3.5f);
    }

    /** touche métal — « un bouton exactement de la même couleur que le cadre ». */
    public static void key(DrawContext ctx, float px, float py, float pw, float ph, boolean hover) {
        HarborMachineScreen.metalKey(ctx, px, py, pw, ph, hover);
    }

    /**
     * BOUTON MÉTAL COMPLET (touche + libellé centré). {@code enabled == false}
     * grise l'encre sans changer la touche : la DA reste homogène.
     */
    public static void button(DrawContext ctx, TextRenderer tr, int bx, int by, int bw, int bh,
                              String label, boolean hover, boolean enabled) {
        button(ctx, tr, bx, by, bw, bh, HarborUi.t(label), hover, enabled);
    }

    /** même bouton, à partir d'un {@link Text} déjà construit (évite de
     *  reconstruire {@code HarborUi.t(label)} à chaque frame côté appelant). */
    public static void button(DrawContext ctx, TextRenderer tr, int bx, int by, int bw, int bh,
                              Text label, boolean hover, boolean enabled) {
        key(ctx, bx, by, bw, bh, hover && enabled);
        int tw = tr.getWidth(label);
        ctx.drawText(tr, label, bx + (bw - tw) / 2, by + (bh - 8) / 2,
                enabled ? HarborMachineScreen.WORD_INK : CREAM_FAINT, false);
    }

    /**
     * DOSSIER MÉTAL À ONGLETS — remplaçant strict de
     * {@link HarborUi#folder} : <b>même géométrie de languettes</b>
     * ({@code x + 14}, largeur {@code 26 + largeur du texte}, pas de 6, bande
     * de {@link #TAB_H}) pour que les hit-tests déjà écrits dans les écrans
     * restent exacts, mais peint dans la DA métal : languettes en touche métal,
     * corps = cadre {@code machine_back} en 9-tranches.
     *
     * @return index de l'onglet survolé, -1 sinon.
     */
    public static int folder(DrawContext ctx, TextRenderer tr, int x, int y, int w, int h,
                             String[] tabs, int selected, int mouseX, int mouseY) {
        Text[] tabsText = new Text[tabs.length];
        for (int i = 0; i < tabs.length; i++) tabsText[i] = HarborUi.t(tabs[i]);
        return folder(ctx, tr, x, y, w, h, tabsText, selected, mouseX, mouseY);
    }

    /** même dossier à onglets, à partir de libellés {@link Text} déjà construits
     *  (évite de reconstruire {@code HarborUi.t(tabs[i])} deux fois par onglet
     *  et par frame côté appelant). */
    public static int folder(DrawContext ctx, TextRenderer tr, int x, int y, int w, int h,
                             Text[] tabs, int selected, int mouseX, int mouseY) {
        int bodyY = bodyY(y);
        int hovered = -1;

        // corps d'abord : les languettes doivent MORDRE dessus, pas l'inverse
        frame(ctx, x, bodyY, w, h - TAB_H);
        // surface de travail : une plaque d'ombre + une plaque, comme les
        // sous-panneaux de l'écran machine (le texte n'atterrit jamais sur
        // l'aplat clair du cadre).
        shadowPlate(ctx, x + 4, bodyY + 4, w - 8, h - TAB_H - 8);
        plate(ctx, x + 7, bodyY + 6, w - 14, h - TAB_H - 13, 6f);

        int tx = x + 14;
        for (int i = 0; i < tabs.length; i++) {
            int tw = 26 + tr.getWidth(tabs[i]);
            boolean hov = mouseX >= tx && mouseX <= tx + tw && mouseY >= y && mouseY <= bodyY;
            if (hov) hovered = i;
            boolean sel = i == selected;
            int ty = y + (sel ? 0 : 4);
            // la languette plonge sous le corps : elle déborde de 12 px vers le bas
            key(ctx, tx, ty, tw, TAB_H + 12 - (sel ? 0 : 4), sel || hov);
            if (!sel) {
                // languette au repos : assombrie d'un voile de bordure
                HarborShaders.rrect(ctx, tx + 1, ty + 1, tw - 2, TAB_H + 6, 3f,
                        (BORDER & 0xFFFFFF) | 0x66000000);
            }
            ctx.drawText(tr, tabs[i], tx + 13, ty + 6,
                    sel ? HarborMachineScreen.WORD_INK : CREAM_DIM, false);
            tx += tw + 6;
        }
        return hovered;
    }

    /**
     * MOT-SYMBOLE HARBOR À CHEVAL SUR LE BORD HAUT — <b>à blitter EN DERNIER</b>
     * (règle projet). {@code frameY} est le haut du CADRE (pas de la bande
     * d'onglets). Réduit proportionnellement si la fenêtre ne peut pas accorder
     * tout le débord, plutôt que de sortir de l'écran.
     */
    public static void wordmark(DrawContext ctx, int frameX, int frameY, int frameW) {
        int over = wordOverhang(frameW);
        if (over <= 0) return;
        float k = Math.min(1f, Math.max(0f, frameY - 2) / (float) over);
        if (k <= 0.05f) return;
        int ww = Math.round(wordW(frameW) * k);
        int wh = Math.round(wordH(frameW) * k);
        ctx.drawTexture(HarborMachineScreen.TEX_WORD,
                frameX + (frameW - ww) / 2, frameY - wh / 2, ww, wh,
                HarborMachineScreen.WORD_U, HarborMachineScreen.WORD_V,
                HarborMachineScreen.WORD_RW, HarborMachineScreen.WORD_RH,
                HarborMachineScreen.TEX_W, HarborMachineScreen.TEX_H);
    }
}
