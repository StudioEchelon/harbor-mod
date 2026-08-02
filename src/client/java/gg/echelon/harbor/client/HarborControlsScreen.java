package gg.echelon.harbor.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.option.GameOptions;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static gg.echelon.harbor.client.HarborUi.t;
import static gg.echelon.harbor.client.HarborUi.tr;

/**
 * ÉDITEUR DE TOUCHES — remplace le {@code KeybindsScreen} vanilla, sur le
 * panneau paysage menthe {@code textures/gui/controls/back.png} (panneau nu,
 * sans wordmark : le titre « CONTRÔLES » est posé dans la bande claire du
 * haut). Même famille d'écrans que {@link KitsScreen} : panneau PNG au ratio
 * natif, plaques {@code shadow.png} pour les lignes, kit HarborShaders pour
 * pilules et surbrillances, textes en passes séparées.
 *
 * <p>SÉMANTIQUE DE CAPTURE = vanilla 1.21.1, vérifiée sur le bytecode de
 * {@code KeybindsScreen} : clic sur le bouton → mode capture ; touche clavier
 * → {@code InputUtil.fromKeyCode(keyCode, scanCode)} ; bouton souris →
 * {@code Type.MOUSE.createFromCode(button)} ; ÉCHAP → {@code UNKNOWN_KEY}
 * (délie la touche, comme vanilla). Chaque liaison passe par
 * {@code GameOptions.setKeyCode} qui appelle {@code options.write()} — la
 * persistance est donc immédiate, puis {@code KeyBinding.updateKeysByCode()}
 * remet à jour la table code → binding (sinon l'ancienne touche répond
 * encore).</p>
 *
 * <p>CONFLITS : même règle que {@code ControlsListWidget.KeyBindingEntry} —
 * {@code !b.isUnbound() && b.equals(other)} — mais recalculés UNE fois par
 * changement (jamais par frame) et affichés ⚠ + rouge sur les deux lignes.</p>
 */
public class HarborControlsScreen extends Screen {

    // ── ASSETS ────────────────────────────────────────────────────────────
    private static final Identifier TEX_PANEL = Identifier.of("harbor", "textures/gui/controls/back.png");
    private static final Identifier TEX_SHADOW = Identifier.of("harbor", "textures/gui/harbor/shadow.png");

    /** dimensions natives du PNG (mesurées au pixel, ne pas ré-estimer). */
    private static final int IMG_W = 3731, IMG_H = 2058;
    private static final int SHADOW_W = 1194, SHADOW_H = 648;

    /** mesures SOURCE du panneau (bbox alpha : x 244→3342, y 362→2056).
     *  Bande claire du haut (liseré crème + menthe) : y 382→532 → le titre.
     *  Carte intérieure vert moyen (89,176,131) : x 356→3230, y 534→1950. */
    private static final float PANEL_L = 244, PANEL_R = 3342;
    private static final float BAND_T = 382, BAND_B = 532;
    private static final float CARD_L = 356, CARD_R = 3230;
    private static final float CARD_T = 534, CARD_B = 1950;

    // ── encres ────────────────────────────────────────────────────────────
    private static final int INK_NAVY = 0xFF13314B;      // texte sur la menthe
    private static final int INK_SOFT = 0xB313314B;      // secondaire sur la menthe
    private static final int PLATE_CREAM = 0xFFF4F9FC;   // texte sur plaque shadow
    private static final int CONFLICT = 0xFFFF6B5E;      // rouge conflit (sur plaque)
    private static final int CONFLICT_INK = 0xFFB03024;  // rouge conflit (sur crème)
    private static final int PILL_CREAM = 0xFFF2E9DA;    // pilule de touche
    private static final int PILL_HOT = 0xFFFFFBF2;      // pilule survolée
    private static final int PILL_CAPTURE = 0xFF2AA88C;  // pilule en capture (teal)
    private static final int TRACK = 0x3313314B;         // piste scrollbar
    private static final int THUMB = 0xCC13314B;         // poucet scrollbar
    private static final int FIELD_BG = 0x2613314B;      // fond du champ recherche
    private static final int DANGER = 0xFFD64538;        // TOUT RÉINITIALISER armé

    // ── modèle : en-têtes de catégorie + lignes de touche ─────────────────
    private static final class Header {
        final Text label;
        Header(Text label) { this.label = label; }
    }

