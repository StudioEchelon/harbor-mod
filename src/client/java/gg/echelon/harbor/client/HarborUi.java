package gg.echelon.harbor.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

/**
 * Kit UI Harbor v3 — DA ÉDITORIALE FLAT : fond papier plein écran, grosses
 * typos Zalando, pilules stickers à ombre décalée, onglets dossier.
 * Palette : crème / encre / teal / orange / or / lilas / rouge.
 */
public final class HarborUi {

    public static final Style FONT = Style.EMPTY.withFont(Identifier.of("harbor", "smooth"));
    /** MÊME famille, graisse Bold (Zalando Sans Expanded Bold) — réservée aux
     *  libellés d'action et aux valeurs qui doivent claquer. Le provider dérive
     *  de {@code smooth}, donc les 96 emoji bitmaps restent résolus : un
     *  libellé comme « 🗺 ZONE MAP » ne perd pas son glyphe. */
    public static final Identifier FONT_BOLD_ID = Identifier.of("harbor", "bold");
    public static final Style BOLD = Style.EMPTY.withFont(FONT_BOLD_ID);

    /** passe un libellé déjà construit en graisse Bold sans perdre sa couleur. */
    public static net.minecraft.text.Text bold(net.minecraft.text.Text t) {
        return t.copy().styled(s -> s.withFont(FONT_BOLD_ID));
    }
    public static final Style TITLE = Style.EMPTY.withFont(Identifier.of("harbor", "title"));
    /** script signature (étiquettes façon Cinnacin). */
    public static final Style SCRIPT = Style.EMPTY.withFont(Identifier.of("harbor", "script"));

    // encres lisibles sur papier crème (anciennes constantes re-teintées :
    // tous les écrans du kit passent à la DA sans se réécrire)
    public static final int GREEN = 0xFF1E8A6E;    // teal encre
    public static final int GOLD = 0xFFC77E1F;     // or brûlé
    public static final int DIM = 0xFF8A8073;      // gris chaud
    public static final int WHITE = 0xFF17242A;    // ENCRE (texte principal)

    public static final int CREAM = 0xFFF2E9DA, INK = 0xFF17242A;
    public static final int TEAL = 0xFF2AA88C, ORANGE = 0xFFF25C2A, YELLOW = 0xFFF2B33D,
            LILAC = 0xFFB2A2E8, RED = 0xFFD64538;
    /** ENCRE DE DOSSIER — identité « timbre » (le teal du logo Harbor).
     *
     *  <p>Ces constantes gardent leur nom historique (21 écrans les passent à
     *  {@link #folder}) mais portent désormais le teal de la charte : basculer
     *  ici bascule TOUT le kit d'un coup, sans réécrire un seul écran.
     *
     *  <p>Le fond doit rester SOMBRE : tous les écrans écrivent en clair dessus
     *  (crème, pâle, vert de récompense, or des étoiles). Mesuré sur ce teal
     *  profond — crème 7,6:1 · pâle 7,3:1 · vert 5,7:1 · or 4,9:1, donc tout
     *  passe le seuil de 4,5:1.
     *
     *  <p><b>Piège :</b> un teal MOYEN (ex. {@code #2AA88C}, l'accent) paraît
     *  plus proche de la charte mais fait tomber ces quatre couleurs entre
     *  1,6:1 et 2,5:1 — illisible. Un ton moyen est le pire fond possible :
     *  ni le texte clair ni le texte sombre n'y tiennent. Garder
     *  {@link #TEAL} pour les accents, jamais pour un fond de dossier. */
    public static final int CYAN = 0xFF0F5244, CYAN_DARK = 0xFF0A3A30, CYAN_PALE = 0xCCDCE6FF;

    private HarborUi() {}

    public static Text t(String s) { return Text.literal(s).setStyle(FONT); }

    /** i18n : traduit une clé de lang en String brute (pour les helpers à label String). */
    public static String tr(String key, Object... args) {
        return net.minecraft.client.resource.language.I18n.translate(key, args);
    }

