package gg.echelon.harbor.client;

import gg.echelon.harbor.game.Lab;
import gg.echelon.harbor.network.LabActionPayload;
import gg.echelon.harbor.network.LabDataPayload;
import gg.echelon.harbor.network.RaftPreviewPayload;
import gg.echelon.harbor.network.RaftPreviewRequestPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import static gg.echelon.harbor.client.HarborUi.t;
import static gg.echelon.harbor.client.HarborUi.tr;

/**
 * AMÉLIORATIONS DU RADEAU — plein écran, même DA codée que l'arbre de quêtes.
 *
 * <p>Le RADEAU RÉEL du joueur tourne au centre (maillage baké de
 * {@link RaftMiniature}), et les dix pistes d'amélioration l'entourent en
 * couronne. Le rapport est immédiat : chaque nœud améliore l'objet au milieu.
 * L'ancien labo présentait les mêmes pistes en liste, sans jamais montrer ce
 * qu'on améliorait.</p>
 *
 * <p>Aucun système d'amélioration n'a été inventé : ce sont les pistes du
 * laboratoire ({@link Lab}), avec leurs coûts et leurs durées existants. Cet
 * écran est une autre porte d'entrée, pas une seconde économie.</p>
 */
public class RaftUpgradeScreen extends Screen {

    private static final int VEIL      = 0xF0081512;
    private static final int NODE_BODY = 0xFF14302A;
    private static final int NODE_DIM  = 0xFF0E241F;
    private static final int EDGE      = 0xFF3E7A68;
    private static final int LINK      = 0x553E7A68;
    private static final int LINK_ON   = 0xAA5AE68C;
    private static final int INK       = 0xFFCFF5E4;
    private static final int INK_SOFT  = 0xB3CFF5E4;
    private static final int GOLD      = 0xFFF2B33D;
    private static final int MINT      = 0xFF5AE68C;
    private static final int BAR_BG    = 0x6605100D;

    private static final int NODE = 34;

    private LabDataPayload data;
    private RaftMiniature.View view;
    private int selected = Lab.T_BORDER;      // la bordure est la demande n°1
    private final ItemStack[] icon = new ItemStack[Lab.TRACKS];

    private final int[][] nodeZone = new int[Lab.TRACKS][4];
    private int[] buyZone, rushZone, closeZone;

    // ── onglets ──────────────────────────────────────────────────────────
    // Le laboratoire montrait EXACTEMENT ces pistes dans une autre DA. Plutôt
    // que d'entretenir deux écrans pour un même contenu, l'armement le rejoint
    // ici en second onglet et /labo ouvre cet écran.
    private static final String[] TABS = {"RADEAU", "ARMEMENT"};
    private int tab = 0;
    private final java.util.List<int[]> tabZones = new java.util.ArrayList<>();
    private final java.util.List<int[]> armZones = new java.util.ArrayList<>();
    private final java.util.List<int[]> specZones = new java.util.ArrayList<>();
    /** le choix de spécialisation est DÉFINITIF : on exige un second clic. */
    private int pendingSpec = -1;

    private float yaw = RaftMiniature.START_YAW, pitch = RaftMiniature.START_PITCH;
    private boolean dragging;
    private double lastMx, lastMy;
    private long lastPreview;
    private final long openedAt = Util.getMeasuringTimeMs();

    public RaftUpgradeScreen(LabDataPayload data) {
        super(Text.translatable("harbor.ui.raftup.title"));
        this.data = data;
    }

    public void update(LabDataPayload d) { this.data = d; }

    public void updatePreview(RaftPreviewPayload p) {
        view = RaftMiniature.build(p.status(), p.total(), p.rel(), p.stateIds(), view);
    }

    @Override public boolean shouldPause() { return false; }
    @Override public void renderBackground(DrawContext ctx, int mx, int my, float delta) { }