    private static final class KeyRow {
        final KeyBinding binding;
        final Text name;              // libellé de l'action (cache, jamais par frame)
        final String searchName;      // nom normalisé pour la recherche
        Text keyLabel;                // libellé de la touche liée (invalidé au rebind)
        String searchKey;             // touche normalisée pour la recherche
        boolean conflict;             // recalculé à chaque changement de liaison
        KeyRow(KeyBinding b) {
            binding = b;
            name = t(Text.translatable(b.getTranslationKey()).getString());
            searchName = fold(name.getString());
            refresh();
        }
        /** re-dérive le libellé et la clé de recherche depuis la liaison réelle. */
        void refresh() {
            String s = binding.getBoundKeyLocalizedText().getString();
            keyLabel = HarborUi.bold(t(s));
            searchKey = fold(s);
        }
    }

    /** Touche SYSTÈME de Minecraft : codée en dur dans {@code Keyboard.onKey}
     *  (F1, F2, F3, F5, F11…), ce n'est PAS un {@link KeyBinding} — elle
     *  n'apparaît donc dans aucune liste de contrôles vanilla. On l'affiche ici
     *  à titre informatif pour qu'on ne la cherche pas en vain : plaque
     *  identique aux lignes normales, pilule non cliquable. */
    private static final class InfoRow {
        final Text name;
        final String searchName;
        final Text keyLabel;
        final String searchKey;
        InfoRow(String nameKey, String key) {
            name = t(Text.translatable(nameKey).getString());
            searchName = fold(name.getString());
            keyLabel = HarborUi.bold(t(key));
            searchKey = fold(key);
        }
    }

    /** liste complète (ordre vanilla, catégorie Harbor remontée en tête). */
    private final List<Object> allRows = new ArrayList<>();
    /** vue filtrée par la recherche — reconstruite au changement de requête. */
    private final List<Object> rows = new ArrayList<>();

    private final Screen parent;
    private final GameOptions options;

    // ── capture ───────────────────────────────────────────────────────────
    private KeyRow selected;          // ligne en mode « appuie sur une touche »

    // ── recherche ─────────────────────────────────────────────────────────
    private TextFieldWidget searchField;
    private String query = "";

    // ── TOUT RÉINITIALISER : confirmation en deux clics ───────────────────
    private long resetArmedUntil;

    // ── animation / défilement ────────────────────────────────────────────
    private long openedAt;
    private boolean opened;
    private float scroll, scrollTarget, maxScroll;
    private int rowStep = 18;

    // ── zones cliquables reposées à chaque frame : {x, y, x2, y2, index} ──
    private final List<int[]> keyZones = new ArrayList<>();
    private final List<int[]> resetZones = new ArrayList<>();
    private int[] listRect;           // {x, y, w, h} fenêtre de liste
    private int[] resetAllZone, closeZone;
    private boolean resetAllHov, closeHov;

    // ── libellés constants (construits une fois, jamais par frame) ────────
    private Text titleText, emptyText, captureText, resetGlyph, conflictGlyph, clearGlyph, hintText;
    private String raNormal, raConfirm, clLabel;
    private int raNormalW, raConfirmW, clW;   // largeurs mesurées une fois
    private int[] clearZone;   // croix d'effacement de la recherche

    public HarborControlsScreen(Screen parent, GameOptions options) {
        super(Text.translatable("harbor.ui.controls.title"));
        this.parent = parent;
        this.options = options;
    }

    // ══ MODÈLE ════════════════════════════════════════════════════════════

    /** reconstruit la liste complète : tri vanilla (Arrays.sort = catégorie
     *  puis nom), groupage par catégorie, Harbor remontée EN PREMIER. */
    private void buildAll() {
        allRows.clear();
        KeyBinding[] keys = options.allKeys.clone();
        Arrays.sort(keys);
        Map<String, List<KeyBinding>> byCat = new LinkedHashMap<>();
        for (KeyBinding k : keys) byCat.computeIfAbsent(k.getCategory(), c -> new ArrayList<>()).add(k);
        List<String> order = new ArrayList<>(byCat.keySet());
        if (order.remove("key.category.harbor")) order.add(0, "key.category.harbor");
        boolean sysAdded = false;
        for (String cat : order) {
            allRows.add(new Header(HarborUi.bold(t(Text.translatable(cat).getString().toUpperCase()))));
            for (KeyBinding k : byCat.get(cat)) allRows.add(new KeyRow(k));
            if (cat.equals("key.category.harbor")) { addSystemRows(); sysAdded = true; }
        }
        if (!sysAdded) addSystemRows();
        refreshConflicts();
        applyFilter();
    }