    public static Text big(String s) { return Text.literal(s).setStyle(TITLE); }

    public static Text script(String s) { return Text.literal(s).setStyle(SCRIPT); }

    /** fond papier PLEIN ÉCRAN (grain crème). */
    public static void paper(DrawContext ctx, int w, int h) {
        ctx.drawGuiTexture(Identifier.of("harbor", "paper"), 0, 0, w, h);
    }

    public static void paperDark(DrawContext ctx, int w, int h) {
        ctx.drawGuiTexture(Identifier.of("harbor", "paper_dark"), 0, 0, w, h);
    }

    /** gros titre éditorial : Zalando Bold + surligneur arrondi vectoriel. */
    public static void headline(DrawContext ctx, TextRenderer tr, int x, int y, String label, int accent) {
        Text b = big(label);
        HarborShaders.rrect(ctx, x - 6, y + 10, tr.getWidth(b) + 12, 14, 5, accent);
        ctx.drawText(tr, b, x, y, INK, false);
    }

    /** accent int → nom de pilule la plus proche. */
    private static String pillOf(int accent) {
        int r = (accent >> 16) & 0xFF, g = (accent >> 8) & 0xFF, b = accent & 0xFF;
        if (r > 200 && g < 110 && b < 110) return "red";
        if (r > 200 && g > 130 && b < 110) return (g > 165) ? "gold" : "orange";
        if (r > 150 && b > 200) return "lilac";
        if (g > 120 && b > 90 && r < 120) return "teal";
        if (r < 80 && g < 90) return "ink";
        return "teal";
    }

    private static int colOf(int accent) {
        return switch (pillOf(accent)) {
            case "red" -> RED;
            case "gold" -> YELLOW;
            case "orange" -> ORANGE;
            case "lilac" -> LILAC;
            case "ink" -> INK;
            default -> TEAL;
        };
    }

    /** carte papier VECTORIELLE : ombre encre décalée + arrondi parfait. */
    public static void panel(DrawContext ctx, int x, int y, int w, int h) {
        HarborShaders.shadow(ctx, x + 2, y + 4, w - 3, h - 3, 10, 5f, 0x3317242A); // ombre portée douce
        HarborShaders.rrect(ctx, x + 3, y + 3, w - 3, h - 3, 10, INK);          // ombre flat décalée
        HarborShaders.rrect(ctx, x, y, w - 3, h - 3, 10, CREAM);
        HarborShaders.embossTop(ctx, x, y, w - 3, h - 3, 10);                   // surface bombée
    }

    /** bloc encre (texte crème dessus). */
    public static void inkCard(DrawContext ctx, int x, int y, int w, int h) {
        HarborShaders.rrect(ctx, x, y, w, h, 10, INK);
    }

    /** bouton pilule sticker 100 % vecteur : ombre décalée, hover = liseré crème. */
    public static boolean button(DrawContext ctx, TextRenderer tr, int x, int y, int w, int h,
                                 String label, int mouseX, int mouseY, int accent) {
        boolean hover = mouseX >= x && mouseX <= x + w && mouseY >= y && mouseY <= y + h;
        String v = pillOf(accent);
        int col = colOf(accent);
        float r = (h - 3) / 2f;   // pilule pleine (rayon = moitié de la hauteur DESSINÉE h-3)
        int lift = hover ? 2 : 0;   // le bouton se soulève, l'ombre s'étire
        // ombre portée feutrée : plus étalée au survol (le bouton monte) —
        // offset ≤ 2 px, plus d'ombre encre dure (effet sticker)
        HarborShaders.shadow(ctx, x + 1, y + 2 + lift, w - 3, h - 3, r, hover ? 8f : 6f, 0x4A17242A);
        HarborShaders.rrect(ctx, x, y - lift, w - 3, h - 3, r,
                hover ? brighten(col, 14) : col, 0, 0, 0.06f);
        // surface physique bombée (highlight plus clair au survol)
        HarborShaders.embossTop(ctx, x, y - lift, w - 3, h - 3, r,
                hover ? 0x3BFFFFFF : HarborShaders.HILITE, HarborShaders.INNER_SHADOW);
        Text txt = t(label);
        int tc = v.equals("gold") || v.equals("lilac") ? INK : CREAM;
        ctx.drawText(tr, txt, x + (w - 3) / 2 - tr.getWidth(txt) / 2,
                y - lift + (h - 11) / 2, tc, false);
        return hover;
    }