    @Override
    protected void init() {
        if (icon[0] == null) {
            icon[Lab.T_DRIFT]   = new ItemStack(Items.BARREL);
            icon[Lab.T_BORDER]  = new ItemStack(Items.MAP);
            icon[Lab.T_LOOT]    = new ItemStack(Items.GOLD_INGOT);
            icon[Lab.T_HARPOON] = new ItemStack(gg.echelon.harbor.HarborBlocks.HARPOON);
            icon[Lab.T_DOUBLE]  = new ItemStack(Items.EMERALD);
            icon[Lab.T_LEARN]   = new ItemStack(Items.ENCHANTED_BOOK);
            icon[Lab.T_CANTEEN] = new ItemStack(gg.echelon.harbor.HarborBlocks.CANTEEN);
            icon[Lab.T_LUNGS]   = new ItemStack(gg.echelon.harbor.HarborBlocks.DIVING_HELMET);
            icon[Lab.T_TRADE]   = new ItemStack(Items.GOLD_NUGGET);
            icon[Lab.T_STEWARD] = new ItemStack(Items.CHEST);
        }
    }

    /** le maillage 3D détient des ressources GPU : il doit être libéré. */
    @Override
    public void removed() {
        if (view != null) { view.close(); view = null; }
        super.removed();
    }

    // ══ RENDU ═════════════════════════════════════════════════════════════

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        long now = Util.getMeasuringTimeMs();
        if (now - lastPreview > 2000) {                // géométrie du radeau
            lastPreview = now;
            ClientPlayNetworking.send(RaftPreviewRequestPayload.INSTANCE);
            ClientPlayNetworking.send(new LabActionPayload(LabActionPayload.OP_REFRESH, (byte) 0));
        }

        ctx.fill(0, 0, width, height, VEIL);
        buyZone = rushZone = closeZone = null;
        tabZones.clear();
        armZones.clear();
        specZones.clear();

        int pad = Math.max(16, width / 40);
        ctx.drawText(textRenderer, HarborUi.big(tr("harbor.ui.raftup.title")), pad, pad, INK, false);
        ctx.drawText(textRenderer, t(tr("harbor.ui.raftup.desc")), pad, pad + 14, INK_SOFT, false);

        int cx = width - pad - 18, cyy = pad - 2, bh = 16;
        boolean chov = in(mouseX, mouseY, cx, cyy, 18, bh);
        HarborShaders.rrect(ctx, cx, cyy, 18, bh, bh / 2f, chov ? 0xFF6B2B24 : NODE_BODY);
        closeZone = new int[]{cx, cyy, cx + 18, cyy + bh};
        ctx.draw();
        HarborLayout.label(ctx, textRenderer, t("✕"), cx, cyy, 18, bh, INK);

        // ── bandeau BORDURE : la vraie valeur, lue sur le monde ──
        // Pas de reconstitution à partir des bonus : la worldborder est déjà
        // synchronisée au client, donc on affiche la mesure, pas une estimation.
        if (client != null && client.world != null) {
            long size = Math.round(client.world.getWorldBorder().getSize());
            ctx.drawText(textRenderer,
                    t("🧱 Bordure actuelle : " + size + " blocs"), pad, pad + 28, GOLD, false);
        }

        // ── onglets RADEAU | ARMEMENT ──
        int tabY = pad + 42, tabH = 17, tbx = pad;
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

        int top = tabY + tabH + 12, bot = height - pad;
        if (tab == 1) {
            renderArmament(ctx, mouseX, mouseY, pad, top, bot);
            super.render(ctx, mouseX, mouseY, delta);
            return;
        }
        int panW = Math.min(300, width * 2 / 5);
        int panX = width - pad - panW;

        // ══ SCÈNE : radeau au centre, couronne d'améliorations autour ══
        int stageX = pad, stageW = panX - 12 - pad;
        int ccx = stageX + stageW / 2, ccy = top + (bot - top) / 2;
        float ring = Math.min(stageW, bot - top) * 0.40f;

        int[] lv = data == null ? new int[Lab.TRACKS] : data.levels();
        int active = data == null ? -1 : data.activeTrack();

