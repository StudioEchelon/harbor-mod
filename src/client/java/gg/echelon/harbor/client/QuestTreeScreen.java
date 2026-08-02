package gg.echelon.harbor.client;

import gg.echelon.harbor.network.QuestLineActionPayload;
import gg.echelon.harbor.network.QuestLinePayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.List;

import static gg.echelon.harbor.client.HarborUi.t;

/**
 * ARBRE DE QUÊTES — plein écran façon FTB Quests, entièrement CODÉ (aucune
 * texture) : la chaîne PRINCIPALE descend au centre-gauche, les SECONDAIRES
 * se branchent à droite de leur principale, un panneau de détail fixe occupe
 * la droite de l'écran.
 *
 * <p>États d'un nœud, lisibles d'un coup d'œil :
 * verrouillé = jamais (toutes actives, choix V1) · en cours = liseré sarcelle
 * + barre de progression · terminé = liseré OR pulsant (réclamer !) ·
 * réclamé = corps menthe éteint + coche.</p>
 *
 * <p>Rafraîchissement : l'écran demande un {@code OP_REFRESH} toutes les 2 s
 * tant qu'il est ouvert ; le serveur répond par un payload {@code open=false}
 * qui met à jour sur place (même contrat que les autres écrans poussés).</p>
 */
public class QuestTreeScreen extends Screen {

    // ── encres (palette du panneau codé, cf. HarborLayout) ────────────────
    private static final int VEIL      = 0xF0081512;   // fond plein écran
    private static final int NODE_BODY = 0xFF14302A;
    private static final int NODE_DIM  = 0xFF0E241F;   // réclamé
    private static final int EDGE_MAIN = 0xFF3E7A68;
    private static final int EDGE_DONE = 0xFFF2B33D;   // à réclamer (or)
    private static final int LINK      = 0x553E7A68;   // liens de l'arbre
    private static final int LINK_DONE = 0xAA5AE68C;
    private static final int INK       = 0xFFCFF5E4;
    private static final int INK_SOFT  = 0xB3CFF5E4;
    private static final int GOLD      = 0xFFF2B33D;
    private static final int MINT      = 0xFF5AE68C;
    private static final int BAR_BG    = 0x6605100D;

    private static final int NODE = 40;      // côté d'un nœud
    private static final int STEP_Y = 104;   // espacement de la chaîne (loge 2 secondaires empilées)
    private static final int SIDE_DX = 86;   // décalage des secondaires
    private static final int SIDE_DY = 52;   // empilement des secondaires d'un même parent

    private QuestLinePayload data;
    private int selected;                    // index du nœud affiché à droite
    private long openedAt;
    private long lastRefresh;
    /** défilement vertical de l'arbre (30 nœuds ne tiennent pas à l'écran). */
    private float scroll, scrollTarget, maxScroll;
    /** zones cliquables des nœuds : {x, y, x2, y2, index}. */
    private final List<int[]> zones = new ArrayList<>();
    private int[] claimZone, closeZone, dailyZone;
    /** fenêtre de l'arbre {x, y, x2, y2} — molette et clipping. */
    private int[] treeRect;

    // ── ONGLET SUCCÈS ────────────────────────────────────────────────────
    // Les succès partagent cet écran plutôt que leur ancien écran métal :
    // c'est la même nature de contenu (progresser, réclamer), donc la même
    // page. Le catalogue est statique des deux côtés, seul le bitset circule
    // (ClientAchievements) — l'onglet n'a pas de payload à lui.
    private static final String[] TABS = {"QUÊTES", "SUCCÈS"};
    private int tab = 0;
    private int achBranch = 0;
    private int achSelected = -1;
    private float achScroll, achScrollTarget, achMaxScroll;
    private final List<int[]> tabZones = new ArrayList<>();
    private final List<int[]> branchZones = new ArrayList<>();
    private final List<int[]> achZones = new ArrayList<>();
    private int[] achRect;

    public QuestTreeScreen(QuestLinePayload data) {
        this(data, 0);
    }

    /** @param tab 0 = quêtes, 1 = succès (ouverture directe par /succes). */
    public QuestTreeScreen(QuestLinePayload data, int tab) {
        super(Text.literal("Quêtes"));
        this.data = data;
        this.tab = tab;
        // data peut être null : /succes ouvre l'écran avant toute donnée de
        // quête, le rafraîchissement périodique la remplira.
        this.selected = data == null ? 0 : firstInteresting(data);
    }

