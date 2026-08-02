package gg.echelon.harbor.client;

import gg.echelon.harbor.game.Research;
import gg.echelon.harbor.network.ResearchActionPayload;
import gg.echelon.harbor.network.ResearchDataPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.List;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * ARBRE DE RECHERCHE (Phase 5) — dossier plein écran DA Harbor (patron
 * {@link VoyagesScreen}). 5 COLONNES = les branches-métier, chacune une LIGNE de
 * nœuds débloquables de haut en bas, DÉFILABLE (offset commun aux colonnes). Les
 * métadonnées viennent de la table statique {@link Research#BRANCHES} (même JVM) ;
 * le payload n'apporte que l'ÉTAT. En pied : le NORTH-STAR du prochain prestige.
 */
public class ResearchScreen extends Screen {

    private static final int W = 588, H = 366;

    // ── tokens de rendu (charte Harbor) ────────────────────────────────────
    private static final int TXT = HarborLayout.CREAM;
    private static final int TXT2 = HarborLayout.PALE;
    private static final int TXT3 = HarborLayout.SUBTLE;
    /** teinte propre aux Points de Recherche (menthe). */
    private static final int PR_COL = 0xFF8FE8D8;
    /** fond de la pastille PR (teal assombri). */
    private static final int PR_BG = 0x4D124A3E;
    /** accent d'un nœud encore VERROUILLÉ (ardoise éteinte). */
    private static final int LOCKED = 0x552A3A42;
    /** hauteur d'un nœud de recherche (la seule hauteur de ligne de l'écran). */
    private static final int NODE_H = 46;
    /** hauteur de la barre NORTH-STAR de pied. */
    private static final int NS_H = 20;

    private ResearchDataPayload data;
    private long openedAt;
    private boolean captured;

    /** {x,y,w,h, branche} du nœud « suivant » cliquable de chaque colonne. */
    private final List<int[]> buyZones = new ArrayList<>();

    // défilement commun des colonnes (px), lissé
    private float scroll, scrollTarget;
    private int contentH, viewH;

    public ResearchScreen(ResearchDataPayload data) {
        super(Text.translatable("harbor.ui.research.title"));
        this.data = data;
    }

    public void update(ResearchDataPayload d) { this.data = d; }

    private int px() { return width / 2 - W / 2; }
    /** le dossier descend du demi-débord réservé au mot-symbole Harbor. */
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
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) { /* peint dans render() */ }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 260f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);
        int x = px(), y = py() + (int) ((1 - open) * 26);

        // DA MÉTAL commune aux écrans de bloc (cf. MachineSkin) : cadre
        // machine_back en structure, languettes métal, plaques d'ombre.
        MachineSkin.folder(ctx, textRenderer, x, y, W, H,
                new String[]{tr("harbor.ui.research.tab")}, 0, mouseX, mouseY);
        int bodyY = HarborUi.bodyY(y);

        int pad = HarborLayout.PAD;
        int contentW = W - 2 * pad;

        // titre + soldes (CoinZ puis PR, pastilles chaînées en haut-droite)
        HarborLayout.title(ctx, textRenderer, x + pad, HarborLayout.titleY(bodyY),
                tr("harbor.ui.research.headline"), contentW - 240, CREAM);
        int rightX = x + W - pad;
        int used = HarborLayout.badge(ctx, textRenderer,
                "⛃ " + gg.echelon.harbor.game.Gold.format(data.coinz()),
                rightX, bodyY + 10, 17, HarborLayout.GOLD);
        String pr = "✦ " + data.pr() + " PR";
        int pw = textRenderer.getWidth(t(pr)) + 20;
        int pbx = rightX - used - HarborLayout.GAP - pw;
        HarborShaders.rrect(ctx, pbx, bodyY + 10, pw, 17, 8.5f, PR_BG);
        HarborLayout.label(ctx, textRenderer, t(pr), pbx, bodyY + 10, pw, 17, PR_COL);

        int top = HarborLayout.contentY(bodyY);
        int nsY = y + H - 14 - NS_H;
        renderColumns(ctx, x + pad, top, nsY - HarborLayout.GAP, contentW, mouseX, mouseY);
        renderNorthStar(ctx, x + pad, nsY, contentW);

        super.render(ctx, mouseX, mouseY, delta);
        MachineSkin.wordmark(ctx, x, y, W);   // EN DERNIER (règle projet)
    }

    // ══ colonnes / nœuds (défilables) ════════════════════════════════════
    private void renderColumns(DrawContext ctx, int gx, int top, int bottom, int totalW,
                               int mouseX, int mouseY) {
        buyZones.clear();
        int n = Research.BRANCH_COUNT, gut = HarborLayout.GAP;
        int colW = HarborLayout.colW(totalW, gut, n);
        // les en-têtes de branche occupent la première bande sous le titre ;
        // les nœuds démarrent en dessous.
        int listY = top + 22;
        viewH = Math.max(0, bottom - listY);

        int pitch = NODE_H + HarborLayout.GAP;
        int maxNodes = 0;
        for (int b = 0; b < n; b++) maxNodes = Math.max(maxNodes, Research.BRANCHES[b].length);
        contentH = Math.max(0, maxNodes * pitch - HarborLayout.GAP);

        // défilement lissé + clamp (patron WikiScreen)
        int maxScroll = Math.max(0, contentH - viewH);
        scrollTarget = MathHelper.clamp(scrollTarget, 0, maxScroll);
        scroll += (scrollTarget - scroll) * 0.35f;
        if (Math.abs(scrollTarget - scroll) < 0.5f) scroll = scrollTarget;
        int off = (int) scroll;

        for (int b = 0; b < n; b++) {
            int cx = HarborLayout.colX(gx, totalW, gut, n, b);
            Research.Branch meta = Research.BRANCH_META[b];
            int accent = meta.color();

            // en-tête de branche
            HarborShaders.rrect(ctx, cx, top, colW, 16, 5, (accent & 0x66FFFFFF));
            ctx.drawText(textRenderer, t(clip(meta.icon() + " "
                            + tr("harbor.research.branch." + meta.id()), colW - 12)),
                    cx + 6, top + 4, TXT, false);

            Research.Node[] line = Research.BRANCHES[b];
            int unlocked = b < data.unlocked().length ? data.unlocked()[b] : 0;

            ctx.enableScissor(cx - 2, listY, cx + colW + 2, bottom);
            for (int i = 0; i < line.length; i++) {
                Research.Node node = line[i];
                int ny = listY - off + i * pitch;
                if (ny + NODE_H < listY || ny > bottom) continue;
                boolean done = i < unlocked;
                boolean next = i == unlocked;
                boolean hover = HarborLayout.hit(mouseX, mouseY, cx, ny, colW, NODE_H)
                        && mouseY >= listY && mouseY <= bottom;

                // fond de ligne du kit : acquis = « sélectionné », survol du kit
                HarborLayout.rowBg(ctx, cx, ny, colW, NODE_H, done, hover && next);
                HarborShaders.rrect(ctx, cx + 5, ny + 5, 3, NODE_H - 10, 2,
                        done ? HarborLayout.GREEN : next ? accent : LOCKED);

                // nom du nœud (tronqué à la colonne)
                ctx.drawText(textRenderer, t(clip(tr(node.nameKey()), colW - 18)), cx + 12, ny + 6,
                        done ? TXT : next ? CREAM : TXT3, false);

                if (done) {
                    ctx.drawText(textRenderer, t(clip("✓ " + tr("harbor.ui.research.active"), colW - 18)),
                            cx + 12, ny + 20, HarborLayout.GREEN, false);
                } else if (next) {
                    // coût sur deux lignes courtes
                    boolean okPr = data.pr() >= node.prCost();
                    ctx.drawText(textRenderer, t("✦ " + node.prCost() + " PR"),
                            cx + 12, ny + 19, okPr ? PR_COL : RED, false);
                    ctx.drawText(textRenderer, t(clip(costExtra(node), colW - 18)),
                            cx + 12, ny + 31, TXT2, false);
                    HarborShaders.outline(ctx, cx, ny, colW, NODE_H, 9, 1.1f,
                            hover ? CREAM : (accent & 0xAAFFFFFF));
                    // hit-test seulement si le nœud est ENTIÈREMENT dans la fenêtre
                    if (ny >= listY && ny + NODE_H <= bottom)
                        buyZones.add(new int[]{cx, ny, colW, NODE_H, b});
                } else {
                    ctx.drawText(textRenderer, t(clip("🔒 " + tr("harbor.ui.research.locked"), colW - 18)),
                            cx + 12, ny + 20, TXT3, false);
                }
            }
            ctx.disableScissor();
        }

        HarborLayout.scrollbar(ctx, gx + totalW + 4, listY, viewH, contentH, viewH, off);
    }

    /** ligne de coûts secondaires (CoinZ / émeraude / echelonium / réputation). */
    private String costExtra(Research.Node n) {
        StringBuilder b = new StringBuilder();
        if (n.coinz() > 0) b.append(gg.echelon.harbor.game.Gold.format(n.coinz())).append("⛃ ");
        if (n.emerald() > 0) b.append(n.emerald()).append("❇ ");
        if (n.echelonium() > 0) b.append(n.echelonium()).append("✦e ");
        if (n.repGate() >= 0) b.append("⚑").append(n.repTier());
        return b.length() == 0 ? tr("harbor.ui.research.free") : b.toString().trim();
    }

    // ══ NORTH-STAR : prochain palier de prestige ═══════════════════════════
    private void renderNorthStar(DrawContext ctx, int bx, int by, int bw) {
        HarborShaders.rrect(ctx, bx, by, bw, NS_H, 9, HarborLayout.PANEL_BG);
        HarborShaders.embossInset(ctx, bx, by, bw, NS_H, 9);
        String stars = "★".repeat(Math.min(10, data.prestigeStars()));
        String label = tr("harbor.ui.research.northstar",
                data.unlockedTotal(), data.needNodes(), data.repBest(), data.needRep());
        int reserved = 20;
        String tag = null;
        if (data.prestigeReady()) {
            tag = tr("harbor.ui.research.prestige_ready");
            reserved = textRenderer.getWidth(t(tag)) + 34;
        }
        HarborLayout.left(ctx, textRenderer,
                t(clip((stars.isEmpty() ? "" : "§6" + stars + "  ") + label, bw - 20 - reserved)),
                bx + 12, by, NS_H, data.prestigeReady() ? HarborLayout.GREEN : TXT2);
        if (tag != null)
            HarborLayout.badge(ctx, textRenderer, tag, bx + bw - 8, by + 3, 14, HarborLayout.GREEN);
    }

    private String clip(String s, int maxW) {
        if (maxW <= 0) return "";
        if (textRenderer.getWidth(t(s)) <= maxW) return s;
        while (s.length() > 1 && textRenderer.getWidth(t(s + "…")) > maxW) s = s.substring(0, s.length() - 1);
        return s + "…";
    }

    // ══ interactions ═══════════════════════════════════════════════════════
    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        for (int[] z : buyZones) {
            if (HarborLayout.hit(mx, my, z[0], z[1], z[2], z[3])) {
                ClientPlayNetworking.send(new ResearchActionPayload((byte) 1, z[4]));
                sfx(gg.echelon.harbor.HarborSounds.UI_REWARD, 1.1f);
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
