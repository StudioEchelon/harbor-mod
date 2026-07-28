package gg.echelon.harbor.client;

import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.slot.Slot;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

/**
 * HABILLAGE DE L'INVENTAIRE SURVIE — géométrie + dessin, séparés du mixin pour
 * que {@code InventoryScreenMixin} ne porte que l'accroche vanilla.
 *
 * <h2>Mesures de {@code inventaire_survie.png} (2950 × 2524)</h2>
 * Tout est MESURÉ au pixel sur l'asset (scan alpha + transitions de couleur),
 * jamais estimé :
 * <ul>
 *   <li><b>cadre</b> — bordure brune {@code #4A2E1B} : X 521→2388, Y 424→2523
 *       (le bas est ras-bord de l'image). Soit 1868 × 2100.</li>
 *   <li><b>biseau clair</b> {@code #FFD492} : 20 px à l'intérieur du brun.</li>
 *   <li><b>aplat doré</b> {@code #FEB545} : X 576→2330, Y 479→2465.</li>
 *   <li><b>zone brune (aperçu 3D)</b> {@code #C1782E→#B07436} : X 641→1210,
 *       Y 629→1434. Portrait 570 × 806.</li>
 *   <li><b>mot-symbole « INVENTAIRE »</b> : encre réelle X 1141→1825,
 *       Y 220→~630 — il DÉBORDE de 204 px au-dessus du cadre et redescend
 *       ~150 px dedans.</li>
 * </ul>
 *
 * <h2>Échelle</h2>
 * Le panneau ({@code backgroundWidth/Height} de {@code HandledScreen}) est le
 * CADRE, pas l'image : 200 × 225 px d'UI, soit exactement 1868 × 2100 × s avec
 * s = 200/1868. Le PNG entier est blitté à (x−56, y−45) en 316 × 270 : le
 * mot-symbole tombe alors tout seul au bon endroit, en débordant de 21 px
 * au-dessus du panneau. Aucun étirement : un seul facteur pour les deux axes.
 */
public final class SurvivalInventorySkin {

    private SurvivalInventorySkin() {}

    public static final Identifier TEX =
            Identifier.of("harbor", "textures/gui/inventaire_survie.png");

    /** dimensions natives du PNG (MESURÉES, ne pas ré-estimer). */
    public static final int IMG_W = 2950, IMG_H = 2524;

    /** le panneau = le CADRE de l'asset, à l'échelle s = 200/1868. */
    public static final int PANEL_W = 200, PANEL_H = 225;
    /** blit du PNG entier, en coordonnées panneau (le cadre retombe sur 0,0). */
    public static final int TEX_OX = -56, TEX_OY = -45, TEX_DW = 316, TEX_DH = 270;

    /** re-blit du mot-symbole : colonne SOURCE X 1100→1870, Y 0→645 (marges incluses). */
    public static final int WM_U = 1100, WM_V = 0, WM_SW = 770, WM_SH = 645;
    public static final int WM_X = 62, WM_Y = -45, WM_W = 82, WM_H = 69;

    // ══ GÉOMÉTRIE, EN COORDONNÉES PANNEAU (0,0 = coin haut-gauche du cadre) ══

    /** aplat doré utile : rien ne doit sortir de là. */
    public static final int FIELD_X0 = 6, FIELD_Y0 = 6, FIELD_X1 = 194, FIELD_Y1 = 219;

    /** zone brune de l'asset = aperçu 3D du joueur. */
    public static final int PREV_X0 = 13, PREV_Y0 = 22, PREV_X1 = 74, PREV_Y1 = 108;

    /** colonne de droite (à droite de l'aperçu). */
    public static final int UR_X0 = 78, UR_X1 = 194;

    /** CASES (18×18) — coin haut-gauche de la case ; le slot vanilla vaut case+1. */
    public static final int ARMOR_BX = 88, ARMOR_BY = 26, PITCH = 18;
    public static final int OFF_BX = 166, OFF_BY = 26;
    public static final int ACC_BY = 48;
    public static final int[] ACC_BX = {87, 107, 127, 147, 167};
    public static final int[] CRAFT_BX = {103, 121};
    public static final int[] CRAFT_BY = {74, 92};
    public static final int RESULT_BX = 155, RESULT_BY = 83;
    public static final int ARROW_X = 141, ARROW_Y = 89;

