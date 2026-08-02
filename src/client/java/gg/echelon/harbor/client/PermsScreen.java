package gg.echelon.harbor.client;

import gg.echelon.harbor.game.perms.PermNodes;
import gg.echelon.harbor.network.PermsActionPayload;
import gg.echelon.harbor.network.PermsUiPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * ÉCRAN /perms — gestion complète des grades façon LuckPerms. Trois onglets :
 * <ul>
 *   <li>GRADES : liste des groupes (préfixe/poids/héritage), création, sélection ;</li>
 *   <li>NŒUDS : cases à cocher groupées par catégorie pour le grade sélectionné ;</li>
 *   <li>JOUEURS : assigner un grade, poser un grade temporaire (durée au choix).</li>
 * </ul>
 * Toute action passe par un {@link PermsActionPayload} revalidé serveur ; l'écran
 * redessine l'état complet reçu ({@link PermsUiPayload}). Rafraîchi toutes les 2 s
 * TANT QUE l'écran est ouvert. Rendu 2 passes : formes SDF → texte.
 *
 * <p>Cadre métal {@link MachineSkin} (aucun asset {@code HarborAsset} dédié à
 * la modération/aux permissions — {@code staffUi/staff.png} est déjà pris par
 * {@link StaffScreen}).</p>
 */
public class PermsScreen extends Screen {

    private static final int W = 566, H = 372;
    // marge de contenu et hauteur de ligne : HarborLayout.PAD / HarborLayout.TEXT_H
    // (plus de copie locale)
    private static final int REFRESH_TICKS = 40;
    private static final String[] TAB_KEYS = {"harbor.ui.perms.tab.groups", "harbor.ui.perms.tab.nodes", "harbor.ui.perms.tab.players"};

    private static String[] tabLabels() {
        String[] out = new String[TAB_KEYS.length];
        for (int i = 0; i < out.length; i++) out[i] = tr(TAB_KEYS[i]);
        return out;
    }
    // couleurs SPÉCIFIQUES à l'écran (pas d'équivalent dans le kit)
    private static final int FIELD_BG = 0x66101C2E;      // fond de champ de saisie
    private static final int PILL_BG = 0x33101C2E;       // pilule au repos
    private static final int PILL_HOVER = 0x44FFFFFF;    // pilule survolée
    private static final int PILL_ON = 0x662AA88C;       // pilule active (grade porté)
    private static final int PILL_DUR = 0x66F2B33D;      // pilule de durée active
    private static final int ERROR_TEXT = 0xFFFF6A5A;    // message d'erreur
    private static final int EMBLEM_SHADOW = 0x9A060B0F; // ombre de l'emblème de grade

    private static final Map<String, Text> TXT = new HashMap<>();
    private static Text ct(String s) { if (TXT.size() > 400) TXT.clear(); return TXT.computeIfAbsent(s, HarborUi::t); }

    private PermsUiPayload data;
    private int tab = 0;
    private long openedAt, tabAt;
    private boolean captured;
    private int refreshTimer;
    private String error = "", info = "";
    private long msgAt;
    private float scroll, scrollTarget;

    private int selGroup = 0;        // indice du grade sélectionné (onglets NŒUDS)
    private int selPlayer = -1;      // indice du joueur sélectionné (onglet JOUEURS)

    private TextFieldWidget createField, assignField, tempDurField;

    private final List<int[]> zones = new ArrayList<>(64);   // x0,y0,x1,y1,action,index
    private int hoverTab = -1;

    private static final int A_TAB_GROUP = 1, A_CREATE = 2, A_DELETE = 3, A_SELGROUP = 4,
            A_TOGGLE = 5, A_WEIGHT = 6, A_SELPLAYER = 7, A_ASSIGN = 8, A_TEMP = 9, A_TEMPDUR = 10;

    private String[] durOptions = {"30m", "12h", "7d", "30d"};
    private int durIdx = 3;

    public PermsScreen(PermsUiPayload data) {
        super(Text.translatable("harbor.ui.perms.title"));
        this.data = data;
    }

    public void update(PermsUiPayload d) {
        this.data = d;
        if (selGroup >= d.groups().size()) selGroup = Math.max(0, d.groups().size() - 1);
    }

    private int px() { return width / 2 - W / 2; }
    private int py() { return height / 2 - H / 2; }

