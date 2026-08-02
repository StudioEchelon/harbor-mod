package gg.echelon.harbor.client;

import com.mojang.blaze3d.systems.RenderSystem;
import gg.echelon.harbor.game.MobBestiary;
import gg.echelon.harbor.network.MobDexDataPayload;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.item.ItemStack;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.List;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * BESTIAIRE DES CRÉATURES — le « Pokédex » d'Harbor, cadre métal
 * {@link MachineSkin} (pas d'asset dédié « bestiaire » dans
 * {@code HarborAsset/} : cadre générique des machines/CoinZ, plus le timbre).
 *
 * <p>Grille de vignettes à gauche (une par espèce), fiche détaillée à droite.
 * Une espèce jamais rencontrée s'affiche en <b>SILHOUETTE NOIRE</b> (l'icône est
 * dessinée avec le modulateur de couleur à zéro : c'est la vraie forme de
 * l'objet, pas un carré) sous un « ??? ». Chaque palier de connaissance
 * dévoile une ligne de plus ; le dernier accorde un bonus permanent.
 *
 * <p>Onglets = catégories du catalogue + un onglet « TOUT ». Tri implicite :
 * l'ordre de déclaration de {@link MobBestiary} (faune → requins →
 * morts-vivants → boss), donc ajouter une espèce la place toute seule.
 *
 * <p>PERF : aucune allocation par frame — les {@link Text}, les
 * {@link ItemStack} et le retour à la ligne de la fiche sont mis en cache et
 * ne sont refaits qu'au changement de sélection.
 */
public class MobDexScreen extends Screen {

    private static final int W = 588, H = 356;
    private static final int GRID_W = 340, COLS = 5, CELL = 64, CELL_H = 66, CELL_GAP = 4;

    private static final int TXT = MachineSkin.CREAM;
    private static final int TXT2 = MachineSkin.CREAM_DIM;
    private static final int TXT3 = MachineSkin.CREAM_FAINT;

    private MobDexDataPayload data;

    private final String[] tabs;
    private int tab;                       // 0 = TOUT, sinon 1 + ordinal(Cat)
    private int selected = -1;

    // caches (jamais reconstruits par frame)
    private final ItemStack[] icons;
    private final Text[] names;
    private static final Text UNKNOWN = t("???");
    private final List<Integer> view = new ArrayList<>();
    private int viewTab = -2;

    private List<OrderedText> wrapHabitat, wrapBehav, wrapLoot;
    private int wrapFor = -1, wrapWidth = -1;

    private float scroll, scrollTarget;
    private int contentH, viewH;
    private long openedAt;
    private boolean captured;

    private final List<int[]> cellZones = new ArrayList<>();   // {x,y,w,h,index}

    public MobDexScreen(MobDexDataPayload d) {
        super(Text.literal("Bestiaire"));
        this.data = d;
        int n = MobBestiary.count();
        icons = new ItemStack[n];
        names = new Text[n];
        for (int i = 0; i < n; i++) {
            MobBestiary.Entry e = MobBestiary.entry(i);
            icons[i] = new ItemStack(e.icon());
            names[i] = t(e.name);
        }
        MobBestiary.Cat[] cats = MobBestiary.Cat.values();
        tabs = new String[cats.length + 1];
        tabs[0] = "TOUT";
        for (int i = 0; i < cats.length; i++) tabs[i + 1] = cats[i].label();
    }

    public void update(MobDexDataPayload d) { this.data = d; }

    private int px() { return width / 2 - W / 2; }