    public void update(QuestLinePayload p) { this.data = p; }

    /** premier nœud à réclamer, sinon premier non fini — l'écran s'ouvre déjà
     *  « au bon endroit ». */
    private static int firstInteresting(QuestLinePayload p) {
        for (int i = 0; i < p.rows().size(); i++) {
            if (ready(p, i)) return i;
        }
        for (int i = 0; i < p.rows().size(); i++) {
            if (!claimed(p, i)) return i;
        }
        return 0;
    }

    private static boolean claimed(QuestLinePayload p, int i) { return (p.claimedMask() & (1L << i)) != 0; }
    private static boolean ready(QuestLinePayload p, int i) {
        QuestLinePayload.Row r = p.rows().get(i);
        return !claimed(p, i) && r.progress() >= r.goal();
    }

    @Override
    protected void init() {
        if (openedAt == 0) openedAt = Util.getMeasuringTimeMs();
    }

    // ══ RENDU ═════════════════════════════════════════════════════════════

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        long now = Util.getMeasuringTimeMs();

        // rafraîchissement périodique tant que l'écran est ouvert
        if (now - lastRefresh > 2000) {
            lastRefresh = now;
            ClientPlayNetworking.send(new QuestLineActionPayload(QuestLineActionPayload.OP_REFRESH, (byte) 0));
        }

        ctx.fill(0, 0, width, height, VEIL);
        zones.clear();
        tabZones.clear();
        branchZones.clear();
        achZones.clear();
        claimZone = closeZone = dailyZone = null;

        // ── en-tête ──
        int pad = Math.max(16, width / 40);
        ctx.drawText(textRenderer, HarborUi.big("QUÊTES DU PORT"), pad, pad, INK, false);
        ctx.drawText(textRenderer, t("La ligne principale t'apprend le raft — les secondaires paient en plus."),
                pad, pad + 14, INK_SOFT, false);

        // bouton « Quêtes du jour » + croix de fermeture, en haut à droite
        String daily = "📅 Quêtes du jour";
        int dw = textRenderer.getWidth(t(daily)) + 18, bh = 16;
        int dx = width - pad - dw - 26, dy = pad - 2;
        boolean dhov = in(mouseX, mouseY, dx, dy, dw, bh);
        HarborShaders.rrect(ctx, dx, dy, dw, bh, bh / 2f, dhov ? 0xFF1E4038 : NODE_BODY);
        HarborShaders.outline(ctx, dx, dy, dw, bh, bh / 2f, 1.4f, EDGE_MAIN);
        dailyZone = new int[]{dx, dy, dx + dw, dy + bh, 0};
        int cx = width - pad - 18;
        boolean chov = in(mouseX, mouseY, cx, dy, 18, bh);
        HarborShaders.rrect(ctx, cx, dy, 18, bh, bh / 2f, chov ? 0xFF6B2B24 : NODE_BODY);
        closeZone = new int[]{cx, dy, cx + 18, dy + bh, 0};
        ctx.draw();
        HarborLayout.label(ctx, textRenderer, t(daily), dx, dy, dw, bh, INK);
        HarborLayout.label(ctx, textRenderer, t("✕"), cx, dy, 18, bh, INK);

        // ── ONGLETS : QUÊTES | SUCCÈS ──
        int tabY = pad + 30, tabH = 17, tbx = pad;
        for (int i = 0; i < TABS.length; i++) {
            int tw2 = textRenderer.getWidth(t(TABS[i])) + 22;
            boolean on = i == tab;
            HarborShaders.rrect(ctx, tbx, tabY, tw2, tabH, tabH / 2f, on ? 0xFF1E4038 : 0x66102A24);
            HarborShaders.outline(ctx, tbx, tabY, tw2, tabH, tabH / 2f, on ? 2.2f : 1.2f,
                    on ? MINT : 0x553E7A68);
            tabZones.add(new int[]{tbx, tabY, tbx + tw2, tabY + tabH, i});
            tbx += tw2 + 6;
        }
        ctx.draw();
        tbx = pad;
        for (int i = 0; i < TABS.length; i++) {
            int tw2 = textRenderer.getWidth(t(TABS[i])) + 22;
            HarborLayout.label(ctx, textRenderer, t(TABS[i]), tbx, tabY, tw2, tabH,
                    i == tab ? INK : INK_SOFT);
            tbx += tw2 + 6;
        }