    @Override
    protected void init() {
        openedAt = tabAt = Util.getMeasuringTimeMs();
        if (!captured) { FrostedBackground.capture(); captured = true;
            sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f); }

        createField = tf(px() + 40, py() + 120, 190, tr("harbor.ui.perms.create_placeholder"), 16);
        assignField = tf(px() + 40, py() + 120, 190, tr("harbor.ui.perms.assign_placeholder"), 16);
        tempDurField = tf(px() + 40, py() + 160, 90, "§930d", 6);
        addDrawableChild(createField);
        addDrawableChild(assignField);
        addDrawableChild(tempDurField);
    }

    private TextFieldWidget tf(int x, int y, int w, String ph, int max) {
        TextFieldWidget f = new TextFieldWidget(textRenderer, x, y, w, 14, Text.literal(""));
        f.setPlaceholder(Text.literal(ph));
        f.setDrawsBackground(false);
        f.setMaxLength(max);
        f.setEditableColor(MachineSkin.CREAM & 0xFFFFFF);
        f.visible = false;
        return f;
    }

    @Override
    public void tick() {
        if (++refreshTimer >= REFRESH_TICKS) { refreshTimer = 0; send((byte) 0, "", ""); }
    }

    private void send(byte op, String a, String b) {
        if (client != null && client.getNetworkHandler() != null)
            ClientPlayNetworking.send(new PermsActionPayload(op, a, b));
    }

    private void act(byte op, String a, String b, String feedback) {
        send(op, a, b);
        info = feedback; error = ""; msgAt = Util.getMeasuringTimeMs();
        sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.3f);
    }

    @Override public void renderBackground(DrawContext ctx, int mx, int my, float delta) { }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        long now = Util.getMeasuringTimeMs();
        float open = ease(MathHelper.clamp((now - openedAt) / 260f, 0f, 1f));
        int over = MachineSkin.wordOverhang(W);
        int x = px();
        int y = Math.max(over + 2, py() + over / 2) + (int) ((1 - open) * 26);
        scroll += (scrollTarget - scroll) * MathHelper.clamp(delta * 0.45f, 0.06f, 1f);

        zones.clear();
        hoverTab = MachineSkin.folder(ctx, textRenderer, x, y, W, H, tabLabels(), tab, mouseX, mouseY);
        int bodyY = HarborUi.bodyY(y);

        HarborLayout.badge(ctx, textRenderer,
                ct(tr("harbor.ui.perms.badge", data.groups().size(), data.players().size())),
                x + W - HarborLayout.PAD, HarborLayout.titleY(bodyY), 18, HarborLayout.GOLD);

        createField.visible = tab == 0;
        assignField.visible = tab == 2;
        tempDurField.visible = false;   // durée par pilules, pas de champ pour l'instant

        switch (tab) {
            case 0 -> renderGroups(ctx, x, bodyY, mouseX, mouseY);
            case 1 -> renderNodes(ctx, x, bodyY, mouseX, mouseY);
            default -> renderPlayers(ctx, x, bodyY, mouseX, mouseY);
        }

        if (now - msgAt < 3000 && !(info.isEmpty() && error.isEmpty())) {
            String m = error.isEmpty() ? info : error;
            ctx.drawText(textRenderer, ct(m), x + HarborLayout.PAD, y + H - 6,
                    error.isEmpty() ? HarborLayout.GREEN : ERROR_TEXT, false);
        }
        super.render(ctx, mouseX, mouseY, delta);

        // ── mot-symbole HARBOR : EN DERNIER (règle projet) ──
        MachineSkin.wordmark(ctx, x, y, W);
    }

    private static float ease(float t) { return 1 - (1 - t) * (1 - t); }

    // ── onglet 0 : GRADES ─────────────────────────────────────────────
    private void renderGroups(DrawContext ctx, int x, int bodyY, int mouseX, int mouseY) {
        titleLine(ctx, x, bodyY, tr("harbor.ui.perms.groups_headline"));
        int cx = x + HarborLayout.PAD, cw = W - 2 * HarborLayout.PAD;
        int cy = HarborLayout.contentY(bodyY);

        // barre de création : champ (gauche) + bouton CRÉER (droite), même hauteur, centrés vert.
        int barH = 40, ctrlH = 24, ctrlY = cy + (barH - ctrlH) / 2;
        HarborShaders.shadow(ctx, cx + 1, cy + 3, cw - 2, barH - 2, HarborLayout.RADIUS, 5f, EMBLEM_SHADOW);
        HarborShaders.rrect(ctx, cx, cy, cw, barH, HarborLayout.RADIUS, HarborLayout.PANEL_BG);
        HarborShaders.embossTop(ctx, cx, cy, cw, barH, HarborLayout.RADIUS); // barre bombée
        int btnW = 120, btnX = cx + cw - 12 - btnW;
        int inX = cx + 12, inW = btnX - 12 - inX;
        HarborShaders.rrect(ctx, inX, ctrlY, inW, ctrlH, 8, FIELD_BG);
        HarborShaders.embossInset(ctx, inX, ctrlY, inW, ctrlH, 8); // champ creusé
        createField.setX(inX + 10); createField.setY(ctrlY + (ctrlH - 14) / 2 + 1);
        HarborUi.button(ctx, textRenderer, btnX, ctrlY, btnW, ctrlH, tr("harbor.ui.perms.create"), mouseX, mouseY, TEAL);
        zones.add(new int[]{btnX, ctrlY, btnX + btnW, ctrlY + ctrlH, A_CREATE, 0});

        // liste
        int ly = cy + barH + 12, listH = H - 96 - 52, rowH = HarborLayout.ROW_H;
        HarborShaders.rrect(ctx, cx, ly, cw, listH, 12, HarborLayout.PANEL_BG);
        HarborShaders.embossInset(ctx, cx, ly, cw, listH, 12); // liste creusée
        var groups = data.groups();
        int visible = (listH - 12) / rowH;
        int start = (int) scroll;
        // grille du cluster d'actions à droite : 3 cases de 16, gouttière 6, marge (réserve barre de défilement)
        int slot = 16, sg = 6, rpad = groups.size() > visible ? 16 : 8;
        int delX = cx + cw - rpad - slot, plusX = delX - sg - slot, minusX = plusX - sg - slot;
        int nameRight = minusX - 10;   // le texte ne passe jamais sous les boutons
        for (int i = start; i < Math.min(groups.size(), start + visible); i++) {
            var g = groups.get(i);
            int ry = ly + 8 + (i - start) * rowH, rowVis = rowH - 4;
            boolean sel = i == selGroup;
            boolean hov = HarborLayout.hit(mouseX, mouseY, cx + 8, ry, nameRight - cx - 8, rowVis);
            HarborLayout.rowBg(ctx, cx + 8, ry, cw - 16, rowVis, sel, hov);
            emblem(ctx, cx + 14, ry + (rowVis - 20) / 2, 20, tagOf(g.name()), tagColor(g.name()));
            int textX = cx + 42;
            String nm = g.name() + (g.isDefault() ? " §a" + tr("harbor.ui.perms.default_tag") : "");
            ctx.drawText(textRenderer, ct(trim(nm, nameRight - textX)), textX, ry + 4, MachineSkin.CREAM, false);
            String sub = tr("harbor.ui.perms.weight", g.weight())
                    + (g.parentsCsv().isEmpty() ? "" : " · ⇐ " + g.parentsCsv())
                    + (g.prefix().isEmpty() ? "" : " · " + tr("harbor.ui.perms.prefix", g.prefix()));
            ctx.drawText(textRenderer, ct(trim(sub, nameRight - textX)), textX, ry + 15,
                    MachineSkin.CREAM_FAINT, false);
            zones.add(new int[]{cx + 8, ry, nameRight, ry + rowVis, A_SELGROUP, i});

            // cluster poids −/+ et suppression, aligné sur la même grille pour chaque ligne
            int iy = ry + (rowVis - slot) / 2;
            HarborLayout.iconButton(ctx, textRenderer, minusX, iy, slot, "−",
                    HarborLayout.hit(mouseX, mouseY, minusX, iy, slot, slot), HarborLayout.TEAL);
            zones.add(new int[]{minusX, iy, minusX + slot, iy + slot, A_WEIGHT, -(i + 1)});
            HarborLayout.iconButton(ctx, textRenderer, plusX, iy, slot, "+",
                    HarborLayout.hit(mouseX, mouseY, plusX, iy, slot, slot), HarborLayout.TEAL);
            zones.add(new int[]{plusX, iy, plusX + slot, iy + slot, A_WEIGHT, (i + 1)});
            if (!g.isDefault()) {
                HarborLayout.iconButton(ctx, textRenderer, delX, iy, slot, "✕",
                        HarborLayout.hit(mouseX, mouseY, delX, iy, slot, slot), RED);
                zones.add(new int[]{delX, iy, delX + slot, iy + slot, A_DELETE, i});
            }
        }
        if (groups.size() > visible)
            HarborLayout.scrollbar(ctx, cx + cw - 8, ly + 8, listH - 16, groups.size(), visible, start);
    }

    // ── onglet 1 : NŒUDS ──────────────────────────────────────────────
    private void renderNodes(DrawContext ctx, int x, int bodyY, int mouseX, int mouseY) {
        var groups = data.groups();
        if (groups.isEmpty()) { titleLine(ctx, x, bodyY, tr("harbor.ui.perms.nodes_headline")); return; }
        var g = groups.get(MathHelper.clamp(selGroup, 0, groups.size() - 1));
        titleLine(ctx, x, bodyY, g.name());

        // set des nœuds du grade : "node" accordé, "-node" nié
        Set<String> granted = new HashSet<>(), denied = new HashSet<>();
        for (String tok : g.nodesCsv().split(";")) {
            if (tok.isEmpty()) continue;
            if (tok.startsWith("-")) denied.add(tok.substring(1)); else granted.add(tok);
        }

        int cx = x + HarborLayout.PAD, cw = W - 2 * HarborLayout.PAD;
        int cy = HarborLayout.contentY(bodyY), ch = H - 96 - 44;
        HarborShaders.rrect(ctx, cx, cy, cw, ch, 12, HarborLayout.PANEL_BG);
        HarborShaders.embossInset(ctx, cx, cy, cw, ch, 12); // panneau creusé
        ctx.drawText(textRenderer, ct(tr("harbor.ui.perms.nodes_hint")),
                cx + 16, cy + 12, MachineSkin.CREAM_FAINT, false);

        // deux colonnes régulières : pads latéraux 16, gouttière 18
        int colGut = 18, colW = (cw - 32 - colGut) / 2;
        int col0X = cx + 16, col1X = cx + 16 + colW + colGut;
        int topY = cy + 32, maxY = cy + ch - 8, box = HarborLayout.BOX;
        int cursorX = col0X, cursorY = topY, col = 0;
        for (var cat : PermNodes.CATEGORIES) {
            int needed = 15 + cat.nodes().size() * 16 + 8;
            if (cursorY + needed > maxY && col == 0) { col = 1; cursorX = col1X; cursorY = topY; }
            HarborLayout.sectionHeader(ctx, textRenderer, cursorX, cursorY, cat.title());
            cursorY += 15;
            for (var node : cat.nodes()) {
                boolean on = granted.contains(node.id());
                boolean no = denied.contains(node.id());
                // case + libellé (tronqué à la colonne) par la primitive du kit
                HarborLayout.checkbox(ctx, textRenderer, cursorX, cursorY,
                        on ? 1 : no ? 2 : 0, trim(node.label(), colW - box - 10));
                zones.add(new int[]{cursorX, cursorY, cursorX + colW, cursorY + box + 2,
                        A_TOGGLE, catNodeIndex(cat, node)});
                cursorY += 16;
            }
            cursorY += 8;
        }
    }

    // encode (catégorie, nœud) → indice plat pour le clic
    private int catNodeIndex(PermNodes.Category cat, PermNodes.Node node) {
        int idx = 0;
        for (var c : PermNodes.CATEGORIES) {
            for (var n : c.nodes()) { if (c == cat && n == node) return idx; idx++; }
        }
        return -1;
    }

    private String nodeByFlatIndex(int idx) {
        int i = 0;
        for (var c : PermNodes.CATEGORIES) for (var n : c.nodes()) { if (i == idx) return n.id(); i++; }
        return null;
    }

    // ── onglet 2 : JOUEURS ────────────────────────────────────────────
    private void renderPlayers(DrawContext ctx, int x, int bodyY, int mouseX, int mouseY) {
        titleLine(ctx, x, bodyY, tr("harbor.ui.perms.players_headline"));
        int cx = x + HarborLayout.PAD, cy = HarborLayout.contentY(bodyY);
        int lw = 230, listH = H - HarborLayout.TITLE_BLOCK - HarborUi.TAB_H - 44;

        // colonne gauche : liste des joueurs connus
        HarborShaders.rrect(ctx, cx, cy, lw, listH, 12, HarborLayout.PANEL_BG);
        HarborShaders.embossInset(ctx, cx, cy, lw, listH, 12); // liste creusée
        var players = data.players();
        int rowH = 26, visible = (listH - 12) / rowH, start = (int) scroll;
        int sb = players.size() > visible ? 16 : 8;   // réserve pour la barre de défilement
        for (int i = start; i < Math.min(players.size(), start + visible); i++) {
            var p = players.get(i);
            int ry = cy + 8 + (i - start) * rowH, rowVis = rowH - 4;
            boolean sel = i == selPlayer;
            boolean hov = HarborLayout.hit(mouseX, mouseY, cx + 8, ry, lw - 8 - sb, rowVis);
            HarborLayout.rowBg(ctx, cx + 8, ry, lw - 8 - sb, rowVis, sel, hov);
            int nameW = lw - 24 - sb;
            ctx.drawText(textRenderer, ct(trim(p.name(), nameW)), cx + 16, ry + 4, MachineSkin.CREAM, false);
            ctx.drawText(textRenderer, ct(trim(p.groupsCsv() + (p.temp().isEmpty() ? "" : " ⏳"), nameW)),
                    cx + 16, ry + 15, MachineSkin.CREAM_FAINT, false);
            zones.add(new int[]{cx + 8, ry, cx + lw - sb, ry + rowVis, A_SELPLAYER, i});
        }
        if (players.size() > visible)
            HarborLayout.scrollbar(ctx, cx + lw - 8, cy + 8, listH - 16, players.size(), visible, start);

        // colonne droite : édition du joueur sélectionné (marge droite = PAD)
        int rx = cx + lw + HarborLayout.GAP + 4, rw = x + W - HarborLayout.PAD - rx, ix = rx + 16;
        HarborShaders.rrect(ctx, rx, cy, rw, listH, 12, HarborLayout.PANEL_BG);
        HarborShaders.embossInset(ctx, rx, cy, rw, listH, 12); // panneau creusé
        if (selPlayer < 0 || selPlayer >= players.size()) {
            ctx.drawText(textRenderer, ct(tr("harbor.ui.perms.select_player")), ix, cy + 16,
                    MachineSkin.CREAM_DIM, false);
            assignField.visible = false;
            return;
        }
        var p = players.get(selPlayer);
        // nom en fonte titre : le clamp anti-débordement est celui du kit
        HarborLayout.title(ctx, textRenderer, ix, cy + 12, p.name(), rw - 32, MachineSkin.CREAM);
        int cyy = cy + HarborLayout.TITLE_BLOCK;
        ctx.drawText(textRenderer, ct(tr("harbor.ui.perms.player_groups", p.groupsCsv())), ix, cyy,
                MachineSkin.CREAM_DIM, false);
        cyy += 14;
        if (!p.temp().isEmpty()) {
            ctx.drawText(textRenderer, ct(tr("harbor.ui.perms.player_temp", p.temp())), ix, cyy,
                    HarborLayout.GOLD, false);
            cyy += 14;
        }
        cyy += 8;

        // assigner un grade : pilules qui passent proprement à la ligne
        HarborLayout.sectionHeader(ctx, textRenderer, ix, cyy, tr("harbor.ui.perms.assign_header"));
        cyy += 16;
        int pillH = 18, rightEdge = rx + rw - 16, gxx = ix, gy = cyy;
        for (int i = 0; i < data.groups().size(); i++) {
            var g = data.groups().get(i);
            int gw = textRenderer.getWidth(ct(g.name())) + 16;
            if (gxx + gw > rightEdge) { gxx = ix; gy += pillH + 6; }
            boolean cur = (","+p.groupsCsv()+",").contains(","+g.name()+",");
            boolean hov = HarborLayout.hit(mouseX, mouseY, gxx, gy, gw, pillH);
            HarborShaders.rrect(ctx, gxx, gy, gw, pillH, 9, cur ? PILL_ON : hov ? PILL_HOVER : PILL_BG);
            HarborLayout.label(ctx, textRenderer, ct(g.name()), gxx, gy, gw, pillH,
                    cur ? MachineSkin.CREAM : MachineSkin.CREAM_DIM);
            zones.add(new int[]{gxx, gy, gxx + gw, gy + pillH, A_ASSIGN, i});
            gxx += gw + 6;
        }
        cyy = gy + pillH + 16;

        // grade temporaire : libellé + pilules de durée alignés sur une même ligne de base
        HarborLayout.sectionHeader(ctx, textRenderer, ix, cyy, tr("harbor.ui.perms.temp_header"));
        cyy += 16;
        int durH = 16;
        HarborLayout.left(ctx, textRenderer, ct(tr("harbor.ui.perms.duration")), ix, cyy, durH,
                MachineSkin.CREAM_DIM);
        int dxx = ix + textRenderer.getWidth(ct(tr("harbor.ui.perms.duration"))) + 10;
        for (int i = 0; i < durOptions.length; i++) {
            int dw = textRenderer.getWidth(ct(durOptions[i])) + 16;
            boolean cur = i == durIdx;
            boolean hov = HarborLayout.hit(mouseX, mouseY, dxx, cyy, dw, durH);
            HarborShaders.rrect(ctx, dxx, cyy, dw, durH, 8, cur ? PILL_DUR : hov ? PILL_HOVER : PILL_BG);
            HarborLayout.label(ctx, textRenderer, ct(durOptions[i]), dxx, cyy, dw, durH,
                    cur ? HarborLayout.NAVY : MachineSkin.CREAM_DIM);
            zones.add(new int[]{dxx, cyy, dxx + dw, cyy + durH, A_TEMPDUR, i});
            dxx += dw + 6;
        }
        cyy += durH + 12;
        var selg = data.groups().get(MathHelper.clamp(selGroup, 0, data.groups().size() - 1));
        int tbtnW = rw - 32, tbtnH = HarborLayout.BTN_H;
        HarborUi.button(ctx, textRenderer, ix, cyy, tbtnW, tbtnH,
                tr("harbor.ui.perms.temp_button", selg.name(), durOptions[durIdx]), mouseX, mouseY, LILAC);
        zones.add(new int[]{ix, cyy, ix + tbtnW, cyy + tbtnH, A_TEMP, 0});
        cyy += tbtnH + 6;
        ctx.drawText(textRenderer, ct(tr("harbor.ui.perms.temp_hint")),
                ix, cyy, MachineSkin.CREAM_FAINT, false);
        assignField.visible = false;
    }

    // ── primitives ────────────────────────────────────────────────────

    /** titre de dossier : délégué au clamp anti-débordement du kit + fin liseré
     *  métal séparant l'en-tête du contenu (repère de section). */
    private void titleLine(DrawContext ctx, int x, int bodyY, String label) {
        HarborLayout.title(ctx, textRenderer, x + HarborLayout.PAD, HarborLayout.titleY(bodyY),
                label, W - 2 * HarborLayout.PAD - 160, MachineSkin.CREAM);
        int lineY = bodyY + HarborLayout.TITLE_BLOCK - HarborLayout.GAP - 4;
        HarborShaders.rrect(ctx, x + HarborLayout.PAD, lineY, W - 2 * HarborLayout.PAD, 1, 0.5f,
                0x332C221A);
    }

    /** tronque un libellé à longueur variable + « … » (fonte smooth). */
    private String trim(String s, int maxW) {
        if (maxW <= 8 || textRenderer.getWidth(ct(s)) <= maxW) return s;
        return textRenderer.trimToWidth(s, maxW - 6) + "…";
    }

    private void emblem(DrawContext ctx, int x, int y, int size, String tag, int color) {
        HarborShaders.shadow(ctx, x, y + 2, size, size, size * 0.28f, 4f, EMBLEM_SHADOW);
        HarborShaders.rrect(ctx, x, y, size, size, size * 0.28f, color, 0, 0, 0.10f);
        HarborShaders.embossTop(ctx, x, y, size, size, size * 0.28f);
        HarborLayout.label(ctx, textRenderer, ct(tag), x, y, size, size, HarborLayout.NAVY);
    }

    private static String tagOf(String name) {
        return name.substring(0, Math.min(3, name.length())).toUpperCase();
    }

    private static int tagColor(String tag) {
        int h = tag.hashCode();
        float hue = ((h % 360) + 360) % 360 / 360f;
        return 0xFF000000 | (java.awt.Color.HSBtoRGB(hue, 0.55f, 0.92f) & 0xFFFFFF);
    }

    // ── interactions ──────────────────────────────────────────────────
    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (hoverTab >= 0 && hoverTab != tab) {
            tab = hoverTab; tabAt = Util.getMeasuringTimeMs(); scroll = scrollTarget = 0;
            sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.0f);
            return true;
        }
        for (int[] z : zones) {
            if (mx < z[0] || mx > z[2] || my < z[1] || my > z[3]) continue;
            fire(z[4], z[5]);
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    private void fire(int action, int idx) {
        var groups = data.groups();
        switch (action) {
            case A_CREATE -> {
                String n = createField.getText().trim();
                if (n.isEmpty()) { flashErr(tr("harbor.ui.perms.msg.enter_name")); return; }
                act((byte) 1, n, "", tr("harbor.ui.perms.msg.created", n));
                createField.setText("");
            }
            case A_DELETE -> { if (idx < groups.size()) act((byte) 2, groups.get(idx).name(), "", tr("harbor.ui.perms.msg.deleted")); }
            case A_SELGROUP -> { selGroup = idx; sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, 1.4f); }
            case A_WEIGHT -> {
                int i = Math.abs(idx) - 1; int delta = idx > 0 ? 10 : -10;
                if (i < groups.size()) act((byte) 4, groups.get(i).name(),
                        String.valueOf(Math.max(0, groups.get(i).weight() + delta)), tr("harbor.ui.perms.msg.weight"));
            }
            case A_TOGGLE -> {
                var g = groups.get(MathHelper.clamp(selGroup, 0, groups.size() - 1));
                String node = nodeByFlatIndex(idx);
                if (node == null) return;
                // cycle : rien → accordé → nié → rien
                Set<String> granted = new HashSet<>(), denied = new HashSet<>();
                for (String tok : g.nodesCsv().split(";")) { if (tok.isEmpty()) continue;
                    if (tok.startsWith("-")) denied.add(tok.substring(1)); else granted.add(tok); }
                if (granted.contains(node)) act((byte) 9, g.name(), node, tr("harbor.ui.perms.msg.denied"));         // → deny
                else if (denied.contains(node)) act((byte) 8, g.name(), node, tr("harbor.ui.perms.msg.unset"));  // → unset
                else act((byte) 7, g.name(), node, tr("harbor.ui.perms.msg.granted"));                            // → grant
            }
            case A_SELPLAYER -> { selPlayer = idx; sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, 1.4f); }
            case A_ASSIGN -> {
                if (selPlayer < 0 || selPlayer >= data.players().size() || idx >= groups.size()) return;
                var p = data.players().get(selPlayer);
                boolean cur = (","+p.groupsCsv()+",").contains(","+groups.get(idx).name()+",");
                act(cur ? (byte) 12 : (byte) 11, p.name(), groups.get(idx).name(),
                        cur ? tr("harbor.ui.perms.msg.removed_from", p.name()) : tr("harbor.ui.perms.msg.given_to", p.name()));
            }
            case A_TEMPDUR -> { durIdx = idx; sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, 1.5f); }
            case A_TEMP -> {
                if (selPlayer < 0 || selPlayer >= data.players().size() || groups.isEmpty()) return;
                var p = data.players().get(selPlayer);
                var g = groups.get(MathHelper.clamp(selGroup, 0, groups.size() - 1));
                act((byte) 13, p.name(), g.name() + "|" + durOptions[durIdx],
                        tr("harbor.ui.perms.msg.temp_given", p.name(), g.name(), durOptions[durIdx]));
            }
            default -> { }
        }
    }

    private void flashErr(String e) { error = e; info = ""; msgAt = Util.getMeasuringTimeMs(); }

    @Override
    public boolean keyPressed(int key, int scancode, int mods) {
        if ((key == org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER || key == org.lwjgl.glfw.GLFW.GLFW_KEY_KP_ENTER)
                && createField.visible && createField.isFocused()) { fire(A_CREATE, 0); return true; }
        return super.keyPressed(key, scancode, mods);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double hx, double vy) {
        int total = tab == 0 ? data.groups().size() : tab == 2 ? data.players().size() : 0;
        if (total > 0) scrollTarget = MathHelper.clamp((float) (scrollTarget - Math.signum(vy)), 0f, Math.max(0, total - 6));
        return true;
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