    /** Y de base (hors animation d'ouverture) : le cadre descend du demi-débord
     *  réservé au mot-symbole (cf. VoteScreen) — même source pour le rendu et
     *  les hit-tests des onglets en {@link #mouseClicked}. */
    private int py() {
        int over = MachineSkin.wordOverhang(W);
        return Math.max(over + 2, height / 2 - H / 2 + over / 2);
    }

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
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) { }

    // ── données ───────────────────────────────────────────────────────────
    private int kills(int i) {
        int[] a = data.kills();
        return i < a.length ? a[i] : 0;
    }

    private int seen(int i) {
        int[] a = data.seen();
        return i < a.length ? a[i] : 0;
    }

    private int score(int i) { return kills(i) + seen(i); }

    private int tier(int i) {
        MobBestiary.Entry e = MobBestiary.entry(i);
        return MobBestiary.tier(e.cat, score(i));
    }

    /** liste filtrée par onglet, recalculée SEULEMENT au changement d'onglet. */
    private List<Integer> view() {
        if (viewTab == tab) return view;
        viewTab = tab;
        view.clear();
        for (int i = 0; i < MobBestiary.count(); i++) {
            if (tab == 0 || MobBestiary.entry(i).cat.ordinal() == tab - 1) view.add(i);
        }
        return view;
    }

    // ── rendu ─────────────────────────────────────────────────────────────
    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 260f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);
        int x = px(), y = py() + (int) ((1 - open) * 26);

        MachineSkin.folder(ctx, textRenderer, x, y, W, H, tabs, tab, mouseX, mouseY);
        int bodyY = HarborUi.bodyY(y);
        int pad = HarborLayout.PAD;
        int contentW = W - 2 * pad;

        HarborLayout.title(ctx, textRenderer, x + pad, HarborLayout.titleY(bodyY),
                "BESTIAIRE", contentW - 220, CREAM);
        int found = 0;
        for (int i = 0; i < MobBestiary.count(); i++) if (score(i) > 0) found++;
        HarborLayout.badge(ctx, textRenderer, found + " / " + MobBestiary.count() + " espèces",
                x + W - pad, bodyY + 10, 17, HarborLayout.GOLD);

        int top = HarborLayout.contentY(bodyY);
        int bottom = y + H - 14;
        renderGrid(ctx, x + pad, top, bottom, mouseX, mouseY);
        renderDetail(ctx, x + pad + GRID_W + HarborLayout.GAP, top, bottom,
                contentW - GRID_W - HarborLayout.GAP);

        super.render(ctx, mouseX, mouseY, delta);
        // mot-symbole HARBOR : EN DERNIER (règle projet)
        MachineSkin.wordmark(ctx, x, y, W);
    }

    private void renderGrid(DrawContext ctx, int gx, int top, int bottom, int mouseX, int mouseY) {
        cellZones.clear();
        List<Integer> list = view();
        int rows = (list.size() + COLS - 1) / COLS;
        viewH = bottom - top;
        contentH = Math.max(0, rows * (CELL_H + CELL_GAP) - CELL_GAP);

        int maxScroll = Math.max(0, contentH - viewH);
        scrollTarget = MathHelper.clamp(scrollTarget, 0, maxScroll);
        scroll += (scrollTarget - scroll) * 0.35f;
        if (Math.abs(scrollTarget - scroll) < 0.5f) scroll = scrollTarget;
        int off = (int) scroll;

        HarborShaders.rrect(ctx, gx - 4, top - 4, GRID_W + 8, viewH + 8, 8, HarborLayout.PANEL_BG);
        HarborShaders.embossInset(ctx, gx - 4, top - 4, GRID_W + 8, viewH + 8, 8);

        ctx.enableScissor(gx - 3, top - 3, gx + GRID_W + 3, top + viewH + 3);

        // PASSE 1 : formes des vignettes
        for (int k = 0; k < list.size(); k++) {
            int i = list.get(k);
            int cx = gx + (k % COLS) * (CELL + CELL_GAP);
            int cy = top - off + (k / COLS) * (CELL_H + CELL_GAP);
            if (cy + CELL_H < top || cy > top + viewH) continue;
            int t = tier(i);
            boolean hov = HarborLayout.hit(mouseX, mouseY, cx, cy, CELL, CELL_H);
            boolean sel = selected == i;
            HarborShaders.rrect(ctx, cx, cy, CELL, CELL_H, 8,
                    sel ? 0x552AA88C : t == 0 ? 0x33000000 : 0x26000000);
            if (sel) HarborShaders.outline(ctx, cx, cy, CELL, CELL_H, 8, 1.2f, 0xAA5AE68C);
            else if (hov) HarborShaders.rrect(ctx, cx, cy, CELL, CELL_H, 8, 0x18FFFFFF);
            // bande de catégorie + jauge de paliers
            HarborShaders.rrect(ctx, cx, cy, CELL, 3, 1.5f,
                    (MobBestiary.entry(i).cat.color() & 0x99FFFFFF));
            for (int d = 0; d < 4; d++) {
                HarborShaders.rrect(ctx, cx + 8 + d * 13, cy + CELL_H - 7, 10, 3, 1.5f,
                        d < t ? HarborLayout.GREEN : 0x33FFFFFF);
            }
            cellZones.add(new int[]{cx, cy, CELL, CELL_H, i});
        }

        // PASSE 2 : icônes (flush obligatoire avant/après — cf. KitsScreen)
        ctx.draw();
        for (int[] z : cellZones) {
            int i = z[4];
            boolean unknown = tier(i) == 0;
            ctx.getMatrices().push();
            ctx.getMatrices().translate(z[0] + CELL / 2f - 12, z[1] + 12, 0);
            ctx.getMatrices().scale(1.5f, 1.5f, 1f);
            if (unknown) {
                // SILHOUETTE : le modulateur de couleur écrase l'icône en noir,
                // la forme reste lisible — pas un carré plein.
                RenderSystem.setShaderColor(0f, 0f, 0f, 1f);
                ctx.drawItem(icons[i], 0, 0);
                ctx.draw();
                RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
            } else {
                ctx.drawItem(icons[i], 0, 0);
            }
            ctx.getMatrices().pop();
        }
        ctx.draw();

        // PASSE 3 : libellés
        for (int[] z : cellZones) {
            int i = z[4];
            boolean unknown = tier(i) == 0;
            HarborLayout.label(ctx, textRenderer, unknown ? UNKNOWN : names[i],
                    z[0], z[1] + CELL_H - 22, CELL, 10, unknown ? TXT3 : TXT2);
        }
        ctx.disableScissor();

        HarborLayout.scrollbar(ctx, gx + GRID_W + 1, top, viewH, contentH, viewH, off);
    }

    private void renderDetail(DrawContext ctx, int dx, int top, int bottom, int dw) {
        int dh = bottom - top;
        HarborShaders.rrect(ctx, dx, top - 4, dw, dh + 8, 8, HarborLayout.PANEL_BG);
        HarborShaders.embossInset(ctx, dx, top - 4, dw, dh + 8, 8);

        if (selected < 0) {
            HarborLayout.label(ctx, textRenderer, "Choisis une créature",
                    dx, top + dh / 2 - 5, dw, 10, TXT3);
            return;
        }
        MobBestiary.Entry e = MobBestiary.entry(selected);
        int t = tier(selected), sc = score(selected);
        int inner = dw - 20;
        ensureWrap(inner);

        int cy = top + 6;
        // bandeau de catégorie
        HarborShaders.rrect(ctx, dx + 10, cy, inner, 16, 5, (e.cat.color() & 0x66FFFFFF));

        // PASSE ICÔNE
        ctx.draw();
        ctx.getMatrices().push();
        ctx.getMatrices().translate(dx + dw / 2f - 16, cy + 24, 0);
        ctx.getMatrices().scale(2f, 2f, 1f);
        if (t == 0) {
            RenderSystem.setShaderColor(0f, 0f, 0f, 1f);
            ctx.drawItem(icons[selected], 0, 0);
            ctx.draw();
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        } else {
            ctx.drawItem(icons[selected], 0, 0);
        }
        ctx.getMatrices().pop();
        ctx.draw();

        // PASSE TEXTE
        HarborLayout.label(ctx, textRenderer, t(e.cat.label()), dx + 10, cy, inner, 16, TXT);
        cy += 62;
        HarborLayout.label(ctx, textRenderer, t == 0 ? UNKNOWN : HarborUi.bold(names[selected]),
                dx + 10, cy, inner, 12, t == 0 ? TXT3 : TXT);
        cy += 15;
        HarborLayout.label(ctx, textRenderer,
                MobBestiary.TIER_NAMES[t] + "  ·  " + sc + " pts", dx + 10, cy, inner, 10, TXT2);
        cy += 13;

        // jauge vers le palier suivant
        int next = MobBestiary.nextStep(e.cat, sc);
        float frac = next == 0 ? 1f : Math.min(1f, sc / (float) next);
        HarborShaders.rrect(ctx, dx + 10, cy, inner, 4, 2, HarborLayout.SLOT_BG);
        if (frac > 0) HarborShaders.rrect(ctx, dx + 10, cy, inner * frac, 4, 2,
                next == 0 ? HarborLayout.GOLD : HarborLayout.GREEN);
        cy += 9;
        HarborLayout.left(ctx, textRenderer, kills(selected) + " éliminé · "
                + seen(selected) + " observé", dx + 10, cy, 10, TXT3);
        cy += 10;
        // séparateur avant la fiche à révélation progressive (en-têtes de section)
        HarborShaders.rrect(ctx, dx + 10, cy, inner, 1, 0.5f, 0x2AFFFFFF);
        cy += 8;

        cy = detailLine(ctx, dx, cy, inner, t >= 2, "Habitat", wrapHabitat, 2, e);
        cy = statLine(ctx, dx, cy, inner, t >= 2, "PV", t >= 2 ? String.valueOf(e.hp) : "???");
        cy = detailLine(ctx, dx, cy, inner, t >= 3, "Comportement", wrapBehav, 3, e);
        cy = detailLine(ctx, dx, cy, inner, t >= 4, "Butin", wrapLoot, 4, e);

        if (t >= 4) {
            HarborShaders.rrect(ctx, dx + 10, cy, inner, 24, 6, 0x55F2B33D);
            HarborLayout.label(ctx, textRenderer, "★ MAÎTRISE", dx + 10, cy, inner, 12, HarborLayout.GOLD);
            HarborLayout.label(ctx, textRenderer, "+10 % dégâts · +1 butin",
                    dx + 10, cy + 11, inner, 12, TXT2);
        }
    }

    /** ligne de fiche à révélation progressive (verrouillée = palier requis). */
    private int detailLine(DrawContext ctx, int dx, int cy, int inner, boolean shown,
                           String label, List<OrderedText> lines, int step, MobBestiary.Entry e) {
        HarborLayout.left(ctx, textRenderer, t("§6" + label.toUpperCase()), dx + 10, cy, 9, HarborLayout.GOLD);
        cy += 10;
        if (!shown || lines == null) {
            HarborLayout.left(ctx, textRenderer,
                    "🔒 palier " + step + " (" + e.cat.steps()[step - 1] + " pts)",
                    dx + 10, cy, 9, TXT3);
            return cy + 14;
        }
        for (OrderedText o : lines) {
            ctx.drawText(textRenderer, o, dx + 10, cy, TXT2, false);
            cy += 10;
        }
        return cy + 4;
    }

    private int statLine(DrawContext ctx, int dx, int cy, int inner, boolean shown,
                         String label, String value) {
        HarborLayout.left(ctx, textRenderer, t("§6" + label.toUpperCase()), dx + 10, cy, 9, HarborLayout.GOLD);
        HarborLayout.right(ctx, textRenderer, value, dx + 10 + inner, cy, 9, shown ? TXT2 : TXT3);
        return cy + 14;
    }

    /** retour à la ligne mis en cache : refait au changement de fiche seulement. */
    private void ensureWrap(int w) {
        if (wrapFor == selected && wrapWidth == w) return;
        wrapFor = selected;
        wrapWidth = w;
        MobBestiary.Entry e = MobBestiary.entry(selected);
        wrapHabitat = textRenderer.wrapLines(t(e.habitat), w);
        wrapBehav = textRenderer.wrapLines(t(e.behaviour), w);
        wrapLoot = textRenderer.wrapLines(t(e.loot), w);
    }

    // ── interaction ───────────────────────────────────────────────────────
    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        int x = px(), y = py();
        // onglets
        int tx = x + 14;
        for (int i = 0; i < tabs.length; i++) {
            int tw = 26 + textRenderer.getWidth(t(tabs[i]));
            if (mx >= tx && mx <= tx + tw && my >= y && my <= HarborUi.bodyY(y)) {
                if (tab != i) {
                    tab = i;
                    scroll = scrollTarget = 0;
                    sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.0f);
                }
                return true;
            }
            tx += tw + 6;
        }
        for (int[] z : cellZones) {
            if (HarborLayout.hit(mx, my, z[0], z[1], z[2], z[3])) {
                selected = z[4];
                wrapFor = -1;
                sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, 1.1f);
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double hx, double vy) {
        scrollTarget = MathHelper.clamp(scrollTarget - (float) vy * 28f, 0,
                Math.max(0, contentH - viewH));
        return true;
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