        if (tab == 1) {
            renderAchievements(ctx, mouseX, mouseY, pad, tabY + tabH + 12);
            super.render(ctx, mouseX, mouseY, delta);
            return;
        }

        if (data == null || data.rows().isEmpty()) { super.render(ctx, mouseX, mouseY, delta); return; }
        List<QuestLinePayload.Row> rows = data.rows();

        // compteurs d'avancement dans l'en-tête (réclamées / total, par famille)
        int mains = 0, mainsDone = 0, sides = 0, sidesDone = 0;
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).main()) { mains++; if (claimed(data, i)) mainsDone++; }
            else { sides++; if (claimed(data, i)) sidesDone++; }
        }
        int ters = 0, tersDone = 0;
        for (int i = 0; i < rows.size(); i++) {
            if (!rows.get(i).main() && rows.get(i).parent() <= -2) {
                ters++; sides--; if (claimed(data, i)) { tersDone++; sidesDone--; }
            }
        }
        String tally = "★ " + mainsDone + "/" + mains + " principales   ✦ " + sidesDone + "/" + sides
                + " secondaires   · " + tersDone + "/" + ters + " tertiaires";
        ctx.drawText(textRenderer, t(tally), tbx + 14, tabY + 5, GOLD, false);

        // ── ARBRE (moitié gauche, défilable) ──
        int panW2 = Math.min(300, width * 2 / 5);
        int treeX = pad + Math.max(30, width / 16);
        int treeTop = tabY + tabH + 14;
        int treeBot = height - pad;
        treeRect = new int[]{0, treeTop, width - pad - panW2 - 12, treeBot};

        // positions : principales empilées ; secondaires empilées à droite du parent
        int[] px = new int[rows.size()], py = new int[rows.size()];
        int mainIdx = 0;
        int off = Math.round(scroll);
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).main()) {
                px[i] = treeX;
                py[i] = treeTop + 8 + mainIdx * STEP_Y - off;
                mainIdx++;
            }
        }
        java.util.Map<Integer, Integer> sib = new java.util.HashMap<>();
        int terX = treeX + SIDE_DX * 2 + 14, terIdx = 0;
        for (int i = 0; i < rows.size(); i++) {
            QuestLinePayload.Row r = rows.get(i);
            if (r.main()) continue;
            if (r.parent() <= -2) {   // TERTIAIRE : colonne à part, hors arbre
                px[i] = terX;
                py[i] = treeTop + 26 + terIdx * SIDE_DY - off;
                terIdx++;
                continue;
            }
            int anchor = Math.max(0, Math.min(r.parent(), rows.size() - 1));
            int j = sib.merge(anchor, 1, Integer::sum) - 1;
            px[i] = px[anchor] + SIDE_DX;
            py[i] = py[anchor] + j * SIDE_DY;
        }
        if (terIdx > 0) {
            // petit en-tête de la colonne tertiaire, défilant avec elle
            // (dessiné plus bas, dans le scissor)
        }
        // hauteur totale → amortissement du défilement
        maxScroll = Math.max(0, mainIdx * STEP_Y + 24 - (treeBot - treeTop));
        scrollTarget = MathHelper.clamp(scrollTarget, 0, maxScroll);
        scroll += (scrollTarget - scroll) * 0.35f;
        if (Math.abs(scrollTarget - scroll) < 0.5f) scroll = scrollTarget;

        // ══ CLIPPING : l'arbre vit dans sa fenêtre, jamais sous l'en-tête ══
        ctx.enableScissor(treeRect[0], treeRect[1], treeRect[2], treeRect[3]);

        // liens d'abord (sous les nœuds) : chaîne principale + coudes des branches
        int prevMain = -1;
        for (int i = 0; i < rows.size(); i++) {
            if (!rows.get(i).main()) continue;
            if (prevMain >= 0) {
                int lx = px[i] + NODE / 2;
                boolean done = claimed(data, prevMain);
                ctx.fill(lx - 1, py[prevMain] + NODE, lx + 2, py[i], done ? LINK_DONE : LINK);
            }
            prevMain = i;
        }
        for (int i = 0; i < rows.size(); i++) {
            QuestLinePayload.Row r = rows.get(i);
            if (r.main() || r.parent() <= -2) continue;
            int anchor = Math.max(0, Math.min(r.parent(), rows.size() - 1));
            boolean done = claimed(data, i);
            int col = done ? LINK_DONE : LINK;
            int ex = px[anchor] + NODE + 8;                     // x du coude
            int ay = py[anchor] + NODE / 2, sy = py[i] + NODE / 2;
            ctx.fill(px[anchor] + NODE, ay - 1, ex, ay + 1, col);            // sortie du parent
            if (sy != ay) ctx.fill(ex - 1, Math.min(ay, sy), ex + 1, Math.max(ay, sy), col); // montant
            ctx.fill(ex, sy - 1, px[i], sy + 1, col);                        // entrée du nœud
        }

        // nœuds (sautés s'ils sont hors fenêtre : 30 nœuds, pas 30 draws inutiles)
        for (int i = 0; i < rows.size(); i++) {
            if (py[i] + NODE + 10 < treeTop || py[i] > treeBot) continue;
            QuestLinePayload.Row r = rows.get(i);
            boolean cl = claimed(data, i), rd = ready(data, i), sel = i == selected;
            float rad = 11f;
            HarborShaders.rrect(ctx, px[i] + 3, py[i] + 4, NODE, NODE, rad, 0x8C05100D);
            HarborShaders.rrect(ctx, px[i], py[i], NODE, NODE, rad, cl ? NODE_DIM : NODE_BODY);
            int edge;
            float th = sel ? 2.6f : 1.8f;
            if (rd) {
                float pulse = 0.5f + 0.5f * (float) Math.sin((now - openedAt) / 180.0);
                edge = 0xFF000000 | blend(0xF2B33D, 0xFFE9A0, pulse);
                th = 2.6f;
            } else edge = sel ? MINT : (cl ? 0x664E7D6F : EDGE_MAIN);
            HarborShaders.outline(ctx, px[i], py[i], NODE, NODE, rad, th, edge);
            if (!cl) {
                float f = MathHelper.clamp(r.progress() / (float) r.goal(), 0f, 1f);
                HarborShaders.rrect(ctx, px[i], py[i] + NODE + 5, NODE, 4, 2f, BAR_BG);
                if (f > 0) HarborShaders.rrect(ctx, px[i], py[i] + NODE + 5, NODE * f, 4, 2f, rd ? GOLD : MINT);
            }
            zones.add(new int[]{px[i], py[i], px[i] + NODE, py[i] + NODE, i});
        }
        ctx.draw();
        if (terIdx > 0) {
            ctx.drawText(textRenderer, t("DIVERS"), terX, treeTop + 10 - off, INK_SOFT, false);
        }
        for (int i = 0; i < rows.size(); i++) {
            if (py[i] + NODE + 10 < treeTop || py[i] > treeBot) continue;
            icon(ctx, rows.get(i).icon(), px[i] + 12, py[i] + 12);
            if (claimed(data, i)) {
                ctx.drawText(textRenderer, t("✔"), px[i] + NODE - 10, py[i] + 3, MINT, false);
            }
        }
        ctx.disableScissor();

        // indicateur de défilement (droite de la fenêtre de l'arbre)
        if (maxScroll > 0) {
            int sx = treeRect[2] - 6, sh = treeBot - treeTop;
            float frac = sh / (float) (sh + maxScroll);
            float thumbH = Math.max(18, sh * frac);
            float pos = scroll / maxScroll;
            HarborShaders.rrect(ctx, sx, treeTop, 3, sh, 1.5f, BAR_BG);
            HarborShaders.rrect(ctx, sx, treeTop + (sh - thumbH) * pos, 3, thumbH, 1.5f, 0x995AE68C);
        }

        // ── PANNEAU DE DÉTAIL (droite) ──
        int panW = panW2;
        int panX = width - pad - panW;
        int panY = treeTop;
        int panH = height - panY - pad;
        HarborLayout.panel(ctx, panX, panY, panW, panH);
        ctx.draw();

        QuestLinePayload.Row r = rows.get(selected);
        boolean cl = claimed(data, selected), rd = ready(data, selected);
        int tx = panX + 16, ty = panY + 14, tw = panW - 32;

        icon(ctx, r.icon(), tx, ty - 4);
        ctx.drawText(textRenderer, HarborUi.bold(t(r.name())), tx + 22, ty, r.main() ? GOLD : INK, false);
        ty += 13;
        String kind = r.main() ? "QUÊTE PRINCIPALE" : (r.parent() <= -2 ? "TERTIAIRE" : "SECONDAIRE");
        ctx.drawText(textRenderer, t(kind), tx, ty, r.main() ? 0xB3F2B33D : INK_SOFT, false);
        ty += 16;
        for (var line : textRenderer.wrapLines(t(r.desc()), tw)) {
            ctx.drawText(textRenderer, line, tx, ty, INK_SOFT, false);
            ty += 10;
        }
        ty += 8;

        // progression
        float f = MathHelper.clamp(r.progress() / (float) r.goal(), 0f, 1f);
        HarborShaders.rrect(ctx, tx, ty, tw, 8, 4f, BAR_BG);
        if (f > 0) HarborShaders.rrect(ctx, tx, ty, tw * f, 8, 4f, cl || rd ? GOLD : MINT);
        ctx.draw();
        ctx.drawText(textRenderer, t(Math.min(r.progress(), r.goal()) + " / " + r.goal()),
                tx + tw - textRenderer.getWidth(r.progress() + " / " + r.goal()), ty + 12, INK_SOFT, false);
        ty += 26;

        // récompenses
        ctx.drawText(textRenderer, t("Récompense"), tx, ty, INK, false);
        ty += 12;
        StringBuilder rw = new StringBuilder("⛃ " + r.gold() + " Or");
        if (r.xp() > 0) rw.append("   🎟 ").append(r.xp()).append(" XP");
        if (r.keys() > 0) rw.append("   📦 ").append(r.keys()).append(" clé").append(r.keys() > 1 ? "s" : "");
        if (r.border() > 0) rw.append("   🧱 +").append(r.border()).append(" bordure");
        ctx.drawText(textRenderer, t(rw.toString()), tx, ty, GOLD, false);
        ty += 20;

        // bouton d'action
        int bw2 = tw, bh2 = 20, by2 = panY + panH - bh2 - 14;
        if (cl) {
            HarborShaders.rrect(ctx, tx, by2, bw2, bh2, bh2 / 2f, NODE_DIM);
            ctx.draw();
            HarborLayout.label(ctx, textRenderer, t("✔ Réclamée"), tx, by2, bw2, bh2, 0x805AE68C);
        } else if (rd) {
            boolean hov = in(mouseX, mouseY, tx, by2, bw2, bh2);
            HarborShaders.rrect(ctx, tx, by2 + 2, bw2, bh2, bh2 / 2f, 0xFF6E4A12);
            HarborShaders.rrect(ctx, tx, by2 + (hov ? 1 : 0), bw2, bh2, bh2 / 2f, hov ? 0xFFFFD060 : GOLD);
            ctx.draw();
            HarborLayout.label(ctx, textRenderer, HarborUi.bold(t("RÉCLAMER")), tx, by2, bw2, bh2, 0xFF3A2410);
            claimZone = new int[]{tx, by2, tx + bw2, by2 + bh2, selected};
        } else {
            HarborShaders.rrect(ctx, tx, by2, bw2, bh2, bh2 / 2f, BAR_BG);
            ctx.draw();
            HarborLayout.label(ctx, textRenderer, t("En cours…"), tx, by2, bw2, bh2, INK_SOFT);
        }

        super.render(ctx, mouseX, mouseY, delta);
    }

    // ══ ONGLET SUCCÈS ═════════════════════════════════════════════════════

    /**
     * ARBRE DES SUCCÈS — même géométrie que l'arbre de quêtes : les 8 branches
     * font office de chapitres à gauche, la branche choisie se déroule en
     * CHAÎNE VERTICALE de nœuds reliés au centre, et le panneau de détail à
     * droite décrit le nœud sélectionné.
     *
     * <p>Les succès n'ont pas de lien parent/enfant en données : la chaîne
     * suit leur ordre d'id, qui est déjà l'ordre de progression de la branche.
     * Un lien allumé = succès obtenu, donc l'œil lit la profondeur atteinte
     * sans compter.</p>
     */
    private void renderAchievements(DrawContext ctx, int mouseX, int mouseY, int pad, int top) {
        var ACH = gg.echelon.harbor.game.Achievements.ACH;
        int bot = height - pad;
        int total = gg.echelon.harbor.game.Achievements.TOTAL;

        if (!ClientAchievements.ready()) {
            ctx.drawText(textRenderer, t("Chargement des succès…"), pad, top + 4, INK_SOFT, false);
            return;
        }
        ctx.drawText(textRenderer,
                t("★ " + ClientAchievements.done() + " / " + total + " succès débloqués"),
                pad, top - 14, GOLD, false);

        // ── colonne des branches (chapitres) ──
        int colW = 160, rowH = 30;
        for (int b = 0; b < gg.echelon.harbor.game.Achievements.BRANCH_COUNT; b++) {
            int by = top + b * (rowH + 4);
            if (by + rowH > bot) break;
            boolean on = b == achBranch;
            int d = ClientAchievements.done(b), n = ClientAchievements.total(b);
            boolean full = n > 0 && d == n;
            HarborShaders.rrect(ctx, pad, by, colW, rowH, 9f, on ? 0xFF1E4038 : NODE_BODY);
            HarborShaders.outline(ctx, pad, by, colW, rowH, 9f, on ? 2.4f : 1.3f,
                    full ? GOLD : (on ? MINT : EDGE_MAIN));
            float f = n == 0 ? 0 : d / (float) n;
            HarborShaders.rrect(ctx, pad + 10, by + rowH - 7, colW - 20, 3, 1.5f, BAR_BG);
            if (f > 0) {
                HarborShaders.rrect(ctx, pad + 10, by + rowH - 7, (colW - 20) * f, 3, 1.5f,
                        full ? GOLD : MINT);
            }
            branchZones.add(new int[]{pad, by, pad + colW, by + rowH, b});
        }
        ctx.draw();
        for (int b = 0; b < gg.echelon.harbor.game.Achievements.BRANCH_COUNT; b++) {
            int by = top + b * (rowH + 4);
            if (by + rowH > bot) break;
            int d = ClientAchievements.done(b), n = ClientAchievements.total(b);
            ctx.drawText(textRenderer, t(gg.echelon.harbor.game.Achievements.BRANCH_ICONS[b]),
                    pad + 8, by + 7, INK, false);
            ctx.drawText(textRenderer, t(gg.echelon.harbor.game.Achievements.BRANCH_NAMES[b]),
                    pad + 26, by + 7, b == achBranch ? INK : INK_SOFT, false);
            String frac = d + "/" + n;
            ctx.drawText(textRenderer, t(frac),
                    pad + colW - 10 - textRenderer.getWidth(t(frac)), by + 7,
                    d == n ? GOLD : INK_SOFT, false);
        }

        // ── nœuds de la branche ──
        List<Integer> ids = new ArrayList<>();
        for (int i = 0; i < total; i++) {
            if (ACH[i].branch() == achBranch) ids.add(i);
        }
        if (achSelected < 0 || !ids.contains(achSelected)) {
            achSelected = ids.isEmpty() ? -1 : ids.get(0);
        }

        int panW = Math.min(300, width * 2 / 5);
        int treeX = pad + colW + Math.max(30, width / 16);
        achRect = new int[]{pad + colW, top, width - pad - panW - 12, bot};

        int step = 72;
        achMaxScroll = Math.max(0, ids.size() * step + 24 - (bot - top));
        achScrollTarget = MathHelper.clamp(achScrollTarget, 0, achMaxScroll);
        achScroll += (achScrollTarget - achScroll) * 0.35f;
        if (Math.abs(achScrollTarget - achScroll) < 0.5f) achScroll = achScrollTarget;
        int off = Math.round(achScroll);

        ctx.enableScissor(achRect[0], achRect[1], achRect[2], achRect[3]);

        // liens d'abord, sous les nœuds
        for (int k = 1; k < ids.size(); k++) {
            int y0 = top + 8 + (k - 1) * step, y1 = top + 8 + k * step;
            boolean done = ClientAchievements.has(ids.get(k - 1));
            int lxc = treeX + NODE / 2;
            ctx.fill(lxc - 1, y0 + NODE - off, lxc + 2, y1 - off, done ? LINK_DONE : LINK);
        }
        for (int k = 0; k < ids.size(); k++) {
            int ny = top + 8 + k * step - off;
            if (ny + NODE + 10 < top || ny > bot) continue;
            int id = ids.get(k);
            boolean got = ClientAchievements.has(id), sel = id == achSelected;
            HarborShaders.rrect(ctx, treeX + 3, ny + 4, NODE, NODE, 11f, 0x8C05100D);
            HarborShaders.rrect(ctx, treeX, ny, NODE, NODE, 11f, got ? NODE_BODY : NODE_DIM);
            HarborShaders.outline(ctx, treeX, ny, NODE, NODE, 11f, sel ? 2.6f : 1.8f,
                    sel ? MINT : (got ? GOLD : EDGE_MAIN));
            achZones.add(new int[]{treeX, ny, treeX + NODE, ny + NODE, id});
        }
        ctx.draw();
        for (int k = 0; k < ids.size(); k++) {
            int ny = top + 8 + k * step - off;
            if (ny + NODE + 10 < top || ny > bot) continue;
            int id = ids.get(k);
            boolean got = ClientAchievements.has(id);
            ctx.drawText(textRenderer, t(ACH[id].icon()), treeX + 14, ny + 14,
                    got ? INK : INK_SOFT, false);
            if (got) ctx.drawText(textRenderer, t("✔"), treeX + NODE - 10, ny + 3, MINT, false);
            // nom à côté du nœud : l'arbre reste lisible sans cliquer
            ctx.drawText(textRenderer, t(ACH[id].name()), treeX + NODE + 12, ny + 15,
                    got ? INK : INK_SOFT, false);
        }
        ctx.disableScissor();

        if (achMaxScroll > 0) {
            int sx = achRect[2] - 6, sh = bot - top;
            float frac = sh / (float) (sh + achMaxScroll);
            float thumbH = Math.max(18, sh * frac);
            HarborShaders.rrect(ctx, sx, top, 3, sh, 1.5f, BAR_BG);
            HarborShaders.rrect(ctx, sx, top + (sh - thumbH) * (achScroll / achMaxScroll),
                    3, thumbH, 1.5f, 0x995AE68C);
        }

        // ── panneau de détail (droite) ──
        if (achSelected < 0) return;
        int panX = width - pad - panW, panH = bot - top;
        HarborLayout.panel(ctx, panX, top, panW, panH);
        ctx.draw();

        var a = ACH[achSelected];
        boolean got = ClientAchievements.has(achSelected);
        int tx = panX + 16, ty = top + 14, tw = panW - 32;

        ctx.drawText(textRenderer, t(a.icon()), tx, ty + 1, INK, false);
        ctx.drawText(textRenderer, HarborUi.bold(t(a.name())), tx + 22, ty,
                got ? GOLD : INK, false);
        ty += 13;
        ctx.drawText(textRenderer,
                t(gg.echelon.harbor.game.Achievements.BRANCH_NAMES[a.branch()]),
                tx, ty, INK_SOFT, false);
        ty += 16;
        for (var line : textRenderer.wrapLines(t(a.desc()), tw)) {
            ctx.drawText(textRenderer, line, tx, ty, INK_SOFT, false);
            ty += 10;
        }
        ty += 10;

        ctx.drawText(textRenderer, t("Récompense"), tx, ty, INK, false);
        ty += 12;
        StringBuilder rw = new StringBuilder();
        if (a.keys() > 0) rw.append("📦 ").append(a.keys()).append(" clé")
                .append(a.keys() > 1 ? "s" : "").append("   ");
        if (a.emeralds() > 0) rw.append("💚 ").append(a.emeralds()).append("   ");
        if (a.coinz() > 0) rw.append("⛃ ").append(a.coinz()).append(" CoinZ");
        ctx.drawText(textRenderer, t(rw.length() == 0 ? "—" : rw.toString().trim()),
                tx, ty, GOLD, false);

        // état, en bas du panneau — les succès se débloquent seuls, rien à
        // réclamer : le bouton des quêtes serait un mensonge ici.
        int bh2 = 20, by2 = top + panH - bh2 - 14;
        HarborShaders.rrect(ctx, tx, by2, tw, bh2, bh2 / 2f, got ? 0xFF1E4038 : BAR_BG);
        ctx.draw();
        HarborLayout.label(ctx, textRenderer,
                got ? HarborUi.bold(t("✔ DÉBLOQUÉ")) : t("Verrouillé"),
                tx, by2, tw, bh2, got ? MINT : INK_SOFT);
    }

    /** mélange linéaire de deux RGB (sans alpha). */
    private static int blend(int a, int b, float f) {
        int r = (int) (((a >> 16) & 0xFF) * (1 - f) + ((b >> 16) & 0xFF) * f);
        int g = (int) (((a >> 8) & 0xFF) * (1 - f) + ((b >> 8) & 0xFF) * f);
        int bl = (int) ((a & 0xFF) * (1 - f) + (b & 0xFF) * f);
        return (r << 16) | (g << 8) | bl;
    }

    // ══ ENTRÉES ═══════════════════════════════════════════════════════════

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        for (int[] z : tabZones) {
            if (mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3]) {
                if (tab != z[4]) {
                    tab = z[4];
                    // le bitset des succès n'est poussé que sur demande
                    if (tab == 1) ClientAchievements.request();
                }
                return true;
            }
        }
        for (int[] z : branchZones) {
            if (mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3]) {
                achBranch = z[4];
                achSelected = -1;                 // resélectionné au rendu
                achScroll = achScrollTarget = 0;
                return true;
            }
        }
        for (int[] z : achZones) {
            if (mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3]) {
                achSelected = z[4];
                return true;
            }
        }
        for (int[] z : zones) {
            if (mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3]) {
                selected = z[4];
                return true;
            }
        }
        if (claimZone != null && mx >= claimZone[0] && mx <= claimZone[2]
                && my >= claimZone[1] && my <= claimZone[3]) {
            ClientPlayNetworking.send(new QuestLineActionPayload(
                    QuestLineActionPayload.OP_CLAIM, (byte) claimZone[4]));
            return true;
        }
        if (dailyZone != null && mx >= dailyZone[0] && mx <= dailyZone[2]
                && my >= dailyZone[1] && my <= dailyZone[3]) {
            if (client != null && client.player != null && client.player.networkHandler != null) {
                close();
                client.player.networkHandler.sendChatCommand("daily");
            }
            return true;
        }
        if (closeZone != null && mx >= closeZone[0] && mx <= closeZone[2]
                && my >= closeZone[1] && my <= closeZone[3]) {
            close();
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double hAmount, double vAmount) {
        if (tab == 1) {
            if (achRect != null && mx >= achRect[0] && mx <= achRect[2]
                    && my >= achRect[1] && my <= achRect[3]) {
                achScrollTarget = MathHelper.clamp(achScrollTarget - (float) vAmount * 50f, 0, achMaxScroll);
            }
            return true;
        }
        if (treeRect != null && mx >= treeRect[0] && mx <= treeRect[2]
                && my >= treeRect[1] && my <= treeRect[3]) {
            scrollTarget = MathHelper.clamp(scrollTarget - (float) vAmount * STEP_Y * 0.8f, 0, maxScroll);
            return true;
        }
        return super.mouseScrolled(mx, my, hAmount, vAmount);
    }

    /** icône d'un nœud : id d'item (« ns:path ») dessiné en vrai item 16 px,
     *  sinon texte (repli). L'item raconte l'objectif mieux qu'un emoji. */
    private void icon(DrawContext ctx, String ic, int x, int y) {
        if (ic != null && ic.indexOf(':') >= 0) {
            var item = net.minecraft.registry.Registries.ITEM
                    .get(net.minecraft.util.Identifier.of(ic));
            ctx.drawItem(new net.minecraft.item.ItemStack(item), x, y);
        } else {
            ctx.drawText(textRenderer, t(ic == null ? "?" : ic), x + 2, y + 4, INK, false);
        }
    }

    private static boolean in(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }

    @Override public boolean shouldPause() { return false; }
    @Override public void renderBackground(DrawContext ctx, int mx, int my, float delta) { /* veil peint dans render() */ }
}
