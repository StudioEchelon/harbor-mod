package gg.echelon.harbor.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;

import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;

import static gg.echelon.harbor.client.HarborUi.t;

/**
 * SÉLECTEUR D'EMOJI DU CHAT — panneau flottant au-dessus de la barre de chat :
 * onglets de familles, grille cliquable, et insertion au curseur.
 *
 * <p>Le catalogue ({@code assets/harbor/emoji_catalog.json}) est GÉNÉRÉ à
 * partir des PNG réellement présents : un emoji listé ici est forcément
 * affichable par la police du mod — jamais de carré dans le sélecteur.</p>
 *
 * <p>Dessiné et cliqué par {@code ChatScreenMixin} (pas un {@code Screen} :
 * il vit PAR-DESSUS le chat, sans lui voler le focus de saisie).</p>
 */
public final class EmojiPicker {

    // ── encres (palette des écrans plein écran) ──────────────────────────
    private static final int BODY  = 0xF00D1B18;
    private static final int EDGE  = 0xFF3E7A68;
    private static final int TAB   = 0xE614302A;
    private static final int TAB_ON = 0xFF1E4038;
    private static final int INK   = 0xFFCFF5E4;
    private static final int SOFT  = 0x99CFF5E4;
    private static final int HOT   = 0x405AE68C;

    private static final int CELL = 14;     // pas de la grille
    private static final int COLS = 18;
    private static final int ROWS = 9;      // hauteur visible (le reste défile)
    /** hauteur d'un rang d'onglets — ils s'enroulent sur PLUSIEURS rangs :
     *  à 9 familles, une seule ligne en cachait six. */
    private static final int TAB_H = 12, TAB_GAP = 3;

    private record Family(String name, List<String> emojis) {}

    private static List<Family> families;
    private static int tab;
    private static int scroll;
    private static boolean open;

    private EmojiPicker() {}

    /** charge le catalogue une fois (silencieux si absent : pas de panneau). */
    private static void load() {
        if (families != null) return;
        families = new ArrayList<>();
        try {
            var res = MinecraftClient.getInstance().getResourceManager()
                    .getResource(Identifier.of("harbor", "emoji_catalog.json")).orElse(null);
            if (res == null) return;
            try (var in = new InputStreamReader(res.getInputStream(), java.nio.charset.StandardCharsets.UTF_8)) {
                JsonArray arr = JsonParser.parseReader(in).getAsJsonArray();
                for (var el : arr) {
                    var o = el.getAsJsonObject();
                    List<String> list = new ArrayList<>();
                    for (var e : o.getAsJsonArray("emojis")) list.add(e.getAsString());
                    families.add(new Family(o.get("name").getAsString(), list));
                }
            }
        } catch (Exception e) {
            gg.echelon.harbor.Harbor.LOGGER.warn("Harbor — catalogue d'emoji illisible : {}", e.toString());
        }
    }

    public static boolean isOpen() { return open; }

    public static void toggle() {
        load();
        open = !open && !families.isEmpty();
        scroll = 0;
    }

    public static void close() { open = false; }

    // ── géométrie : le panneau se pose AU-DESSUS de la barre de chat ─────
    private static int panelW() { return COLS * CELL + 12; }
    private static int panelH() { return ROWS * CELL + 14 + tabRows() * (TAB_H + TAB_GAP); }

    /** nombre de rangs d'onglets pour la largeur courante (mesure fixe : les
     *  noms de familles sont connus, on approxime à 7 px/caractère + marge). */
    private static int tabRows() {
        if (families == null || families.isEmpty()) return 1;
        int x = 0, rows = 1, max = panelW() - 10;
        for (Family f : families) {
            int w = f.name().length() * 6 + 10;
            if (x + w > max) { rows++; x = 0; }
            x += w + TAB_GAP;
        }
        return rows;
    }

    /** y de la grille : sous tous les rangs d'onglets. */
    private static int gridY(int screenH) {
        return panelY(screenH) + 4 + tabRows() * (TAB_H + TAB_GAP) + 2;
    }
    /** ancré à DROITE : le chat (messages + saisie) occupe la colonne gauche,
     *  le sélecteur ne doit jamais le recouvrir — on lit sa conversation
     *  pendant qu'on choisit. */
    private static int panelX(int screenW) { return Math.max(4, screenW - panelW() - 6); }
    private static int panelY(int screenH) { return screenH - 40 - panelH(); }

    /** nombre de lignes de la famille courante (pour borner le défilement). */
    private static int rowsOf(int i) {
        return (families.get(i).emojis().size() + COLS - 1) / COLS;
    }

