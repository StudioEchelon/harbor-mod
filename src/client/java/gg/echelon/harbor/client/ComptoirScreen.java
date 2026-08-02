package gg.echelon.harbor.client;

import gg.echelon.harbor.game.Gold;
import gg.echelon.harbor.game.Reputation;
import gg.echelon.harbor.network.ComptoirActionPayload;
import gg.echelon.harbor.network.ComptoirDataPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * COMPTOIR (Phase 3) — DA MÉTAL commune aux écrans de bloc ({@link MachineSkin})
 * à DEUX ONGLETS. Aucun asset dédié « comptoir » dans la direction — le cadre
 * générique métal, pas le dossier « timbre ». Onglets :
 * <ul>
 *   <li>CARGO : le butin lourd porté (nombre + valeur estimée) et le bouton de
 *       dépôt, gaté par la présence d'un terminal HarborOS ;</li>
 *   <li>FACTIONS (fusion de {@code /reputation}) : les 3 maisons en cartes
 *       défilables, jauge de réputation vers le palier suivant + récompenses.</li>
 * </ul>
 * Autorité serveur : le dépôt re-vérifie la proximité du terminal.
 */
public class ComptoirScreen extends Screen {

    private static final int W = 528, H = 300;

    // ── tokens de rendu (encre métal, cf. MachineSkin) ─────────────────────
    private static final int TXT = MachineSkin.CREAM;
    private static final int TXT2 = MachineSkin.CREAM_DIM;
    private static final int TXT3 = MachineSkin.CREAM_FAINT;

    private ComptoirDataPayload data;
    private int tab;
    private long openedAt;
    private boolean captured;
    private int hoveredTab = -1;

    private int[] depositZone;   // {x,y,w,h}

    // défilement de la liste des factions (px), lissé
    private float scroll, scrollTarget;
    private int contentH, viewH;

    public ComptoirScreen(ComptoirDataPayload data) {
        super(Text.translatable("harbor.ui.comptoir.title"));
        this.data = data;
        this.tab = MathHelper.clamp(data.tab(), 0, 1);
    }

    /** rafraîchit les données. Un envoi « ouvrant » (commande /comptoir ou
     *  /reputation) impose son onglet ; un simple rafraîchissement le préserve. */
    public void update(ComptoirDataPayload d) {
        this.data = d;
        if (d.open()) this.tab = MathHelper.clamp(d.tab(), 0, 1);
    }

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

        hoveredTab = MachineSkin.folder(ctx, textRenderer, x, y, W, H,
                new String[]{tr("harbor.ui.comptoir.tab_cargo"), tr("harbor.ui.comptoir.tab_factions")},
                tab, mouseX, mouseY);
        int bodyY = HarborUi.bodyY(y);

        int pad = HarborLayout.PAD;
        int contentW = W - 2 * pad;

        // solde CoinZ (pastille haut-droite)
        HarborLayout.badge(ctx, textRenderer, "⛃ " + Gold.format(data.balance()),
                x + W - pad, bodyY + 10, 17, HarborLayout.GOLD);

        int top = HarborLayout.contentY(bodyY);
        int bottom = y + H - 14;

        HarborLayout.title(ctx, textRenderer, x + pad, HarborLayout.titleY(bodyY),
                tr(tab == 0 ? "harbor.ui.comptoir.headline_cargo" : "harbor.ui.comptoir.headline_factions"),
                contentW - 150, CREAM);

        if (tab == 0) renderCargo(ctx, x + pad, top, bottom, contentW, mouseX, mouseY);
        else renderFactions(ctx, x + pad, top, bottom, contentW, mouseX, mouseY);

