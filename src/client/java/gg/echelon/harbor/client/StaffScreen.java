package gg.echelon.harbor.client;

import gg.echelon.harbor.network.StaffActionPayload;
import gg.echelon.harbor.network.StaffUiPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.List;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * PANNEAU /staff — modération complète en DA Harbor (dossier bleu royal plein
 * écran sur verre dépoli, moteur SDF). Trois onglets :
 * <ul>
 *   <li>JOUEURS : joueurs en ligne + état (muet/gelé/warns) → panneau d'actions
 *       (mute/kick/ban/freeze/warn + durée + raison) ;</li>
 *   <li>SANCTIONS : historique des sanctions (récent d'abord) ;</li>
 *   <li>SIGNALEMENTS : file des /report, avec bouton « Traiter ».</li>
 * </ul>
 * Toute action part en {@link StaffActionPayload} REVÉRIFIÉ serveur ; l'écran
 * redessine l'état complet reçu ({@link StaffUiPayload}). Rafraîchi toutes les 2 s
 * tant qu'il est ouvert.
 */
public class StaffScreen extends Screen {

    private static final int W = 566, H = 372;
    private static final int REFRESH_TICKS = 40;
    /** marge de contenu : une SEULE source, celle du kit. */
    private static final int PAD = HarborLayout.PAD;

    // ── couleurs PROPRES à cet écran ────────────────────────────────────────
    private static final int ICE = 0xFFDCE6FF;        // nom de joueur / ligne de liste
    private static final int DIM = 0x99B9C6CC;        // détail secondaire
    private static final int DIM_REPORT = 0x99C8D0D8; // motif d'un signalement
    private static final int DIM_TIME = 0x77A8D4EE;   // horodatage d'un signalement
    private static final int FIELD_BG = 0x33101C2E;   // fond du champ « raison »
    private static final int RED_SOFT = 0xFFFF6E5A;   // sanction lourde / erreur
    private static final int ICE_BLUE = 0xFF8FD8FF;   // gel
    private static final int OK_GREEN = 0xFF7CFFC0;   // confirmation
    private static final String[] TAB_KEYS = {
            "harbor.ui.staff.tab.players", "harbor.ui.staff.tab.history", "harbor.ui.staff.tab.reports"};

    /** durées proposées (bouton cyclique). "perm" = permanent. */
    private static final String[] DURS = {"10m", "1h", "6h", "1d", "7d", "30d", "perm"};

    private StaffUiPayload data;
    private int tab = 0, durIdx = 3, selPlayer = -1;
    private long openedAt, tabAt, msgAt;
    private boolean captured;
    private int refreshTimer;
    private float scroll, scrollTarget;
    /** géométrie de la liste du dernier rendu (bornes de défilement, en LIGNES). */
    private int visibleRows = 1, totalRows;
    private String info = "", error = "";
    private TextFieldWidget reasonField;

    private final List<int[]> zones = new ArrayList<>(64);   // x0,y0,x1,y1,action,index
    private static final int A_TAB = 1, A_SELPLAYER = 2, A_MUTE = 3, A_UNMUTE = 4, A_KICK = 5,
            A_BAN = 6, A_UNBAN = 7, A_FREEZE = 8, A_WARN = 9, A_SPECTATE = 10, A_CLEARALL = 11,
            A_CLEARPLAYER = 12, A_DURCYCLE = 13, A_REPORT_RESOLVE = 14, A_REPORT_SELECT = 15;

    public StaffScreen(StaffUiPayload data) {
        super(Text.translatable("harbor.ui.staff.title"));
        this.data = data;
    }

    public void update(StaffUiPayload d) {
        this.data = d;
        if (selPlayer >= d.players().size()) selPlayer = -1;
    }

    private int px() { return width / 2 - W / 2; }
    private int py() { return height / 2 - H / 2; }

    @Override
    protected void init() {
        openedAt = tabAt = Util.getMeasuringTimeMs();
        if (!captured) { FrostedBackground.capture(); captured = true;
            sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f); }
        reasonField = new TextFieldWidget(textRenderer, px() + W / 2 + PAD, py() + H - 92,
                W / 2 - PAD * 2, 14, Text.literal(""));
        reasonField.setPlaceholder(t(tr("harbor.ui.staff.reason_ph")));
        reasonField.setDrawsBackground(false);
        reasonField.setMaxLength(120);
        reasonField.setEditableColor(0xF2E9DA);
        addDrawableChild(reasonField);
    }

    @Override
    public void tick() {
        if (++refreshTimer >= REFRESH_TICKS) { refreshTimer = 0; send((byte) 0, "", "", "", 0); }
        if (reasonField != null) reasonField.visible = tab == 0 && selPlayer >= 0;
    }

    private void send(byte op, String target, String dur, String reason, int id) {
        if (client != null && client.getNetworkHandler() != null)
            ClientPlayNetworking.send(new StaffActionPayload(op, target, dur, reason, id));
    }

    private void act(byte op, String target) {
        send(op, target, DURS[durIdx], reasonField == null ? "" : reasonField.getText(), 0);
        sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.3f);
        if (reasonField != null && (op == 1 || op == 3 || op == 4 || op == 7)) reasonField.setText("");
    }

    @Override public void renderBackground(DrawContext ctx, int mx, int my, float delta) { }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 260f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);
        int x = px(), y = py() + (int) ((1 - open) * 24);
        zones.clear();

        String[] tabs = new String[TAB_KEYS.length];
        for (int i = 0; i < tabs.length; i++) tabs[i] = tr(TAB_KEYS[i]);
        int hov = HarborUi.folder(ctx, textRenderer, x, y, W, H, tabs, tab, mouseX, mouseY, CYAN, CYAN_DARK);
        // zones d'onglet
        int tx = x + 14;
        for (int i = 0; i < tabs.length; i++) {
            int tw = 26 + textRenderer.getWidth(t(tabs[i]));
            zones.add(new int[]{tx, y, tx + tw, y + 22, A_TAB, i});
            tx += tw + 6;
        }
        // corps du dossier : tout part de HarborUi.bodyY(y), plus d'offset en dur
        int bodyTop = HarborUi.bodyY(y);
        int headerY = bodyTop + HarborLayout.GAP;                  // en-tête de section
        int bodyX = x + PAD, bodyW = W - PAD * 2;
        int bodyY = headerY + 12 + HarborLayout.GAP;               // première ligne de contenu

        // pastille de comptage (DANS le corps, plus par-dessus les languettes)
        HarborLayout.badge(ctx, textRenderer, tr("harbor.ui.staff.online", data.players().size()),
                x + W - PAD, HarborLayout.titleY(bodyTop), 16, HarborLayout.GOLD);

        switch (tab) {
            case 0 -> renderPlayers(ctx, bodyX, bodyY, bodyW, y + H - PAD, mouseX, mouseY);
            case 1 -> renderHistory(ctx, bodyX, bodyY, bodyW, y + H - PAD, mouseX, mouseY);
            case 2 -> renderReports(ctx, bodyX, bodyY, bodyW, y + H - PAD, mouseX, mouseY);
        }

        // bandeau d'info/erreur
        if (now - msgAt < 3200 && (!info.isEmpty() || !error.isEmpty())) {
            boolean err = !error.isEmpty();
            ctx.drawText(textRenderer, t(err ? error : info), bodyX, y + H - 14,
                    err ? RED_SOFT : OK_GREEN, false);
        }
        super.render(ctx, mouseX, mouseY, delta);
    }

    // ── onglet JOUEURS ──────────────────────────────────────────────────
    private void renderPlayers(DrawContext ctx, int x, int y, int w, int bottom, int mx, int my) {
        int listW = w / 2 - 8;
        final int rowH = 26;
        HarborLayout.sectionHeader(ctx, textRenderer, x, y - 12 - HarborLayout.GAP,
                tr("harbor.ui.staff.online_players"));

        // liste DÉFILABLE (plus de troncature silencieuse) : défilement par lignes
        visibleRows = Math.max(1, (bottom - y) / rowH);
        totalRows = data.players().size();
        scroll += (scrollTarget - scroll) * 0.3f;
        int start = MathHelper.clamp((int) scroll, 0, Math.max(0, totalRows - visibleRows));
        for (int k = 0; k < visibleRows && start + k < totalRows; k++) {
            int i = start + k;
            StaffUiPayload.Player p = data.players().get(i);
            int ry = y + k * rowH;
            boolean sel = i == selPlayer;
            boolean hovered = HarborLayout.hit(mx, my, x, ry, listW, rowH - 4);
            HarborLayout.rowBg(ctx, x, ry, listW, rowH - 4, sel, hovered);
            // badges d'état à droite (kit) — le nom prend la place restante
            int bx = x + listW - 10;
            if (p.warns() > 0) bx = badge(ctx, bx, ry, "⚠" + p.warns(), HarborLayout.GOLD);
            if (p.frozen()) bx = badge(ctx, bx, ry, "❄", ICE_BLUE);
            if (p.muted()) bx = badge(ctx, bx, ry, "🔇", RED_SOFT);
            HarborLayout.left(ctx, textRenderer, t(clip(p.name(), bx - HarborLayout.GAP - (x + 10))),
                    x + 10, ry, rowH - 4, sel ? HarborLayout.CREAM : ICE);
            zones.add(new int[]{x, ry, x + listW, ry + rowH - 4, A_SELPLAYER, i});
        }
        HarborLayout.scrollbar(ctx, x + listW + 2, y, bottom - y, totalRows, visibleRows, start);

        // panneau d'actions (droite)
        int ax = x + w / 2 + 8, aw = w / 2 - 8;
        HarborLayout.sectionHeader(ctx, textRenderer, ax, y - 12 - HarborLayout.GAP,
                tr("harbor.ui.staff.actions"));
        if (selPlayer < 0 || selPlayer >= data.players().size()) {
            ctx.drawText(textRenderer, t(tr("harbor.ui.staff.pick")), ax, y + 8,
                    HarborLayout.SUBTLE, false);
            // clearchat global toujours dispo
            btn(ctx, ax, bottom - 26, aw, 22, tr("harbor.ui.staff.clearchat_all"), mx, my, RED, A_CLEARALL, -1);
            return;
        }
        StaffUiPayload.Player p = data.players().get(selPlayer);
        // pseudo en fonte display : PASSE par le clamp du kit (débordement garanti sinon)
        HarborLayout.title(ctx, textRenderer, ax, y + 2, p.name(), aw, HarborLayout.CREAM);
        String st = tr("harbor.ui.staff.state",
                p.muted() ? (p.muteInfo().isEmpty() ? "🔇" : "🔇" + p.muteInfo()) : "—",
                p.frozen() ? "❄" : "—", String.valueOf(p.warns()));
        ctx.drawText(textRenderer, t(clip(st, aw)), ax, y + 20, DIM, false);

        // durée (bouton cyclique) + label raison
        int dy = y + 36;
        btn(ctx, ax, dy, 84, 20, tr("harbor.ui.staff.dur", DURS[durIdx]), mx, my, TEAL, A_DURCYCLE, -1);
        HarborLayout.left(ctx, textRenderer, t(clip(tr("harbor.ui.staff.reason_lbl"), aw - 94)),
                ax + 94, dy, 20, DIM);

        // grille de boutons d'action
        int gy = dy + 30, bh = HarborLayout.BTN_H, gap = 6, cw = (aw - gap) / 2;
        btn(ctx, ax, gy, cw, bh, tr("harbor.ui.staff.mute"), mx, my, GOLD, A_MUTE, -1);
        btn(ctx, ax + cw + gap, gy, cw, bh, tr("harbor.ui.staff.unmute"), mx, my, TEAL, A_UNMUTE, -1);
        gy += bh + gap;
        btn(ctx, ax, gy, cw, bh, tr("harbor.ui.staff.freeze"), mx, my, ICE_BLUE, A_FREEZE, -1);
        btn(ctx, ax + cw + gap, gy, cw, bh, tr("harbor.ui.staff.warn"), mx, my, GOLD, A_WARN, -1);
        gy += bh + gap;
        btn(ctx, ax, gy, cw, bh, tr("harbor.ui.staff.kick"), mx, my, ORANGE, A_KICK, -1);
        btn(ctx, ax + cw + gap, gy, cw, bh, tr("harbor.ui.staff.spectate"), mx, my, LILAC, A_SPECTATE, -1);
        gy += bh + gap;
        btn(ctx, ax, gy, cw, bh, tr("harbor.ui.staff.ban"), mx, my, RED, A_BAN, -1);
        btn(ctx, ax + cw + gap, gy, cw, bh, tr("harbor.ui.staff.unban"), mx, my, TEAL, A_UNBAN, -1);

        // (le champ de raison TextFieldWidget est dessiné par super.render, positionné en bas)
        // fond du champ de raison
        HarborShaders.rrect(ctx, ax, py() + H - 96, aw, 20, 6, FIELD_BG);
        HarborShaders.embossInset(ctx, ax, py() + H - 96, aw, 20, 6);   // champ creusé
        // clearchat de ce joueur / de tous
        btn(ctx, ax, bottom - 26, cw, 22, tr("harbor.ui.staff.clearchat_one"), mx, my, ORANGE, A_CLEARPLAYER, -1);
        btn(ctx, ax + cw + gap, bottom - 26, cw, 22, tr("harbor.ui.staff.clearchat_all"), mx, my, RED, A_CLEARALL, -1);
    }

    // ── onglet SANCTIONS ────────────────────────────────────────────────
    private void renderHistory(DrawContext ctx, int x, int y, int w, int bottom, int mx, int my) {
        HarborLayout.sectionHeader(ctx, textRenderer, x, y - 12 - HarborLayout.GAP,
                tr("harbor.ui.staff.history"));
        if (data.history().isEmpty()) {
            ctx.drawText(textRenderer, t(tr("harbor.ui.staff.empty_hist")), x, y + 8,
                    HarborLayout.SUBTLE, false);
            return;
        }
        final int rowH = 22;
        visibleRows = Math.max(1, (bottom - y) / rowH);
        totalRows = data.history().size();
        scroll += (scrollTarget - scroll) * 0.3f;
        int start = MathHelper.clamp((int) scroll, 0, Math.max(0, totalRows - visibleRows));
        for (int k = 0; k < visibleRows && start + k < totalRows; k++) {
            StaffUiPayload.Hist h = data.history().get(start + k);
            int ry = y + k * rowH;
            HarborLayout.rowBg(ctx, x, ry, w, rowH - 4, false, false);
            HarborLayout.left(ctx, textRenderer,
                    t(clip(actionIcon(h.action()) + " " + h.action().toUpperCase(), 84)),
                    x + 8, ry, rowH - 4, actionColor(h.action()));
            // détail (horodatage) : colonne alignée à DROITE
            String detail = h.detail().isEmpty() ? h.time() : h.time() + "  " + h.detail();
            int detailRight = x + w - 10;
            HarborLayout.right(ctx, textRenderer, detail, detailRight, ry, rowH - 4, DIM);
            int whoW = detailRight - textRenderer.getWidth(t(detail)) - HarborLayout.GAP - (x + 96);
            HarborLayout.left(ctx, textRenderer, t(clip(h.staff() + " → " + h.target(), whoW)),
                    x + 96, ry, rowH - 4, ICE);
        }
        HarborLayout.scrollbar(ctx, x + w + 2, y, bottom - y, totalRows, visibleRows, start);
    }

    // ── onglet SIGNALEMENTS ─────────────────────────────────────────────
    private void renderReports(DrawContext ctx, int x, int y, int w, int bottom, int mx, int my) {
        HarborLayout.sectionHeader(ctx, textRenderer, x, y - 12 - HarborLayout.GAP,
                tr("harbor.ui.staff.reports"));
        if (data.reports().isEmpty()) {
            ctx.drawText(textRenderer, t(tr("harbor.ui.staff.empty_reports")), x, y + 8,
                    HarborLayout.SUBTLE, false);
            return;
        }
        final int rowH = 40;
        visibleRows = Math.max(1, (bottom - y) / rowH);
        totalRows = data.reports().size();
        scroll += (scrollTarget - scroll) * 0.3f;
        int start = MathHelper.clamp((int) scroll, 0, Math.max(0, totalRows - visibleRows));
        for (int k = 0; k < visibleRows && start + k < totalRows; k++) {
            StaffUiPayload.Report r = data.reports().get(start + k);
            int ry = y + k * rowH;
            boolean hovered = HarborLayout.hit(mx, my, x, ry, w, rowH - 6);
            HarborLayout.rowBg(ctx, x, ry, w, rowH - 6, false, hovered);
            int textW = w - 140;
            ctx.drawText(textRenderer, t(clip("📨 " + r.reporter() + " → §c" + r.target(), textW)),
                    x + 10, ry + 6, ICE, false);
            ctx.drawText(textRenderer, t(clip(r.reason(), textW)), x + 10, ry + 20, DIM_REPORT, false);
            ctx.drawText(textRenderer, t(clip(r.time(), 48)), x + w - 130, ry + 6, DIM_TIME, false);
            btn(ctx, x + w - 78, ry + 8, 70, 20, tr("harbor.ui.staff.resolve"), mx, my, TEAL, A_REPORT_RESOLVE, r.id());
            // clic sur la ligne → cible pré-remplie dans l'onglet JOUEURS
            zones.add(new int[]{x, ry, x + w - 82, ry + rowH - 6, A_REPORT_SELECT, indexOfOnline(r.target())});
        }
        HarborLayout.scrollbar(ctx, x + w + 2, y, bottom - y, totalRows, visibleRows, start);
    }

    private int indexOfOnline(String name) {
        for (int i = 0; i < data.players().size(); i++)
            if (data.players().get(i).name().equalsIgnoreCase(name)) return i;
        return -1;
    }

    // ── helpers de dessin ───────────────────────────────────────────────
    /** bouton du kit + enregistrement de sa zone d'action (les zones sont la
     *  source de vérité des clics : le rendu et le hit-test partent d'ici). */
    private void btn(DrawContext ctx, int x, int y, int w, int h, String label, int mx, int my,
                     int accent, int action, int index) {
        boolean hovered = HarborLayout.hit(mx, my, x, y, w, h);
        HarborLayout.button(ctx, textRenderer, x, y, w, h, clip(label, w - 12), hovered, true, accent);
        zones.add(new int[]{x, y, x + w, y + h, action, index});
    }

    /** pastille d'état posée à droite d'une ligne : c'est le badge DU KIT.
     *  Renvoie le nouveau bord droit disponible. */
    private int badge(DrawContext ctx, int rightX, int y, String s, int col) {
        int bw = HarborLayout.badge(ctx, textRenderer, s, rightX, y + 4, 14, col);
        return rightX - bw - 4;
    }

    /** tronque un libellé variable à {@code maxW} px avec « … » (fonte smooth). */
    private String clip(String s, int maxW) {
        if (maxW <= 0 || textRenderer.getWidth(t(s)) <= maxW) return s;
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() > 1 && textRenderer.getWidth(t(sb + "…")) > maxW)
            sb.setLength(sb.length() - 1);
        return sb + "…";
    }

    private static String actionIcon(String a) {
        return switch (a) {
            case "mute" -> "🔇"; case "unmute" -> "🔊"; case "kick" -> "👢"; case "ban" -> "🔨";
            case "unban" -> "♻"; case "freeze" -> "❄"; case "unfreeze" -> "✔"; case "warn" -> "⚠";
            case "clearchat" -> "🧹"; default -> "•";
        };
    }

    private static int actionColor(String a) {
        return switch (a) {
            case "ban", "kick" -> RED_SOFT; case "mute", "warn" -> HarborLayout.GOLD;
            case "freeze" -> ICE_BLUE; default -> OK_GREEN;
        };
    }

    // ── entrées ─────────────────────────────────────────────────────────
    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        for (int i = zones.size() - 1; i >= 0; i--) {
            int[] z = zones.get(i);
            if (mx < z[0] || mx > z[2] || my < z[1] || my > z[3]) continue;
            int action = z[4], index = z[5];
            String target = selPlayer >= 0 && selPlayer < data.players().size()
                    ? data.players().get(selPlayer).name() : "";
            switch (action) {
                case A_TAB -> { if (tab != index) { tab = index; tabAt = Util.getMeasuringTimeMs();
                        scroll = scrollTarget = 0; sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.1f); } }
                case A_SELPLAYER -> { selPlayer = index; sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.4f); }
                case A_DURCYCLE -> { durIdx = (durIdx + 1) % DURS.length; sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.5f); }
                case A_MUTE -> flash(act3(A_MUTE, target, (byte) 1));
                case A_UNMUTE -> flash(act3(A_UNMUTE, target, (byte) 2));
                case A_KICK -> flash(act3(A_KICK, target, (byte) 3));
                case A_BAN -> flash(act3(A_BAN, target, (byte) 4));
                case A_UNBAN -> flash(act3(A_UNBAN, target, (byte) 5));
                case A_FREEZE -> flash(act3(A_FREEZE, target, (byte) 6));
                case A_WARN -> flash(act3(A_WARN, target, (byte) 7));
                case A_SPECTATE -> { if (!target.isEmpty()) { send((byte) 11, target, "", "", 0); close(); } }
                case A_CLEARALL -> { send((byte) 8, "", "", "", 0); info = tr("harbor.ui.staff.done"); msgAt = Util.getMeasuringTimeMs(); }
                case A_CLEARPLAYER -> { if (!target.isEmpty()) { send((byte) 9, target, "", "", 0); flashDone(); } }
                case A_REPORT_RESOLVE -> { send((byte) 10, "", "", "", index); sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.3f); }
                case A_REPORT_SELECT -> { if (index >= 0) { selPlayer = index; tab = 0; tabAt = Util.getMeasuringTimeMs(); } }
            }
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    /** exécute une action nécessitant une cible ; renvoie true si envoyée. */
    private boolean act3(int action, String target, byte op) {
        if (target.isEmpty()) return false;
        act(op, target);
        return true;
    }

    private void flash(boolean sent) {
        if (sent) flashDone();
        else { error = tr("harbor.ui.staff.pick"); msgAt = Util.getMeasuringTimeMs(); }
    }

    private void flashDone() { info = tr("harbor.ui.staff.done"); error = ""; msgAt = Util.getMeasuringTimeMs(); }

    @Override
    public boolean mouseScrolled(double mx, double my, double h, double v) {
        // les trois onglets défilent : bornes calculées sur la géométrie RÉELLE
        // (visibleRows/totalRows mémorisés au dernier rendu), plus de « - 10 » en dur
        scrollTarget = MathHelper.clamp((float) (scrollTarget - v), 0,
                Math.max(0, totalRows - visibleRows));
        return true;
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