        // liens centre → nœud, allumés selon le niveau atteint
        for (int i = 0; i < Lab.TRACKS; i++) {
            double ang = Math.toRadians(-90 + i * (360.0 / Lab.TRACKS));
            int nx = (int) (ccx + Math.cos(ang) * ring) - NODE / 2;
            int ny = (int) (ccy + Math.sin(ang) * ring) - NODE / 2;
            int level = lv.length > i ? lv[i] : 0;
            ctx.fill((int) (ccx + Math.cos(ang) * ring * 0.42) - 1,
                    (int) (ccy + Math.sin(ang) * ring * 0.42) - 1,
                    nx + NODE / 2 + 1, ny + NODE / 2 + 1,
                    level > 0 ? LINK_ON : LINK);
            set(nodeZone[i], nx, ny, NODE, NODE);
        }
        ctx.draw();

        // le radeau : dessiné AVANT les nœuds pour qu'ils restent lisibles
        int rw = (int) (ring * 1.25f), rh = (int) (ring * 1.15f);
        if (view != null && !view.isEmpty()) {
            RaftMiniature.render(ctx, ccx - rw / 2, ccy - rh / 2, rw, rh, view, yaw, pitch, 1.0f);
        } else {
            HarborLayout.label(ctx, textRenderer, t(tr("harbor.ui.raftup.loading")),
                    ccx - rw / 2, ccy - 6, rw, 12, INK_SOFT);
        }

        // nœuds
        for (int i = 0; i < Lab.TRACKS; i++) {
            int[] z = nodeZone[i];
            int level = lv.length > i ? lv[i] : 0;
            boolean max = level >= Lab.MAX_LEVEL, sel = i == selected, busy = i == active;
            HarborShaders.rrect(ctx, z[0] + 2, z[1] + 3, NODE, NODE, 10f, 0x8C05100D);
            HarborShaders.rrect(ctx, z[0], z[1], NODE, NODE, 10f, level > 0 ? NODE_BODY : NODE_DIM);
            int edge = sel ? MINT : (busy ? GOLD : (max ? GOLD : EDGE));
            HarborShaders.outline(ctx, z[0], z[1], NODE, NODE, 10f, sel ? 2.6f : 1.6f, edge);
            // pastilles de niveau sous le nœud : 5 points, lisible sans texte
            for (int k = 0; k < Lab.MAX_LEVEL; k++) {
                float px = z[0] + 4 + k * ((NODE - 8) / (float) (Lab.MAX_LEVEL - 1));
                HarborShaders.rrect(ctx, px, z[1] + NODE + 4, 3, 3, 1.5f,
                        k < level ? (max ? GOLD : MINT) : BAR_BG);
            }
        }
        ctx.draw();
        for (int i = 0; i < Lab.TRACKS; i++) {
            int[] z = nodeZone[i];
            if (icon[i] != null) ctx.drawItem(icon[i], z[0] + (NODE - 16) / 2, z[1] + (NODE - 16) / 2);
        }

        // ══ PANNEAU DE DÉTAIL ══
        int panH = bot - top;
        HarborLayout.panel(ctx, panX, top, panW, panH);
        ctx.draw();

        int tx = panX + 16, ty = top + 14, tw = panW - 32;
        int level = lv.length > selected ? lv[selected] : 0;
        boolean max = level >= Lab.MAX_LEVEL;

        if (icon[selected] != null) ctx.drawItem(icon[selected], tx, ty - 4);
        ctx.drawText(textRenderer, HarborUi.bold(t(tr("harbor.ui.labo.track" + selected))),
                tx + 22, ty, INK, false);
        ty += 14;
        ctx.drawText(textRenderer, t("Niveau " + level + " / " + Lab.MAX_LEVEL),
                tx, ty, max ? GOLD : INK_SOFT, false);
        ty += 14;
        for (var line : textRenderer.wrapLines(t(tr("harbor.ui.labo.tdesc" + selected)), tw)) {
            ctx.drawText(textRenderer, line, tx, ty, INK_SOFT, false);
            ty += 10;
        }
        ty += 8;