        super.render(ctx, mouseX, mouseY, delta);
        MachineSkin.wordmark(ctx, x, y, W);   // EN DERNIER (règle projet)
    }

    // ══ onglet CARGO ══════════════════════════════════════════════════════
    private void renderCargo(DrawContext ctx, int ax, int ay, int bottom, int aw,
                             int mouseX, int mouseY) {
        depositZone = null;
        int ah = bottom - ay;
        MachineSkin.shadowPlate(ctx, ax - 2, ay, aw + 4, ah + 4);
        MachineSkin.plate(ctx, ax, ay, aw, ah, HarborLayout.RADIUS);

        // caisse de cargo réelle (HarborBlocks.CRATE_ITEM) — flush obligatoire
        // entre les formes déjà posées et l'item (formes → items → texte).
        int slotSz = 28, slotX = ax + 20, slotY = ay + 16;
        MachineSkin.slot(ctx, slotX, slotY, slotSz);
        ctx.draw();
        ctx.drawItem(new ItemStack(gg.echelon.harbor.HarborBlocks.CRATE_ITEM), slotX + 6, slotY + 6);
        ctx.draw();

        int cx = slotX + slotSz + 14, cy = ay + 20, textW = ax + aw - 20 - cx;
        // grande valeur : cargo porté (chiffre en fonte display, pas d'accents)
        Text count = big(String.valueOf(data.cargoCount()));
        ctx.drawText(textRenderer, count, cx, cy, TXT, false);
        ctx.drawText(textRenderer, t(clip(tr("harbor.ui.comptoir.carried"),
                        textW - textRenderer.getWidth(count) - 10)),
                cx + textRenderer.getWidth(count) + 10, cy + 6, TXT2, false);

        // valeur estimée
        ctx.drawText(textRenderer, t(tr("harbor.ui.comptoir.value")), cx, cy + 26, TXT2, false);
        HarborLayout.right(ctx, textRenderer, Gold.format(data.cargoPayout()) + " ⛃",
                ax + aw - 20, cy + 25, HarborLayout.TEXT_H, HarborLayout.GOLD);

        // état du terminal
        String term = data.nearTerminal()
                ? "✓ " + tr("harbor.ui.comptoir.terminal_ok")
                : "✕ " + tr("harbor.ui.comptoir.terminal_no");
        ctx.drawText(textRenderer, t(clip(term, textW)), cx, cy + 44,
                data.nearTerminal() ? HarborLayout.GREEN : RED, false);

        if (data.cargoCount() <= 0)
            ctx.drawText(textRenderer, t(clip(tr("harbor.ui.comptoir.empty"), textW)),
                    cx, cy + 62, TXT3, false);

        // bouton déposer/vendre (gate : terminal + cargo ; état porté par le kit)
        boolean can = data.nearTerminal() && data.cargoCount() > 0;
        int bw = 200, bx = ax + aw - bw - 16, by = ay + ah - 14 - HarborLayout.BTN_H;
        boolean hover = HarborLayout.hit(mouseX, mouseY, bx, by, bw, HarborLayout.BTN_H);
        String label = tr("harbor.ui.comptoir.deposit", Gold.format(data.cargoPayout()));
        HarborLayout.button(ctx, textRenderer, bx, by, bw, HarborLayout.BTN_H, label, hover, can, TEAL);
        if (can) depositZone = new int[]{bx, by, bw, HarborLayout.BTN_H};
    }

    // ══ onglet FACTIONS (ex-/reputation) ══════════════════════════════════
    private void renderFactions(DrawContext ctx, int ax, int ay, int bottom, int aw,
                                int mouseX, int mouseY) {
        depositZone = null;
        Reputation.Faction[] fs = Reputation.Faction.values();
        int n = Math.min(fs.length, data.repPoints().length);
        viewH = bottom - ay;
        int cardH = 68, pitch = cardH + HarborLayout.GAP;
        contentH = Math.max(0, n * pitch - HarborLayout.GAP);

        // défilement lissé + clamp (patron WikiScreen)
        int maxScroll = Math.max(0, contentH - viewH);
        scrollTarget = MathHelper.clamp(scrollTarget, 0, maxScroll);
        scroll += (scrollTarget - scroll) * 0.35f;
        if (Math.abs(scrollTarget - scroll) < 0.5f) scroll = scrollTarget;
        int off = (int) scroll;

        ctx.enableScissor(ax - 2, ay, ax + aw + 2, bottom);
        for (int i = 0; i < n; i++) {
            Reputation.Faction f = fs[i];
            int col = Reputation.color(f) | 0xFF000000;
            int cy = ay - off + i * pitch;
            if (cy + cardH < ay || cy > bottom) continue;
            boolean hoverRow = HarborLayout.hit(mouseX, mouseY, ax, cy, aw, cardH)
                    && mouseY >= ay && mouseY <= bottom;

            HarborShaders.shadow(ctx, ax + 1, cy + 3, aw - 2, cardH - 2, 9, 6f, 0x3317242A);
            HarborLayout.rowBg(ctx, ax, cy, aw, cardH, false, hoverRow);
            HarborShaders.rrect(ctx, ax + 7, cy + 6, 3, cardH - 12, 2, col);

            int tx = ax + 16, rx = ax + aw - 14;
            int tier = data.repTier()[i];
            // en-tête : icône + nom — palier calé à droite
            String tierName = tr(Reputation.tierKey(tier));
            int tw = textRenderer.getWidth(t(tierName));
            ctx.drawText(textRenderer, t(clip(Reputation.icon(f) + "  " + tr(Reputation.nameKey(f)),
                    rx - tx - tw - 10)), tx, cy + 8, col, false);
            HarborLayout.right(ctx, textRenderer, tierName, rx, cy + 7,
                    HarborLayout.TEXT_H, TXT);

            // récompenses de palier (rappel générique)
            ctx.drawText(textRenderer, t(clip(tr("harbor.ui.comptoir.rewards"), aw - 32)),
                    tx, cy + 24, TXT3, false);

            // jauge vers le palier suivant + compteur ALIGNÉ À DROITE
            int points = data.repPoints()[i], curMin = data.repCurMin()[i], nextMin = data.repNextMin()[i];
            float frac;
            String tail;
            if (nextMin < 0) { frac = 1f; tail = "✦ MAX"; }
            else {
                frac = MathHelper.clamp((points - curMin) / (float) Math.max(1, nextMin - curMin), 0f, 1f);
                tail = points + " / " + nextMin;
            }
            int pw = textRenderer.getWidth(t(tail));
            int gy = cy + cardH - 16, gw = rx - pw - HarborLayout.GAP - tx;
            if (gw > 8) {
                HarborShaders.rrect(ctx, tx, gy, gw, 4, 2, HarborLayout.SLOT_BG);
                HarborShaders.embossInset(ctx, tx, gy, gw, 4, 2);
                if (frac > 0) HarborShaders.rrect(ctx, tx, gy, gw * frac, 4, 2, col);
            }
            HarborLayout.right(ctx, textRenderer, tail, rx, gy - 3, HarborLayout.TEXT_H, TXT2);
        }
        ctx.disableScissor();

        HarborLayout.scrollbar(ctx, ax + aw + 4, ay, viewH, contentH, viewH, off);
    }

    /** tronque à la largeur mesurée (anti-débordement des libellés variables). */
    private String clip(String s, int maxW) {
        if (maxW <= 0) return "";
        if (textRenderer.getWidth(t(s)) <= maxW) return s;
        while (s.length() > 1 && textRenderer.getWidth(t(s + "…")) > maxW) s = s.substring(0, s.length() - 1);
        return s + "…";
    }

    // ══ interactions ═══════════════════════════════════════════════════════
    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        // bascule d'onglet
        if (hoveredTab >= 0 && hoveredTab != tab) {
            tab = hoveredTab;
            scroll = scrollTarget = 0;
            sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.2f);
            return true;
        }
        if (depositZone != null && HarborLayout.hit(mx, my, depositZone[0], depositZone[1], depositZone[2], depositZone[3])) {
            ClientPlayNetworking.send(new ComptoirActionPayload((byte) 1));
            sfx(gg.echelon.harbor.HarborSounds.UI_REWARD, 1.1f);
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double hx, double vy) {
        if (tab != 1) return false;
        scrollTarget = MathHelper.clamp(scrollTarget - (float) vy * 24f, 0,
                Math.max(0, contentH - viewH));
        return true;
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