    private static int brighten(int argb, int d) {
        int r = Math.min(255, ((argb >> 16) & 0xFF) + d);
        int g = Math.min(255, ((argb >> 8) & 0xFF) + d);
        int b = Math.min(255, (argb & 0xFF) + d);
        return (argb & 0xFF000000) | (r << 16) | (g << 8) | b;
    }

    /** onglet dossier vectoriel (languette + corps). */
    public static boolean tab(DrawContext ctx, TextRenderer tr, int x, int y, int w, int h,
                              String label, boolean selected, int mouseX, int mouseY, int accent) {
        boolean hover = mouseX >= x && mouseX <= x + w && mouseY >= y && mouseY <= y + h;
        int col = selected ? colOf(accent) : INK;
        int tabW = Math.min(w / 2, 14 + tr.getWidth(t(label)) + 14);
        HarborShaders.rrect(ctx, x + 4, y, tabW, h * 0.6f, 6, col);              // languette
        HarborShaders.rrect(ctx, x, y + h * 0.35f, w, h * 0.65f, 6, col);        // corps
        ctx.drawText(tr, t(label), x + 14, y + 4, selected ? INK == col ? CREAM : INK : CREAM, false);
        return hover;
    }

    /** case d'inventaire vectorielle : creusée, coins doux. */
    public static void slot(DrawContext ctx, int x, int y, int size) {
        HarborShaders.rrect(ctx, x + 1, y + 1, size, size, 4, 0x3017242A);
        HarborShaders.rrect(ctx, x, y, size, size, 4, 0xFFE4D9C6);
        HarborShaders.embossInset(ctx, x, y, size, size, 4);   // case creusée
    }

    /** HAUTEUR DE LA BANDE D'ONGLETS du dossier. Publique car le corps du dossier
     *  commence exactement dessous : tout écran qui code « y + 18 » en dur dessine
     *  son titre DANS les languettes (bug de chevauchement historique). */
    public static final int TAB_H = 22;

    /** Y du CORPS d'un dossier ouvert en {@code y}. Unique source de vérité :
     *  les écrans doivent appeler ceci, jamais réécrire l'offset à la main. */
    public static int bodyY(int y) { return y + TAB_H; }

    /** DOSSIER GÉANT À ONGLETS (la ref éditoriale) : languettes en haut, corps
     *  feutré, ombre douce, posé PAR-DESSUS le monde. Renvoie l'onglet survolé. */
    public static int folder(DrawContext ctx, TextRenderer tr, int x, int y, int w, int h,
                             String[] tabs, int selected, int mouseX, int mouseY,
                             int color, int colorDark) {
        int tabH = TAB_H, bodyY = bodyY(y);
        HarborShaders.shadow(ctx, x + 2, bodyY + 9, w, (float) (h - tabH), 14, 9f, 0x9917242A);

        int hovered = -1;
        int tx = x + 14;
        for (int i = 0; i < tabs.length; i++) {
            int tw = 26 + tr.getWidth(t(tabs[i]));
            boolean hov = mouseX >= tx && mouseX <= tx + tw && mouseY >= y && mouseY <= bodyY;
            if (hov) hovered = i;
            boolean sel = i == selected;
            // la languette plonge sous le corps : seuls ses coins hauts existent
            HarborShaders.rrect(ctx, tx, y + (sel ? 0 : 4), tw, tabH + 12, 8,
                    sel ? color : colorDark, 0, 0, 0.10f);
            // corps et languettes sont SOMBRES → texte clair dans les deux cas
            // (crème 7,6:1 sur la languette active, pâle ~9:1 sur les autres).
            ctx.drawText(tr, t(tabs[i]), tx + 13, y + 6 + (sel ? 0 : 4),
                    sel ? CREAM : CYAN_PALE, false);
            tx += tw + 6;
        }

        // CORPS EN MATERIAL « TIMBRE » : coins chanfreinés, hachure gravée,
        // poinçon (vrais trous) et grain, calculés par le fragment shader.
        // Remplace rrect + embossTop : 1 quad au lieu de ~10, donc AUSSI un gain
        // de draw calls sur un appel qui tourne à chaque frame.
        HarborShaders.stamp(ctx, x, bodyY, w, h - tabH, color);
        // vignette : sans elle l'aplat paraît plat et « web ». Le kit en posait
        // une sur chaque carte — c'est ce qui donne le poids d'un objet imprimé.
        HarborShaders.vignette(ctx, x, bodyY, w, h - tabH, HarborShaders.STAMP_CHAMFER);
        return hovered;
    }