        // effet actuel → suivant, chiffré : sans ça on achète à l'aveugle
        String eff = effect(selected, level);
        String nxt = max ? null : effect(selected, level + 1);
        ctx.drawText(textRenderer, t("Effet"), tx, ty, INK, false);
        ty += 12;
        ctx.drawText(textRenderer, t(nxt == null ? eff : eff + "  →  " + nxt),
                tx, ty, nxt == null ? GOLD : MINT, false);
        ty += 20;

        long remaining = data == null ? 0 : data.remainingMs();
        boolean busySelf = active == selected && remaining > 0;
        boolean busyOther = active >= 0 && active != selected && remaining > 0;

        int bwd = tw, bh2 = 20, by2 = top + panH - bh2 - 14;
        if (max) {
            HarborShaders.rrect(ctx, tx, by2, bwd, bh2, bh2 / 2f, NODE_DIM);
            ctx.draw();
            HarborLayout.label(ctx, textRenderer, t(tr("harbor.ui.labo.max")), tx, by2, bwd, bh2, GOLD);
        } else if (busySelf) {
            // recherche en cours : jauge + « terminer maintenant »
            long totalMs = Lab.DURATIONS_MIN[Math.min(level, Lab.DURATIONS_MIN.length - 1)] * 60_000L;
            float f = 1f - MathHelper.clamp(remaining / (float) Math.max(1, totalMs), 0f, 1f);
            HarborShaders.rrect(ctx, tx, by2 - 22, bwd, 8, 4f, BAR_BG);
            if (f > 0) HarborShaders.rrect(ctx, tx, by2 - 22, bwd * f, 8, 4f, MINT);
            boolean hov = in(mouseX, mouseY, tx, by2, bwd, bh2);
            HarborShaders.rrect(ctx, tx, by2, bwd, bh2, bh2 / 2f, hov ? 0xFFFFD060 : GOLD);
            rushZone = new int[]{tx, by2, tx + bwd, by2 + bh2};
            ctx.draw();
            ctx.drawText(textRenderer, t(mmss(remaining) + " restant"), tx, by2 - 34, INK_SOFT, false);
            HarborLayout.label(ctx, textRenderer,
                    HarborUi.bold(t(tr("harbor.ui.labo.finish") + " — "
                            + Lab.finishNowCost(remaining) + " CoinZ")),
                    tx, by2, bwd, bh2, 0xFF3A2410);
        } else if (busyOther) {
            HarborShaders.rrect(ctx, tx, by2, bwd, bh2, bh2 / 2f, BAR_BG);
            ctx.draw();
            HarborLayout.label(ctx, textRenderer, t(tr("harbor.ui.labo.busy")),
                    tx, by2, bwd, bh2, INK_SOFT);
        } else {
            long cost = Lab.COSTS[Math.min(level, Lab.COSTS.length - 1)];
            boolean afford = data != null && data.balance() >= cost;
            boolean hov = in(mouseX, mouseY, tx, by2, bwd, bh2);
            HarborShaders.rrect(ctx, tx, by2 + 2, bwd, bh2, bh2 / 2f, 0xFF6E4A12);
            HarborShaders.rrect(ctx, tx, by2 + (hov && afford ? 1 : 0), bwd, bh2, bh2 / 2f,
                    afford ? (hov ? 0xFFFFD060 : GOLD) : 0xFF4A4436);
            if (afford) buyZone = new int[]{tx, by2, tx + bwd, by2 + bh2};
            ctx.draw();
            ctx.drawText(textRenderer,
                    t("⛃ " + cost + " Or   ·   "
                            + Lab.DURATIONS_MIN[Math.min(level, Lab.DURATIONS_MIN.length - 1)] + " min"),
                    tx, by2 - 14, afford ? INK_SOFT : 0xFFCC7A6E, false);
            HarborLayout.label(ctx, textRenderer,
                    HarborUi.bold(t(tr("harbor.ui.labo.research"))), tx, by2, bwd, bh2, 0xFF3A2410);
        }