    public static void render(DrawContext ctx, TextRenderer tr, int screenW, int screenH,
                              int mouseX, int mouseY) {
        if (!open) return;
        load();
        if (families.isEmpty()) return;

        int px = panelX(screenW), py = panelY(screenH), pw = panelW(), ph = panelH();
        HarborShaders.rrect(ctx, px + 2, py + 3, pw, ph, 8f, 0x8C05100D);
        HarborShaders.rrect(ctx, px, py, pw, ph, 8f, BODY);
        HarborShaders.outline(ctx, px, py, pw, ph, 8f, 1.6f, EDGE);

        // ── onglets de familles : ENROULÉS, toutes les familles visibles ──
        int tx = px + 5, ty = py + 4;
        for (int i = 0; i < families.size(); i++) {
            int w = tr.getWidth(t(families.get(i).name())) + 8;
            if (tx + w > px + pw - 5) { tx = px + 5; ty += TAB_H + TAB_GAP; }
            HarborShaders.rrect(ctx, tx, ty, w, TAB_H, 5f, i == tab ? TAB_ON : TAB);
            tx += w + TAB_GAP;
        }
        ctx.draw();
        tx = px + 5; ty = py + 4;
        for (int i = 0; i < families.size(); i++) {
            String n = families.get(i).name();
            int w = tr.getWidth(t(n)) + 8;
            if (tx + w > px + pw - 5) { tx = px + 5; ty += TAB_H + TAB_GAP; }
            ctx.drawText(tr, t(n), tx + 4, ty + 2, i == tab ? INK : SOFT, false);
            tx += w + TAB_GAP;
        }

        // ── grille ──
        List<String> list = families.get(tab).emojis();
        int gx = px + 6, gy = gridY(screenH);
        int maxScroll = Math.max(0, rowsOf(tab) - ROWS);
        scroll = MathHelper.clamp(scroll, 0, maxScroll);

        for (int r = 0; r < ROWS; r++) {
            for (int c = 0; c < COLS; c++) {
                int idx = (r + scroll) * COLS + c;
                if (idx >= list.size()) break;
                int ex = gx + c * CELL, ey = gy + r * CELL;
                if (mouseX >= ex && mouseX < ex + CELL && mouseY >= ey && mouseY < ey + CELL) {
                    HarborShaders.rrect(ctx, ex, ey, CELL, CELL, 3f, HOT);
                }
            }
        }
        ctx.draw();
        for (int r = 0; r < ROWS; r++) {
            for (int c = 0; c < COLS; c++) {
                int idx = (r + scroll) * COLS + c;
                if (idx >= list.size()) break;
                ctx.drawText(tr, t(list.get(idx)), gx + c * CELL + 2, gy + r * CELL + 3, INK, false);
            }
        }

        // indicateur de défilement
        if (maxScroll > 0) {
            int sh = ROWS * CELL;
            float frac = ROWS / (float) rowsOf(tab);
            float thumb = Math.max(10, sh * frac);
            float pos = scroll / (float) maxScroll;
            HarborShaders.rrect(ctx, px + pw - 5, gy, 2, sh, 1f, 0x33FFFFFF);
            HarborShaders.rrect(ctx, px + pw - 5, gy + (sh - thumb) * pos, 2, thumb, 1f, 0x995AE68C);
            ctx.draw();
        }
    }

    /**
     * Clic dans le panneau. Rend l'emoji choisi (à insérer dans le chat),
     * {@code ""} si le clic a été consommé sans choix (onglet), {@code null}
     * si le clic est hors panneau — l'appelant le laisse alors passer.
     */
    public static String click(double mx, double my, int screenW, int screenH, TextRenderer tr) {
        if (!open || families == null || families.isEmpty()) return null;
        int px = panelX(screenW), py = panelY(screenH), pw = panelW(), ph = panelH();
        if (mx < px || mx > px + pw || my < py || my > py + ph) return null;

        // onglets (enroulés)
        int tx = px + 5, ty = py + 4;
        for (int i = 0; i < families.size(); i++) {
            int w = tr.getWidth(t(families.get(i).name())) + 8;
            if (tx + w > px + pw - 5) { tx = px + 5; ty += TAB_H + TAB_GAP; }
            if (mx >= tx && mx <= tx + w && my >= ty && my <= ty + TAB_H) {
                tab = i; scroll = 0; return "";
            }
            tx += w + TAB_GAP;
        }
        // grille
        List<String> list = families.get(tab).emojis();
        int gx = px + 6, gy = gridY(screenH);
        int c = (int) ((mx - gx) / CELL), r = (int) ((my - gy) / CELL);
        if (c >= 0 && c < COLS && r >= 0 && r < ROWS) {
            int idx = (r + scroll) * COLS + c;
            if (idx < list.size()) return list.get(idx);
        }
        return "";
    }

    /** molette : défile la famille courante. Vrai si le panneau l'a consommée. */
    public static boolean scroll(double mx, double my, double amount, int screenW, int screenH) {
        if (!open || families == null || families.isEmpty()) return false;
        int px = panelX(screenW), py = panelY(screenH), pw = panelW(), ph = panelH();
        if (mx < px || mx > px + pw || my < py || my > py + ph) return false;
        scroll = MathHelper.clamp(scroll - (int) Math.signum(amount),
                0, Math.max(0, rowsOf(tab) - ROWS));
        return true;
    }
}
