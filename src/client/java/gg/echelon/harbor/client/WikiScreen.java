package gg.echelon.harbor.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.List;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * WIKI / GUIDE in-game — dossier plein écran DA Harbor (patron
 * {@link ResearchScreen}/{@link HubScreen}). Accompagne le joueur du premier
 * radeau jusqu'au Grand Départ.
 * <p>À GAUCHE : la liste des catégories (rangées cliquables). À DROITE : la
 * page de la catégorie active, défilable. Le contenu est 100 % statique et
 * traduit ({@code harbor.wiki.*.body}) : chaque ligne du corps est balisée —
 * {@code "# "} = sous-titre, {@code "> "} = astuce, sinon paragraphe — puis
 * mise à la ligne automatiquement à la largeur de la colonne.</p>
 */
public class WikiScreen extends Screen {

    private static final int W = 588, H = 366;

    /** une catégorie : accent + clés i18n (nom d'onglet + corps de page). */
    private record Category(int accent, String key) {}

    private static final Category[] CATS = {
            new Category(CYAN,   "start"),
            new Category(TEAL,   "loop"),
            new Category(ORANGE, "explore"),
            new Category(LILAC,  "progress"),
            new Category(YELLOW, "commands"),
    };

    private int selected;
    private long openedAt;
    private boolean captured;

    // défilement de la colonne de droite (px), lissé
    private float scroll, scrollTarget;
    private int contentH, viewH;

    // zones cliquables des catégories {x,y,w,h}
    private final List<int[]> catZones = new ArrayList<>();

    public WikiScreen(int category) {
        super(Text.translatable("harbor.ui.wiki.title"));
        this.selected = MathHelper.clamp(category, 0, CATS.length - 1);
    }

    public void open(int category) {
        this.selected = MathHelper.clamp(category, 0, CATS.length - 1);
        this.scroll = this.scrollTarget = 0;
    }

    private int px() { return width / 2 - W / 2; }
    private int py() { return height / 2 - H / 2; }