    /** ligne de titre (compat) : encre + marqueur arrondi. */
    public static void title(DrawContext ctx, TextRenderer tr, int x, int y, String label) {
        int w = tr.getWidth(t(label));
        HarborShaders.rrect(ctx, x - 3, y + 5, w + 6, 6, 3, 0x66F2B33D);
        ctx.drawText(tr, t(label), x, y, INK, false);
    }

    // ── VAGUES ────────────────────────────────────────────────────────────────
    // colonnes CONTIGUËS (l'ancien pas de 3 avec fill de 2 laissait un peigne
    // de trous 1px → l'effet "triangles blancs")

    /** HOULE : 2-3 couches de sinus superposées, crêtes rondes, remplies
     *  jusqu'en bas. La couche 0 est derrière (la plus haute/lente). */
    public static void wavesRolling(DrawContext ctx, int x, int w, int baseY, int bottom,
                                    long timeMs, int... layers) {
        for (int l = 0; l < layers.length; l++) {
            double freq = 0.018 + l * 0.011;                // plus proche = plus serré
            double speed = 0.0009 + l * 0.0006;
            double amp = 6.0 - l * 1.4;
            int lift = (layers.length - 1 - l) * 6;         // couches arrière plus hautes
            for (int cx = 0; cx < w; cx += 2) {
                double s = Math.sin((x + cx) * freq + timeMs * speed + l * 1.7);
                double s2 = Math.sin((x + cx) * freq * 2.3 + timeMs * speed * 1.4);
                int wy = baseY - lift + (int) (s * amp + s2 * amp * 0.35);
                ctx.fill(x + cx, wy, x + cx + 2, bottom, layers[l]);
            }
        }
    }

    /** ÉCUME : petits ronds SDF posés sur les crêtes de la couche ARRIÈRE
     *  d'une houle (lift = (nbCouches-1)*6, cf. wavesRolling). */
    public static void wavesFoam(DrawContext ctx, int x, int w, int baseY, int lift,
                                 long timeMs, int color) {
        for (int cx = 14; cx < w - 8; cx += 34) {
            double s = Math.sin((x + cx) * 0.018 + timeMs * 0.0009);
            if (s < 0.55) continue;                          // écume seulement sur les crêtes
            float wy = (float) (baseY - lift + s * 6.0);
            float r = 2f + (cx % 3);
            HarborShaders.rrect(ctx, x + cx - r, wy - 9 - r, r * 2, r * 2, r, color);
        }
    }

    /** LIGNE : simple trait sinueux de 2px (footer discret, séparateurs). */
    public static void waveLine(DrawContext ctx, int x, int w, int midY, long timeMs, int color) {
        int prev = midY;
        for (int cx = 0; cx < w; cx += 2) {
            int wy = midY + (int) (Math.sin((x + cx) * 0.05 + timeMs * 0.0014) * 3);
            ctx.fill(x + cx, Math.min(wy, prev), x + cx + 2, Math.max(wy, prev) + 2, color);
            prev = wy;
        }
    }
}