        // solde, en pied de panneau
        if (data != null) {
            ctx.drawText(textRenderer, t("⛃ " + data.balance() + "     ◆ " + data.premiumBalance()),
                    tx, top + panH - 12, INK_SOFT, false);
        }

        super.render(ctx, mouseX, mouseY, delta);
    }

    // ══ ONGLET ARMEMENT ═══════════════════════════════════════════════════

    /** deux colonnes — HARPON à gauche, HARPON-FUSIL à droite. */
    private void renderArmament(DrawContext ctx, int mouseX, int mouseY, int pad, int top, int bot) {
        int[] arm = data == null ? new int[Lab.ARM_TRACKS] : data.arm();
        if (arm == null || arm.length < Lab.ARM_TRACKS) arm = new int[Lab.ARM_TRACKS];
        long balance = data == null ? 0 : data.balance();

        int colW = (width - pad * 2 - 16) / 2;
        for (int side = 0; side < 2; side++) {          // 0 = main, 1 = fusil
            boolean gun = side == 1;
            int x = pad + side * (colW + 16);
            HarborLayout.panel(ctx, x, top, colW, bot - top);
            ctx.draw();

            int tx = x + 16, ty = top + 14, tw = colW - 32;
            ctx.drawText(textRenderer, HarborUi.bold(t(tr(gun ? "harbor.ui.labo.arm.gun"
                    : "harbor.ui.labo.arm.hand"))), tx, ty, INK, false);
            ty += 20;

            int t1 = gun ? Lab.A_MAG : Lab.A_SHARP, t2 = gun ? Lab.A_PROP : Lab.A_REACH;
            for (int trk : new int[]{t1, t2}) {
                int lv = MathHelper.clamp(arm[trk], 0, Lab.ARM_MAX);
                boolean max = lv >= Lab.ARM_MAX;
                ctx.drawText(textRenderer, t(tr("harbor.ui.labo.arm.t" + trk)), tx, ty, INK, false);
                // pastilles de rang, alignées à droite du titre
                for (int k = 0; k < Lab.ARM_MAX; k++) {
                    HarborShaders.rrect(ctx, tx + tw - 10 - (Lab.ARM_MAX - k) * 8, ty + 1, 5, 5, 2.5f,
                            k < lv ? (max ? GOLD : MINT) : BAR_BG);
                }
                ctx.draw();
                ctx.drawText(textRenderer, t(armEffect(trk, lv)
                                + (max ? "" : "  →  " + armEffect(trk, lv + 1))),
                        tx, ty + 12, max ? GOLD : INK_SOFT, false);

                int bw = 74, bh = 16, bx = tx + tw - bw, by = ty + 24;
                if (max) {
                    HarborShaders.rrect(ctx, bx, by, bw, bh, bh / 2f, NODE_DIM);
                    ctx.draw();
                    HarborLayout.label(ctx, textRenderer, t(tr("harbor.ui.labo.arm.rankmax")),
                            bx, by, bw, bh, GOLD);
                } else {
                    long cost = Lab.ARM_COSTS[trk][Math.min(lv, Lab.ARM_COSTS[trk].length - 1)];
                    boolean afford = balance >= cost;
                    boolean hov = in(mouseX, mouseY, bx, by, bw, bh);
                    HarborShaders.rrect(ctx, bx, by, bw, bh, bh / 2f,
                            afford ? (hov ? 0xFFFFD060 : GOLD) : 0xFF4A4436);
                    if (afford) armZones.add(new int[]{bx, by, bx + bw, by + bh, trk});
                    ctx.draw();
                    ctx.drawText(textRenderer, t("⛃ " + cost), tx, by + 4,
                            afford ? INK_SOFT : 0xFFCC7A6E, false);
                    HarborLayout.label(ctx, textRenderer, HarborUi.bold(t("AMÉLIORER")),
                            bx, by, bw, bh, 0xFF3A2410);
                }
                ty += 48;
            }

            // ── spécialisation : deux voies exclusives, choix définitif ──
            ty += 6;
            int chosen = data == null ? Lab.SPEC_NONE : (gun ? data.specGun() : data.specHand());
            boolean unlocked = arm[t1] >= Lab.ARM_MAX && arm[t2] >= Lab.ARM_MAX;
            ctx.drawText(textRenderer, HarborUi.bold(t("SPÉCIALISATION")), tx, ty, INK, false);
            ty += 12;
            if (!unlocked && chosen == Lab.SPEC_NONE) {
                ctx.drawText(textRenderer, t(tr("harbor.ui.labo.arm.locked")), tx, ty, INK_SOFT, false);
            }
            ty += 12;
            for (int k = 0; k < 2; k++) {
                int code = gun ? 2 + k : k;             // s0/s1 main, s2/s3 fusil
                int want = k == 0 ? Lab.SPEC_A : Lab.SPEC_B;
                boolean isChosen = chosen == want;
                boolean pickable = unlocked && chosen == Lab.SPEC_NONE;
                int ch = 34;
                HarborShaders.rrect(ctx, tx, ty, tw, ch, 9f, isChosen ? NODE_BODY : NODE_DIM);
                HarborShaders.outline(ctx, tx, ty, tw, ch, 9f, isChosen ? 2.4f : 1.2f,
                        isChosen ? GOLD : (pickable ? EDGE : 0x333E7A68));
                if (pickable) specZones.add(new int[]{tx, ty, tx + tw, ty + ch, code});
                ctx.draw();
                ctx.drawText(textRenderer, HarborUi.bold(t(tr("harbor.ui.labo.arm.s" + code))),
                        tx + 8, ty + 6, isChosen ? GOLD : (pickable ? INK : INK_SOFT), false);
                ctx.drawText(textRenderer, t(tr("harbor.ui.labo.arm.sd" + code)),
                        tx + 8, ty + 19, INK_SOFT, false);
                if (isChosen) {
                    ctx.drawText(textRenderer, t(tr("harbor.ui.labo.arm.chosen")),
                            tx + tw - 8 - textRenderer.getWidth(t(tr("harbor.ui.labo.arm.chosen"))),
                            ty + 6, GOLD, false);
                } else if (pendingSpec == code) {
                    ctx.drawText(textRenderer, t(tr("harbor.ui.labo.arm.confirm")),
                            tx + 8, ty + 30, 0xFFFFB4A0, false);
                }
                ty += ch + 8;
            }
            if (unlocked && chosen == Lab.SPEC_NONE) {
                ctx.drawText(textRenderer,
                        t("⛃ " + (gun ? Lab.SPEC_COST_GUN : Lab.SPEC_COST_HAND)), tx, ty, INK_SOFT, false);
            }
        }

        if (data != null) {
            ctx.drawText(textRenderer, t("⛃ " + data.balance() + "     ◆ " + data.premiumBalance()),
                    pad, bot - 10, INK_SOFT, false);
        }
    }

    /** effet chiffré d'une piste d'armement (indices 0..ARM_MAX). */
    private static String armEffect(int track, int lv) {
        int i = MathHelper.clamp(lv, 0, Lab.ARM_MAX);
        return switch (track) {
            case Lab.A_SHARP -> Lab.HAND_CD[i] + " ticks de délai";
            case Lab.A_REACH -> "portée " + fmtD(Lab.HAND_RANGE[i]) + " · grappin " + fmtD(Lab.HAND_GRAB[i]);
            case Lab.A_MAG   -> Lab.GUN_SALVO[i] + " tir" + (Lab.GUN_SALVO[i] > 1 ? "s" : "") + " par salve";
            default          -> "portée " + fmtD(Lab.GUN_RANGE[i]) + " · grappin " + fmtD(Lab.GUN_GRAB[i]);
        };
    }

    private static String fmtD(double v) {
        return v == Math.floor(v) ? String.valueOf((long) v)
                : String.format(java.util.Locale.ROOT, "%.1f", v);
    }

    /** valeur chiffrée d'une piste à un niveau donné — jamais un adjectif. */
    private static String effect(int track, int lv) {
        int i = MathHelper.clamp(lv, 0, Lab.MAX_LEVEL);
        return switch (track) {
            case Lab.T_DRIFT   -> "×" + fmt(Lab.DRIFT_MUL[i]) + " débris";
            case Lab.T_BORDER  -> "+" + Lab.BORDER_BONUS[i] + " blocs";
            case Lab.T_LOOT    -> "+" + Math.round(Lab.LOOT_BONUS[i] * 100) + " % butin";
            case Lab.T_HARPOON -> "×" + fmt(Lab.PULL_MUL[i]) + " traction";
            case Lab.T_DOUBLE  -> Math.round(Lab.DOUBLE_CHANCE[i] * 100) + " % double";
            case Lab.T_LEARN   -> "×" + fmt(Lab.XP_MUL[i]) + " XP métier";
            case Lab.T_CANTEEN -> "×" + fmt(Lab.THIRST_MUL[i]) + " soif";
            case Lab.T_LUNGS   -> "+" + Lab.LUNGS_DEPTH[i] + " m de plongée";
            case Lab.T_TRADE   -> "×" + fmt(Lab.SELL_MUL[i]) + " prix de vente";
            case Lab.T_STEWARD -> "×" + fmt(Lab.KIT_CD_MUL[i]) + " délai de kit";
            default -> "—";
        };
    }

    private static String fmt(float v) { return String.format(java.util.Locale.ROOT, "%.2f", v); }

    private static String mmss(long ms) {
        long s = Math.max(0, ms / 1000);
        return (s / 60) + " min " + String.format(java.util.Locale.ROOT, "%02d", s % 60) + " s";
    }

    // ══ ENTRÉES ═══════════════════════════════════════════════════════════

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        for (int[] z : tabZones) {
            if (mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3]) {
                tab = z[4];
                pendingSpec = -1;
                return true;
            }
        }
        for (int[] z : armZones) {
            if (mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3]) {
                ClientPlayNetworking.send(new LabActionPayload(
                        LabActionPayload.OP_ARM_BUY, (byte) z[4]));
                return true;
            }
        }
        for (int[] z : specZones) {
            if (mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3]) {
                // choix DÉFINITIF côté serveur : premier clic = armement,
                // second clic = envoi. Un achat irréversible ne doit jamais
                // partir sur un clic distrait.
                if (pendingSpec != z[4]) { pendingSpec = z[4]; return true; }
                pendingSpec = -1;
                ClientPlayNetworking.send(new LabActionPayload(
                        LabActionPayload.OP_ARM_SPEC, (byte) z[4]));
                return true;
            }
        }
        if (tab == 1) return super.mouseClicked(mx, my, button);
        for (int i = 0; i < Lab.TRACKS; i++) {
            int[] z = nodeZone[i];
            if (mx >= z[0] && mx <= z[0] + z[2] && my >= z[1] && my <= z[1] + z[3]) {
                selected = i;
                return true;
            }
        }
        if (hit(buyZone, mx, my)) {
            ClientPlayNetworking.send(new LabActionPayload(LabActionPayload.OP_START, (byte) selected));
            return true;
        }
        if (hit(rushZone, mx, my)) {
            ClientPlayNetworking.send(new LabActionPayload(LabActionPayload.OP_FINISH_NOW, (byte) selected));
            return true;
        }
        if (hit(closeZone, mx, my)) { close(); return true; }
        // ailleurs : on fait tourner le radeau
        dragging = true;
        lastMx = mx;
        lastMy = my;
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (dragging) {
            yaw += (float) (mx - lastMx);
            pitch = MathHelper.clamp(pitch + (float) (my - lastMy) * 0.5f, -20f, 80f);
            lastMx = mx;
            lastMy = my;
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        dragging = false;
        return super.mouseReleased(mx, my, button);
    }

    private static void set(int[] z, int x, int y, int w, int h) {
        z[0] = x; z[1] = y; z[2] = w; z[3] = h;
    }

    private static boolean hit(int[] z, double mx, double my) {
        return z != null && mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3];
    }

    private static boolean in(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }
}