    /** touches codées en dur par Minecraft — informatives, non re-liables. */
    private void addSystemRows() {
        allRows.add(new Header(HarborUi.bold(t(
                Text.translatable("harbor.ui.controls.system").getString().toUpperCase()))));
        allRows.add(new InfoRow("harbor.ui.controls.sys.hud", "F1"));
        allRows.add(new InfoRow("harbor.ui.controls.sys.screenshot", "F2"));
        allRows.add(new InfoRow("harbor.ui.controls.sys.debug", "F3"));
        allRows.add(new InfoRow("harbor.ui.controls.sys.camera", "F5"));
        allRows.add(new InfoRow("harbor.ui.controls.sys.fullscreen", "F11"));
    }

    /** règle vanilla ({@code KeyBindingEntry.update}) : deux liaisons égales et
     *  non vides = conflit. O(n²) mais seulement au (re)bind, jamais par frame. */
    private void refreshConflicts() {
        List<KeyRow> keyRows = new ArrayList<>();
        for (Object o : allRows) if (o instanceof KeyRow r) keyRows.add(r);
        for (KeyRow r : keyRows) r.conflict = false;
        for (int i = 0; i < keyRows.size(); i++) {
            KeyRow a = keyRows.get(i);
            if (a.binding.isUnbound()) continue;
            for (int j = i + 1; j < keyRows.size(); j++) {
                KeyRow b = keyRows.get(j);
                if (!b.binding.isUnbound() && a.binding.equals(b.binding)) {
                    a.conflict = true;
                    b.conflict = true;
                }
            }
        }
    }

    /** vue filtrée : nom d'action OU nom de touche, insensible casse/accents.
     *  Les en-têtes ne restent que s'ils ont au moins une ligne visible. */
    private void applyFilter() {
        rows.clear();
        String q = fold(query);
        Header pending = null;
        for (Object o : allRows) {
            if (o instanceof Header h) { pending = h; continue; }
            String sn, sk;
            if (o instanceof KeyRow r) { sn = r.searchName; sk = r.searchKey; }
            else { InfoRow r = (InfoRow) o; sn = r.searchName; sk = r.searchKey; }
            if (!q.isEmpty() && !sn.contains(q) && !sk.contains(q)) continue;
            if (pending != null) { rows.add(pending); pending = null; }
            rows.add(o);
        }
        // le scroll n'est PAS remis à zéro ici : un rebind refiltre la vue et
        // la liste ne doit pas sauter en haut. Le reset se fait au changement
        // de requête (listener du champ de recherche).
    }