    /** bouton livre de recettes vanilla, replacé (20 × 18). */
    public static final int RB_X = 78, RB_Y = 74;
    /** bouton de repli du craft. */
    public static final int TOG_X = 80, TOG_Y = 96, TOG_W = 16, TOG_H = 16;

    /** sac 3×9 puis barre d'action. */
    public static final int GRID_BX = 19, GRID_BY = 120, HOT_BY = 180;

    /** bandeau d'état, sous la barre d'action. */
    public static final int STRIP_Y = 202, STRIP_H = 14;

    /** case hors écran quand le craft est replié (ni dessin, ni survol, ni clic). */
    public static final int HIDDEN = -30000;

    // ══ ENCRES (tirées de l'asset) ═══════════════════════════════════════
    /** brun de la bordure — 8,4:1 sur l'aplat doré. */
    public static final int INK = 0xFF4A2E1B;
    public static final int INK_SOFT = 0xB04A2E1B;
    public static final int INK_FAINT = 0x604A2E1B;
    public static final int GOLD_LIGHT = 0xFFFFD492;
    public static final int PLATE = 0xE0693F22;
    public static final int RED = 0xFFD64538, BLUE = 0xFF3D9BE8, STEEL = 0xFFB9C4CC;

    /** APLAT DE CASE — brun de l'asset à 30 % sur l'or : #FEB545 → ≈ #C38935.
     *  Une seule valeur pour TOUTES les familles (armure, main secondaire,
     *  accessoires, craft, sac, barre d'action) : l'habillage est identique
     *  partout, seules la teinte du liseré d'accent et le contenu changent. */
    public static final int CASE = 0x4D3A2410;
    /** liseré d'accent des accessoires — une seule couleur, aucun relief. */
    public static final int CASE_ACCENT = 0x66C77E1F;
    /** survol : voile clair, même valeur que LotoScreen. */
    public static final int HOVER = 0x2EFFFFFF;

    // ══ LIBELLÉS (préalloués : zéro allocation par frame) ═════════════════
    public static final Text[] ACC_LABELS = {
            HarborUi.t("Amulette"), HarborUi.t("Gants"), HarborUi.t("Anneau"),
            HarborUi.t("Ceinture"), HarborUi.t("Cape")
    };
    private static final Text[] ACC_TAGS = {
            HarborUi.t("Am"), HarborUi.t("Ga"), HarborUi.t("An"), HarborUi.t("Ce"), HarborUi.t("Ca")
    };
    /** Les rangées du haut ne portent PAS de titre : la bande y 6→23 est mangée
     *  par la descente du mot-symbole (x 66→140) et les rangées s'enchaînent
     *  tous les 22 px. Le sens passe par les pictos vides (Am/Ga/…) et les
     *  infobulles ; un libellé y aurait été recouvert ou aurait mordu la case. */
    private static final Text T_BAG = HarborUi.t("SAC");
    private static final Text T_THIRST = HarborUi.t("Soif");
    public static final Text T_TOG_HIDE = HarborUi.t("Masquer le craft 2×2");
    public static final Text T_TOG_SHOW = HarborUi.t("Afficher le craft 2×2");
    public static final Text T_TOG_LOCK = HarborUi.t("Videz la grille pour la replier");
    public static final Text T_ACC_HINT = HarborUi.t("Clic → /accessoires");

    // ══ HIT-TESTS (coordonnées ÉCRAN) ════════════════════════════════════