    @Override
    protected void init() {
        openedAt = Util.getMeasuringTimeMs();
        if (!captured) {
            FrostedBackground.capture();
            captured = true;
            sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f);
        }
    }

    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) { /* peint dans render() */ }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 260f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);
        int x = px(), y = py() + (int) ((1 - open) * 26);

        HarborUi.folder(ctx, textRenderer, x, y, W, H,
                new String[]{tr("harbor.ui.wiki.tab")}, 0, mouseX, mouseY, CYAN, CYAN_DARK);
        int bodyY = y + 18;

        // titre (fonte Glofin large) + sous-titre — le contenu démarre bien
        // en dessous (bug connu : le display déborde sur bodyY+6..~bodyY+28)
        HarborLayout.title(ctx, textRenderer, x + HarborLayout.PAD, bodyY + 6,
                tr("harbor.ui.wiki.headline"), W - 120, CREAM);
        ctx.drawText(textRenderer, t(tr("harbor.ui.wiki.desc")),
                x + HarborLayout.PAD, bodyY + 30, CYAN_PALE, false);

        int top = bodyY + 50;
        int colX = x + HarborLayout.PAD;
        int colW = 152;
        renderCategories(ctx, colX, top, colW, mouseX, mouseY, now);

        int paneX = colX + colW + 14;
        int paneW = x + W - HarborLayout.PAD - paneX;
        int paneBottom = y + H - 30;
        renderPage(ctx, paneX, top, paneW, paneBottom, mouseX, mouseY);

        // pied : rappel commandes
        ctx.drawText(textRenderer, t(tr("harbor.ui.wiki.footer")),
                colX, y + H - 22, 0x99AAB8BE, false);

        super.render(ctx, mouseX, mouseY, delta);
    }

    // ══ colonne gauche : catégories ═════════════════════════════════════════
    private void renderCategories(DrawContext ctx, int x, int top, int w, int mouseX, int mouseY, long now) {
        catZones.clear();
        int rowH = 30, gap = 6;
        for (int i = 0; i < CATS.length; i++) {
            int ry = top + i * (rowH + gap);
            boolean sel = i == selected;
            boolean hover = HarborLayout.hit(mouseX, mouseY, x, ry, w, rowH);
            HarborLayout.rowBg(ctx, x, ry, w, rowH, sel, hover);
            // barre d'accent à gauche
            HarborShaders.rrect(ctx, x + 5, ry + 5, 3, rowH - 10, 2, CATS[i].accent());
            ctx.drawText(textRenderer, t(tr("harbor.wiki." + CATS[i].key() + ".tab")),
                    x + 14, ry + (rowH - 9) / 2 + 1,
                    sel ? 0xFFFFFFFF : hover ? 0xFFE8F5EC : 0xCCAAB8BE, false);
            catZones.add(new int[]{x, ry, w, rowH});
        }
    }

    // ══ colonne droite : page défilable ═════════════════════════════════════
    private void renderPage(DrawContext ctx, int x, int top, int w, int bottom, int mouseX, int mouseY) {
        viewH = bottom - top;
        // fond de panneau
        HarborShaders.rrect(ctx, x - 8, top - 4, w + 16, viewH + 8, 8, 0x330F2168);

        // défilement lissé + clamp
        int maxScroll = Math.max(0, contentH - viewH);
        scrollTarget = MathHelper.clamp(scrollTarget, 0, maxScroll);
        scroll += (scrollTarget - scroll) * 0.35f;
        if (Math.abs(scrollTarget - scroll) < 0.5f) scroll = scrollTarget;

        ctx.enableScissor(x - 6, top, x + w + 6, bottom);
        int cy = top - (int) scroll;
        int accent = CATS[selected].accent();
        String body = tr("harbor.wiki." + CATS[selected].key() + ".body");
        cy = drawBody(ctx, x, cy, w, accent, body, top - 40, bottom + 40);
        ctx.disableScissor();

        contentH = (cy + (int) scroll) - top;   // hauteur réelle (indépendante du scroll)

        // barre de défilement
        HarborLayout.scrollbar(ctx, x + w + 4, top, viewH, contentH, viewH, (int) scroll);
    }

    /**
     * Dessine le corps balisé, avec mise à la ligne. Renvoie l'ordonnée finale.
     * Les lignes hors de la fenêtre [clipTop, clipBottom] ne sont pas dessinées
     * mais avancent quand même le curseur (mesure de hauteur constante).
     */
    private int drawBody(DrawContext ctx, int x, int cy, int w, int accent,
                         String body, int clipTop, int clipBottom) {
        for (String raw : body.split("\n")) {
            String line = raw.strip();
            if (line.isEmpty()) { cy += 6; continue; }

            if (line.startsWith("# ")) {                       // sous-titre
                cy += 4;
                String s = line.substring(2);
                if (cy >= clipTop && cy <= clipBottom) {
                    HarborShaders.rrect(ctx, x, cy + 9, textRenderer.getWidth(t(s)) + 8, 3, 1.5f,
                            (accent & 0x88FFFFFF));
                    ctx.drawText(textRenderer, t(s), x, cy, 0xFFFFFFFF, false);
                }
                cy += 15;
            } else if (line.startsWith("> ")) {                // astuce
                String s = "◆ " + line.substring(2);
                cy = wrap(ctx, s, x + 4, cy, w - 8, 0xFF8FE8D8, clipTop, clipBottom);
                cy += 2;
            } else {                                           // paragraphe
                cy = wrap(ctx, line, x, cy, w, 0xFFDCE6EF, clipTop, clipBottom);
                cy += 2;
            }
        }
        return cy + 4;
    }

    /** mise à la ligne d'un paragraphe ; renvoie l'ordonnée après la dernière ligne. */
    private int wrap(DrawContext ctx, String text, int x, int cy, int w, int color,
                     int clipTop, int clipBottom) {
        StringBuilder cur = new StringBuilder();
        for (String word : text.split(" ")) {
            String test = cur.length() == 0 ? word : cur + " " + word;
            if (textRenderer.getWidth(t(test)) > w && cur.length() > 0) {
                if (cy >= clipTop && cy <= clipBottom)
                    ctx.drawText(textRenderer, t(cur.toString()), x, cy, color, false);
                cy += 11;
                cur = new StringBuilder(word);
            } else {
                cur = new StringBuilder(test);
            }
        }
        if (cur.length() > 0) {
            if (cy >= clipTop && cy <= clipBottom)
                ctx.drawText(textRenderer, t(cur.toString()), x, cy, color, false);
            cy += 11;
        }
        return cy;
    }

    // ══ interactions ═════════════════════════════════════════════════════════
    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        for (int i = 0; i < catZones.size(); i++) {
            int[] z = catZones.get(i);
            if (HarborLayout.hit(mx, my, z[0], z[1], z[2], z[3])) {
                if (i != selected) {
                    selected = i;
                    scroll = scrollTarget = 0;
                    sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.1f);
                }
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double hx, double vy) {
        scrollTarget = MathHelper.clamp(scrollTarget - (float) vy * 24f, 0,
                Math.max(0, contentH - viewH));
        return true;
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