    /** minuscules + accents retirés (« Échap » → « echap »). */
    private static String fold(String s) {
        return Normalizer.normalize(s.toLowerCase(java.util.Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "");
    }

    // ══ CYCLE DE VIE ══════════════════════════════════════════════════════

    @Override
    protected void init() {
        if (openedAt == 0) openedAt = Util.getMeasuringTimeMs();
        if (!opened) {
            opened = true;
            sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f);
        }
        if (titleText == null) {
            titleText = HarborUi.big(tr("harbor.ui.controls.title"));
            emptyText = t(tr("harbor.ui.controls.empty"));
            captureText = HarborUi.bold(t("…"));
            resetGlyph = t("⟲");
            conflictGlyph = t("⚠");
            clearGlyph = t("✕");
            hintText = t(tr("harbor.ui.controls.hint"));
            raNormal = tr("harbor.ui.controls.reset_all");
            raConfirm = tr("harbor.ui.controls.reset_all.confirm");
            clLabel = tr("harbor.ui.controls.close");
            raNormalW = Math.max(90, textRenderer.getWidth(t(raNormal)) + 18);
            raConfirmW = Math.max(90, textRenderer.getWidth(t(raConfirm)) + 18);
            clW = Math.max(70, textRenderer.getWidth(t(clLabel)) + 18);
        }
        searchField = new TextFieldWidget(textRenderer, 0, 0, 100, 12, Text.literal(""));
        searchField.setPlaceholder(t(tr("harbor.ui.controls.search")).copy()
                .styled(st -> st.withColor(0x6E8AA0)));
        searchField.setDrawsBackground(false);
        searchField.setMaxLength(48);
        searchField.setEditableColor(0x13314B);
        searchField.setText(query);
        searchField.setChangedListener(q2 -> {
            if (!q2.equals(query)) { query = q2; applyFilter(); scroll = scrollTarget = 0; }
        });
        addDrawableChild(searchField);
        if (allRows.isEmpty()) buildAll();
        else applyFilter();   // resize : la vue se reconstruit, le modèle reste
    }

    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : layer sombre peint en tête de render() (fondu ~150 ms)
    }

    // ══ RENDU ═════════════════════════════════════════════════════════════

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        long now = Util.getMeasuringTimeMs();

        // ── layer sombre progressif (~150 ms, famille KitsScreen) ──
        float fade = MathHelper.clamp((now - openedAt) / 150f, 0f, 1f);
        ctx.fill(0, 0, width, height, ((int) (fade * 0xB4) << 24));

        // ── panneau au ratio natif, échelle PARTAGÉE avec le reste du mod ──
        float s = Math.min(0.84f * height / IMG_H, 0.90f * width / IMG_W);
        int dw = (int) (IMG_W * s), dh = (int) (IMG_H * s);
        int dx = (width - dw) / 2, dy = (int) ((height - dh) * 0.5f);
        ctx.drawTexture(TEX_PANEL, dx, dy, dw, dh, 0, 0, IMG_W, IMG_H, IMG_W, IMG_H);

        // ── titre « CONTRÔLES » centré dans la bande claire du haut ──
        int bandCy = dy + (int) ((BAND_T + BAND_B) / 2f * s);
        int panelCx = dx + (int) ((PANEL_L + PANEL_R) / 2f * s);
        ctx.drawText(textRenderer, titleText, panelCx - textRenderer.getWidth(titleText) / 2,
                bandCy - textRenderer.fontHeight / 2, INK_NAVY, false);

        // ── carte intérieure (vert moyen), en coordonnées écran ──
        int ix = dx + (int) (CARD_L * s);
        int iw = (int) ((CARD_R - CARD_L) * s);
        int iy = dy + (int) (CARD_T * s);
        int ib = dy + (int) (CARD_B * s);
        int pad = Math.max(5, iw / 40);
        int hx = ix + pad, hw = iw - pad * 2;

        keyZones.clear(); resetZones.clear();
        resetAllZone = closeZone = clearZone = null;

        // ── barre de recherche (pilule creusée) + croix d'effacement ──
        int fh = 14, fy = iy + 2;
        boolean hasQuery = !query.isEmpty();
        int clearW = fh;
        HarborShaders.rrect(ctx, hx, fy, hw, fh, fh / 2f, FIELD_BG);
        searchField.setX(hx + 8);
        searchField.setY(fy + (fh - 8) / 2);
        searchField.setWidth(hw - 16 - (hasQuery ? clearW : 0));
        if (hasQuery) {
            int cx2 = hx + hw - clearW - 2;
            boolean chov = HarborLayout.hit(mouseX, mouseY, cx2, fy + 2, fh - 4, fh - 4);
            HarborShaders.rrect(ctx, cx2, fy + 2, fh - 4, fh - 4, (fh - 4) / 2f,
                    chov ? 0x66FFFFFF : 0x3313314B);
            HarborLayout.label(ctx, textRenderer, clearGlyph, cx2, fy + 2, fh - 4, fh - 4, INK_NAVY);
            clearZone = new int[]{cx2, fy + 2, cx2 + fh - 4, fy + fh - 2, 0};
        }

        // ── rangée du bas : TOUT RÉINITIALISER + astuce + FERMER ──
        int bh = 14, by = ib - pad / 2 - bh;
        boolean armed = now < resetArmedUntil;
        String raLabel = armed ? raConfirm : raNormal;
        int raw = armed ? raConfirmW : raNormalW;
        resetAllHov = HarborLayout.hit(mouseX, mouseY, hx, by, raw, bh);
        HarborLayout.button(ctx, textRenderer, hx, by, raw, bh, raLabel, resetAllHov, true,
                armed ? DANGER : HarborLayout.TEAL);
        resetAllZone = new int[]{hx, by, hx + raw, by + bh, 0};

        int clw = clW;
        closeHov = HarborLayout.hit(mouseX, mouseY, hx + hw - clw, by, clw, bh);
        HarborLayout.button(ctx, textRenderer, hx + hw - clw, by, clw, bh, clLabel, closeHov, true,
                HarborLayout.GREEN);
        closeZone = new int[]{hx + hw - clw, by, hx + hw, by + bh, 0};

        // astuce centrée entre les deux boutons (si la place le permet)
        int hintW = textRenderer.getWidth(hintText);
        int hintSpace = (hx + hw - clw) - (hx + raw);
        if (hintW + 12 < hintSpace) {
            ctx.drawText(textRenderer, hintText, hx + raw + (hintSpace - hintW) / 2,
                    by + (bh - 8) / 2 + 1, INK_SOFT, false);
        }

        // ── fenêtre de liste ──
        int listTop = fy + fh + 4;
        int listBot = by - 5;
        int viewH = Math.max(0, listBot - listTop);
        listRect = new int[]{hx, listTop, hw, viewH};

        if (rows.isEmpty()) {
            HarborLayout.label(ctx, textRenderer, emptyText, hx, listTop, hw, viewH, INK_SOFT);
            super.render(ctx, mouseX, mouseY, delta);
            return;
        }

        // ── géométrie des lignes ──
        int rowH = MathHelper.clamp((int) (iw * 0.052f), 15, 22);
        int headH = rowH - 4;
        int rowGap = Math.max(2, rowH / 8);
        rowStep = rowH + rowGap;
        int total = 0;
        for (Object o : rows) total += (o instanceof Header ? headH : rowH) + rowGap;
        total -= rowGap;

        maxScroll = Math.max(0, total - viewH);
        scrollTarget = MathHelper.clamp(scrollTarget, 0, maxScroll);
        scroll += (scrollTarget - scroll) * 0.35f;
        if (Math.abs(scrollTarget - scroll) < 0.5f) scroll = scrollTarget;

        boolean bar = maxScroll > 0;
        int barW = bar ? 4 : 0;
        int rowW = hw - (bar ? barW + 4 : 0);

        // ══ CLIPPING STRICT : rien ne déborde de la fenêtre ══
        ctx.enableScissor(hx, listTop, hx + hw, listTop + viewH);

        // ── PASSE 1 : plaques et formes ──
        int y = listTop - (int) scroll;
        for (int i = 0; i < rows.size(); i++) {
            Object o = rows.get(i);
            int h = o instanceof Header ? headH : rowH;
            if (y + h >= listTop && y <= listTop + viewH) {
                if (o instanceof KeyRow r) {
                    ctx.drawTexture(TEX_SHADOW, hx, y, rowW, rowH, 0, 0,
                            SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);

                    boolean capturing = selected == r;
                    // pilule de la touche, à droite
                    int pw = Math.max(46, textRenderer.getWidth(capturing ? captureText : r.keyLabel) + 14);
                    int ph = rowH - 5;
                    int px = hx + rowW - pw - 3, py2 = y + (rowH - ph) / 2;
                    boolean phov = HarborLayout.hit(mouseX, mouseY, px, py2, pw, ph);
                    int pill;
                    if (capturing) {
                        // surbrillance pulsante pendant la capture (~1,2 Hz)
                        float pulse = 0.5f + 0.5f * (float) Math.sin((now - openedAt) / 130.0);
                        pill = PILL_CAPTURE;
                        HarborShaders.outline(ctx, px - 2, py2 - 2, pw + 4, ph + 4, ph / 2f + 2,
                                1.4f, ((int) (0x55 + pulse * 0xAA) << 24) | 0x5AE68C);
                    } else {
                        pill = phov ? PILL_HOT : PILL_CREAM;
                    }
                    HarborShaders.rrect(ctx, px + 1, py2 + 1, pw, ph, ph / 2f, 0xE617242A);
                    HarborShaders.rrect(ctx, px, py2, pw, ph, ph / 2f, pill);
                    keyZones.add(new int[]{px, py2, px + pw, py2 + ph, i});

                    // ⟲ réinitialiser la ligne — visible seulement si ≠ défaut
                    if (!r.binding.isDefault()) {
                        int gs = ph;
                        int gx = px - gs - 4;
                        boolean ghov = HarborLayout.hit(mouseX, mouseY, gx, py2, gs, gs);
                        HarborShaders.rrect(ctx, gx, py2, gs, gs, 4,
                                ghov ? 0x66FFFFFF : 0x3300121E);
                        resetZones.add(new int[]{gx, py2, gx + gs, py2 + gs, i});
                    }
                } else if (o instanceof InfoRow r) {
                    // ligne informative : même plaque, pilule inerte (pas de zone)
                    ctx.drawTexture(TEX_SHADOW, hx, y, rowW, rowH, 0, 0,
                            SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
                    int pw = Math.max(46, textRenderer.getWidth(r.keyLabel) + 14);
                    int ph = rowH - 5;
                    int px = hx + rowW - pw - 3, py2 = y + (rowH - ph) / 2;
                    HarborShaders.rrect(ctx, px + 1, py2 + 1, pw, ph, ph / 2f, 0xE617242A);
                    HarborShaders.rrect(ctx, px, py2, pw, ph, ph / 2f, PILL_CREAM);
                } else {
                    // en-tête de catégorie : trait fin sous le libellé
                    ctx.fill(hx, y + h - 2, hx + rowW, y + h - 1, 0x5513314B);
                }
            }
            y += h + rowGap;
        }

        // flush formes → texte (règle des passes du mod)
        ctx.draw();

        // ── PASSE 2 : textes ──
        y = listTop - (int) scroll;
        for (Object o : rows) {
            int h = o instanceof Header ? headH : rowH;
            if (y + h >= listTop && y <= listTop + viewH) {
                if (o instanceof KeyRow r) {
                    boolean capturing = selected == r;
                    int pw = Math.max(46, textRenderer.getWidth(capturing ? captureText : r.keyLabel) + 14);
                    int ph = rowH - 5;
                    int px = hx + rowW - pw - 3, py2 = y + (rowH - ph) / 2;

                    // nom de l'action (⚠ + rouge si conflit)
                    int tx = hx + 6;
                    if (r.conflict) {
                        ctx.drawText(textRenderer, conflictGlyph, tx, y + (rowH - 8) / 2 + 1, CONFLICT, false);
                        tx += textRenderer.getWidth(conflictGlyph) + 3;
                    }
                    ctx.drawText(textRenderer, r.name, tx, y + (rowH - 8) / 2 + 1,
                            r.conflict ? CONFLICT : PLATE_CREAM, false);

                    // libellé de la pilule
                    if (capturing) {
                        HarborLayout.label(ctx, textRenderer, captureText, px, py2, pw, ph, PLATE_CREAM);
                    } else {
                        HarborLayout.label(ctx, textRenderer, r.keyLabel, px, py2, pw, ph,
                                r.conflict ? CONFLICT_INK : HarborLayout.INK);
                    }
                    // glyphe ⟲
                    if (!r.binding.isDefault()) {
                        int gs = ph, gx = px - gs - 4;
                        HarborLayout.label(ctx, textRenderer, resetGlyph, gx, py2, gs, gs, PLATE_CREAM);
                    }
                } else if (o instanceof InfoRow r) {
                    ctx.drawText(textRenderer, r.name, hx + 6, y + (rowH - 8) / 2 + 1,
                            PLATE_CREAM, false);
                    int pw = Math.max(46, textRenderer.getWidth(r.keyLabel) + 14);
                    int ph = rowH - 5;
                    int px = hx + rowW - pw - 3, py2 = y + (rowH - ph) / 2;
                    HarborLayout.label(ctx, textRenderer, r.keyLabel, px, py2, pw, ph, HarborLayout.INK);
                } else {
                    ctx.drawText(textRenderer, ((Header) o).label, hx + 2, y + (h - 8) / 2, INK_NAVY, false);
                }
            }
            y += h + rowGap;
        }
        ctx.disableScissor();

        // ── barre de défilement fine (absente si tout tient) ──
        if (bar) {
            int sx = hx + hw - barW;
            float frac = viewH / (float) total;
            float thumbH = Math.max(12, viewH * frac);
            float pos = scroll / maxScroll;
            HarborShaders.rrect(ctx, sx, listTop, barW, viewH, barW / 2f, TRACK);
            HarborShaders.rrect(ctx, sx, listTop + (viewH - thumbH) * pos, barW, thumbH, barW / 2f, THUMB);
        }

        super.render(ctx, mouseX, mouseY, delta);
    }

    // ══ LIAISON (sémantique vanilla vérifiée) ═════════════════════════════

    /** applique une liaison à la ligne en capture : passe par
     *  {@code GameOptions.setKeyCode} (qui PERSISTE via {@code write()}),
     *  puis {@code KeyBinding.updateKeysByCode()} + rafraîchit les caches. */
    private void bind(InputUtil.Key key) {
        options.setKeyCode(selected.binding, key);
        selected = null;
        KeyBinding.updateKeysByCode();
        for (Object o : allRows) if (o instanceof KeyRow r) r.refresh();
        refreshConflicts();
        applyFilter();
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        long now = Util.getMeasuringTimeMs();

        // ── capture en cours : N'IMPORTE quel bouton souris devient la liaison
        if (selected != null) {
            bind(InputUtil.Type.MOUSE.createFromCode(button));
            sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, 1.2f);
            return true;
        }

        // croix d'effacement de la recherche
        if (in(clearZone, mx, my) && searchField != null) {
            searchField.setText("");   // déclenche le listener → refiltre + scroll 0
            sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.1f);
            return true;
        }

        int[] z = zoneAt(keyZones, mx, my);
        if (z != null) {
            selected = (KeyRow) rows.get(z[4]);
            resetArmedUntil = 0;
            sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.2f);
            return true;
        }
        z = zoneAt(resetZones, mx, my);
        if (z != null) {
            KeyRow r = (KeyRow) rows.get(z[4]);
            options.setKeyCode(r.binding, r.binding.getDefaultKey());   // persiste (write)
            KeyBinding.updateKeysByCode();
            for (Object o : allRows) if (o instanceof KeyRow k) k.refresh();
            refreshConflicts();
            applyFilter();
            sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, 1.0f);
            return true;
        }
        if (in(resetAllZone, mx, my)) {
            if (now < resetArmedUntil) {
                resetArmedUntil = 0;
                for (KeyBinding k : options.allKeys) k.setBoundKey(k.getDefaultKey());
                KeyBinding.updateKeysByCode();
                options.write();                                        // une seule écriture
                for (Object o : allRows) if (o instanceof KeyRow r) r.refresh();
                refreshConflicts();
                applyFilter();
                sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, 0.8f);
            } else {
                resetArmedUntil = now + 3000;                           // 2e clic sous 3 s
                sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.9f);
            }
            return true;
        }
        if (in(closeZone, mx, my)) {
            sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.0f);
            close();
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        // ── capture en cours : ÉCHAP délie (vanilla), sinon la touche est liée
        if (selected != null) {
            if (keyCode == 256) bind(InputUtil.UNKNOWN_KEY);
            else bind(InputUtil.fromKeyCode(keyCode, scanCode));
            sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, keyCode == 256 ? 0.8f : 1.2f);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double hAmount, double vAmount) {
        if (listRect != null && HarborLayout.hit(mx, my, listRect[0], listRect[1], listRect[2], listRect[3])) {
            scrollTarget = MathHelper.clamp(scrollTarget - (float) vAmount * rowStep * 1.5f, 0, maxScroll);
            return true;
        }
        return super.mouseScrolled(mx, my, hAmount, vAmount);
    }

    @Override
    public void close() {
        options.write();   // ceinture : setKeyCode a déjà persisté chaque liaison
        if (client != null) client.setScreen(parent);
    }

    // ── utilitaires ───────────────────────────────────────────────────────

    private static int[] zoneAt(List<int[]> zones, double mx, double my) {
        for (int[] z : zones) if (in(z, mx, my)) return z;
        return null;
    }

    private static boolean in(int[] z, double mx, double my) {
        return z != null && mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3];
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
        else if (client != null) client.getSoundManager().play(
                net.minecraft.client.sound.PositionedSoundInstance.master(e, pitch, 0.5f));
    }

    @Override public boolean shouldPause() { return false; }
}