    public static boolean hit(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    /** index de l'emplacement d'accessoire sous la souris, −1 sinon. */
    public static int accessoryAt(int px, int py, double mx, double my) {
        for (int i = 0; i < ACC_BX.length; i++)
            if (hit(mx, my, px + ACC_BX[i], py + ACC_BY, 18, 18)) return i;
        return -1;
    }

    public static boolean overToggle(int px, int py, double mx, double my) {
        return hit(mx, my, px + TOG_X, py + TOG_Y, TOG_W, TOG_H);
    }

    // ══ LA CASE ══════════════════════════════════════════════════════════

    /**
     * CASE PLATE — un seul aplat, zéro relief.
     *
     * <p>Alignée sur {@code KitsScreen} (grille de contenu :
     * {@code rrect(cx, cy, cell, cell, 3, 0x4400121E)}) et {@code LotoScreen}
     * (cases de ticket : {@code rrect(…, 2, PAPER_LINE)}) — les deux écrans
     * validés : <b>un</b> rectangle arrondi translucide plus sombre que le
     * fond, rien d'autre. Pas de biseau, pas de dégradé, pas de double liseré.
     *
     * <p>La case fait 17 px dans un pas de 18 : le pixel restant fait une
     * GOUTTIÈRE dorée entre cases voisines. Sans elle, le sac 3×9 (cases
     * jointives) se lirait comme un seul bloc sombre — c'est cette gouttière
     * qui sépare, pas un relief.</p>
     */
    public static void flatCase(DrawContext ctx, int bx, int by) {
        HarborShaders.rrect(ctx, bx + 0.5f, by + 0.5f, 17, 17, 3, CASE);
    }

    // ══ DESSIN ═══════════════════════════════════════════════════════════

    /**
     * Passe FORMES + TEXTURE, en coordonnées écran, avant les slots vanilla.
     * L'appelant a déjà annulé le fond vanilla.
     */
    public static void background(DrawContext ctx, int px, int py,
                                  int mouseX, int mouseY, boolean craftShown, boolean craftLocked,
                                  java.util.List<Slot> slots) {
        // ── 1. l'asset, d'un seul bloc, échelle unique (aucun étirement) ──
        ctx.drawTexture(TEX, px + TEX_OX, py + TEX_OY, TEX_DW, TEX_DH,
                0, 0, IMG_W, IMG_H, IMG_W, IMG_H);
        ctx.draw();

        // ── 2. aperçu 3D du joueur dans la zone brune de l'asset ──
        var player = net.minecraft.client.MinecraftClient.getInstance().player;
        if (player != null) {
            net.minecraft.client.gui.screen.ingame.InventoryScreen.drawEntity(ctx,
                    px + PREV_X0 + 3, py + PREV_Y0 + 3, px + PREV_X1 - 3, py + PREV_Y1 - 3,
                    34, 0.0625f, mouseX, mouseY, player);
            ctx.draw();
        }

        // ── 3. cases des slots vanilla, LUES sur les slots eux-mêmes ──
        //    (l'asset est un aplat doré : sans ça, aucune case ne se voit)
        for (Slot s : slots) {
            if (s.x < -1000) continue;                 // craft replié : hors écran
            flatCase(ctx, px + s.x - 1, py + s.y - 1);
        }

        // ── 4. cases des accessoires (voie « case dessinée », cf. mixin) ──
        //    MÊME aplat que les slots vanilla ; la famille se signale par un
        //    liseré d'accent d'UNE seule couleur, jamais par du relief.
        int hovAcc = accessoryAt(px, py, mouseX, mouseY);
        for (int i = 0; i < ACC_BX.length; i++) {
            int bx = px + ACC_BX[i], by = py + ACC_BY;
            flatCase(ctx, bx, by);
            HarborShaders.outline(ctx, bx + 0.5f, by + 0.5f, 17, 17, 3, 1f, CASE_ACCENT);
            if (i == hovAcc) HarborShaders.rrect(ctx, bx + 0.5f, by + 0.5f, 17, 17, 3, HOVER);
        }

        // ── 5. bloc de craft : la flèche, ou la plaque d'état si replié ──
        if (craftShown) {
            arrow(ctx, px + ARROW_X, py + ARROW_Y);
        } else {
            statePlate(ctx, px, py);
        }

        // ── 6. bouton de repli ──
        boolean hov = overToggle(px, py, mouseX, mouseY);
        int bx = px + TOG_X, by = py + TOG_Y;
        HarborShaders.rrect(ctx, bx, by, TOG_W, TOG_H, 4,
                hov ? 0xFF6B4526 : PLATE, 0, 0, 0.06f);
        HarborShaders.outline(ctx, bx, by, TOG_W, TOG_H, 4, 1.1f,
                craftLocked ? 0x80D64538 : hov ? 0xFFFFD492 : 0x70FFD492);
        // pictogramme vectoriel : la grille 2×2 (aucune dépendance à la police)
        int ink = craftShown ? GOLD_LIGHT : 0x70FFD492;
        for (int c = 0; c < 2; c++)
            for (int r = 0; r < 2; r++)
                ctx.fill(bx + 4 + c * 5, by + 4 + r * 5, bx + 8 + c * 5, by + 8 + r * 5, ink);
        if (!craftShown)   // barré = replié
            for (int k = 0; k < 10; k++)
                ctx.fill(bx + 3 + k, by + 12 - k, bx + 4 + k, by + 13 - k, GOLD_LIGHT);

        // ── 7. filet de séparation haut / sac (à gauche du libellé « SAC ») ──
        ctx.fill(px + 40, py + 114, px + 188, py + 115, INK_FAINT);

        // ── 8. bandeau du bas : la soif Harbor occupe la marge résiduelle ──
        int gx = px + FIELD_X0 + 30, gw = FIELD_X1 - FIELD_X0 - 38;
        gauge(ctx, gx, py + STRIP_Y + 4, gw, HarborClient.clientThirst / 20f, BLUE);
        ctx.draw();
    }

    /** flèche de craft, en pixels pleins (pas de glyphe : aucune police en jeu). */
    private static void arrow(DrawContext ctx, int ax, int ay) {
        ctx.fill(ax, ay, ax + 8, ay + 2, INK_SOFT);
        for (int i = 0; i < 4; i++)
            ctx.fill(ax + 7 + i, ay - 3 + i, ax + 8 + i, ay + 5 - i, INK_SOFT);
    }

    /**
     * Ce qui occupe la place du craft quand il est replié : trois jauges
     * (vie / armure / soif). Pas un trou, et pas décoratif : de l'information.
     */
    private static void statePlate(DrawContext ctx, int px, int py) {
        int x = px + CRAFT_BX[0] - 3, y = py + CRAFT_BY[0] - 2;
        int w = (RESULT_BX + 18) - (CRAFT_BX[0] - 3), h = 40;
        HarborShaders.rrect(ctx, x, y, w, h, 5, 0x30000000, 0, 0, 0f);
        HarborShaders.rrect(ctx, x, y, w, h, 5, PLATE, 0, 0, 0.06f);
        HarborShaders.outline(ctx, x, y, w, h, 5, 1.1f, 0x70FFD492);

        var player = net.minecraft.client.MinecraftClient.getInstance().player;
        if (player == null) return;
        float hp = player.getMaxHealth() <= 0 ? 0 : player.getHealth() / player.getMaxHealth();
        float ar = Math.min(1f, player.getArmor() / 20f);
        float th = Math.min(1f, HarborClient.clientThirst / 20f);
        gauge(ctx, x + 6, y + 7, w - 12, hp, RED);
        gauge(ctx, x + 6, y + 18, w - 12, ar, STEEL);
        gauge(ctx, x + 6, y + 29, w - 12, th, BLUE);
    }

    private static void gauge(DrawContext ctx, int x, int y, int w, float ratio, int color) {
        ctx.fill(x, y, x + w, y + 5, 0x60241305);
        int fill = (int) (w * Math.max(0f, Math.min(1f, ratio)));
        if (fill > 0) ctx.fill(x, y, x + fill, y + 5, color);
        ctx.fill(x, y, x + w, y + 1, 0x30FFFFFF);
    }

    /**
     * Passe ITEMS des cases d'accessoires — en coordonnées ÉCRAN, après les
     * formes. Séparée pour respecter l'ordre formes → {@code draw()} → items.
     */
    public static void accessoryItems(DrawContext ctx, TextRenderer tr, int px, int py) {
        for (int i = 0; i < ACC_BX.length; i++) {
            ItemStack st = AccessoriesClientState.equipped(i);
            if (!st.isEmpty()) ctx.drawItem(st, px + ACC_BX[i] + 1, py + ACC_BY + 1);
        }
        ctx.draw();
        for (int i = 0; i < ACC_BX.length; i++) {
            if (!AccessoriesClientState.equipped(i).isEmpty()) continue;
            Text tag = ACC_TAGS[i];
            int tw = tr.getWidth(tag);
            ctx.drawText(tr, tag, px + ACC_BX[i] + (18 - tw) / 2, py + ACC_BY + 6, INK_FAINT, false);
        }
    }

    /**
     * Passe TEXTE, en coordonnées PANNEAU (le repère est déjà translaté par
     * {@code drawForeground}).
     */
    public static void labels(DrawContext ctx, TextRenderer tr) {
        ctx.drawText(tr, T_BAG, GRID_BX, GRID_BY - 9, INK_SOFT, false);
        ctx.drawText(tr, T_THIRST, FIELD_X0 + 8, STRIP_Y + 3, INK_SOFT, false);
    }

    /** re-blit du mot-symbole, EN DERNIER — coordonnées PANNEAU. */
    public static void wordmark(DrawContext ctx) {
        ctx.drawTexture(TEX, WM_X, WM_Y, WM_W, WM_H, WM_U, WM_V, WM_SW, WM_SH, IMG_W, IMG_H);
        ctx.draw();
    }
}
