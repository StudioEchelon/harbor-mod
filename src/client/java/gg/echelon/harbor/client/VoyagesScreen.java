package gg.echelon.harbor.client;

import gg.echelon.harbor.game.SeaRegions;
import gg.echelon.harbor.game.Species;
import gg.echelon.harbor.network.VoyagesActionPayload;
import gg.echelon.harbor.network.VoyagesDataPayload;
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
 * REGISTRE DES VOYAGES (Phase 2) — À gauche : les CONTRATS proposés (type, zone,
 * difficulté, prime, permis), liste DÉFILABLE ; à droite : les contrats EN COURS
 * avec leur jauge d'objectif. En bas : reroll, accès à la CARTE de zone. Solde
 * CoinZ en pastille haut-droite.
 *
 * <p>Cadre métal {@link MachineSkin} (aucun asset {@code HarborAsset} dédié aux
 * voyages).</p>
 */
public class VoyagesScreen extends Screen {

    private static final int W = 560, H = 356;

    /** métadonnées d'affichage par type (ordre = gg.echelon.harbor.game.Voyages.Type). */
    private static final String[] TYPE_KEY = {
            "harbor.voyage.type.wreck", "harbor.voyage.type.bounty", "harbor.voyage.type.treasure",
            "harbor.voyage.type.capture", "harbor.voyage.type.dive", "harbor.voyage.type.fish"};
    private static final int[] TYPE_ACCENT = {YELLOW, RED, ORANGE, TEAL, CYAN, LILAC};

    // ── tokens de rendu (encre métal MachineSkin, un seul jeu par rôle) ──
    private static final int TXT = MachineSkin.CREAM;       // texte principal
    private static final int TXT2 = MachineSkin.CREAM_DIM;  // texte secondaire
    private static final int TXT3 = MachineSkin.CREAM_FAINT;// texte tertiaire
    /** gouttière entre les deux colonnes. */
    private static final int GUT = 14;
    /** hauteur d'une carte d'offre. */
    private static final int CARD_H = 84;
    /** hauteur d'une ligne « contrat en cours ». */
    private static final int ACT_H = 42;

    private VoyagesDataPayload data;
    private long openedAt;
    private boolean captured;

    private final List<int[]> acceptZones = new ArrayList<>();   // {x,y,w,h, offerId}
    private final List<int[]> abandonZones = new ArrayList<>();  // {x,y,w,h, contractId}
    private int[] rerollZone, mapZone;

    // défilement de la colonne OFFRES (px), lissé
    private float scroll, scrollTarget;
    private int contentH, viewH;

    public VoyagesScreen(VoyagesDataPayload data) {
        super(Text.translatable("harbor.ui.voyages.title"));
        this.data = data;
    }

    public void update(VoyagesDataPayload d) { this.data = d; }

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
        int over = MachineSkin.wordOverhang(W);
        int x = px();
        int y = Math.max(over + 2, py() + over / 2) + (int) ((1 - open) * 26);

        MachineSkin.folder(ctx, textRenderer, x, y, W, H,
                new String[]{tr("harbor.ui.voyages.tab")}, 0, mouseX, mouseY);
        int bodyY = HarborUi.bodyY(y);

        int pad = HarborLayout.PAD;
        int contentW = W - 2 * pad;

        // solde CoinZ (pastille haut-droite, alignée sur la baseline du titre)
        HarborLayout.badge(ctx, textRenderer,
                "⛃ " + gg.echelon.harbor.game.Gold.format(data.balance()),
                x + W - pad, bodyY + 10, 17, HarborLayout.GOLD);

        HarborLayout.title(ctx, textRenderer, x + pad, HarborLayout.titleY(bodyY),
                tr("harbor.ui.voyages.headline"), contentW - 150, MachineSkin.CREAM);

        int top = HarborLayout.contentY(bodyY);          // en-têtes de section
        int listY = top + 14;                            // premières lignes
        int footerY = y + H - 14 - HarborLayout.BTN_H;
        int listBottom = footerY - HarborLayout.GAP;

        int colW = HarborLayout.colW(contentW, GUT, 2);
        int col0X = HarborLayout.colX(x + pad, contentW, GUT, 2, 0);
        int col1X = HarborLayout.colX(x + pad, contentW, GUT, 2, 1);
        // séparateur vertical entre les deux colonnes (OFFRES | EN COURS)
        HarborShaders.rrect(ctx, col1X - GUT / 2 - 1, top, 1, listBottom - top, 0.5f, 0x332C221A);

        renderOffers(ctx, col0X, top, listY, listBottom, colW, mouseX, mouseY);
        renderActive(ctx, col1X, top, listY, listBottom, colW, mouseX, mouseY);
        renderFooter(ctx, x + pad, footerY, mouseX, mouseY);

        super.render(ctx, mouseX, mouseY, delta);

        // ── mot-symbole HARBOR : EN DERNIER (règle projet) ──
        MachineSkin.wordmark(ctx, x, y, W);
    }

    // ══ colonne OFFRES (défilable) ═════════════════════════════════════
    private void renderOffers(DrawContext ctx, int ox, int top, int listY, int bottom, int ow,
                              int mouseX, int mouseY) {
        acceptZones.clear();
        HarborLayout.sectionHeader(ctx, textRenderer, ox, top, tr("harbor.ui.voyages.offers"));

        int pitch = CARD_H + HarborLayout.GAP;
        int n = data.offers().size();
        viewH = bottom - listY;
        contentH = Math.max(0, n * pitch - HarborLayout.GAP);

        // défilement lissé + clamp (patron WikiScreen)
        int maxScroll = Math.max(0, contentH - viewH);
        scrollTarget = MathHelper.clamp(scrollTarget, 0, maxScroll);
        scroll += (scrollTarget - scroll) * 0.35f;
        if (Math.abs(scrollTarget - scroll) < 0.5f) scroll = scrollTarget;
        int off = (int) scroll;

        ctx.enableScissor(ox - 2, listY, ox + ow + 2, bottom);
        boolean full = data.active().size() >= 3;
        for (int i = 0; i < n; i++) {
            var c = data.offers().get(i);
            int cy = listY - off + i * pitch;
            if (cy + CARD_H < listY || cy > bottom) continue;   // hors fenêtre
            boolean unlocked = (data.unlocked() & (1 << c.region())) != 0;
            int accent = TYPE_ACCENT[MathHelper.clamp(c.type(), 0, TYPE_ACCENT.length - 1)];
            boolean hoverCard = HarborLayout.hit(mouseX, mouseY, ox, cy, ow, CARD_H)
                    && mouseY >= listY && mouseY <= bottom;

            HarborShaders.shadow(ctx, ox + 1, cy + 3, ow - 2, CARD_H - 2, 9, 6f, 0x3317242A);
            HarborLayout.rowBg(ctx, ox, cy, ow, CARD_H, false, hoverCard);
            HarborShaders.rrect(ctx, ox + 8, cy + 8, 4, CARD_H - 16, 2, accent);

            int tx = ox + 18, rightX = ox + ow - 10;
            // titre : métier + zone (la zone est calée à droite, le métier tronqué)
            Text zone = Text.translatable(SeaRegions.nameKey(c.region())).copy().setStyle(FONT);
            int zw = textRenderer.getWidth(zone);
            ctx.drawText(textRenderer, t(clip(tr(TYPE_KEY[c.type()]), rightX - tx - zw - 8)),
                    tx, cy + 6, TXT, false);
            HarborLayout.right(ctx, textRenderer, zone, rightX, cy + 5, HarborLayout.TEXT_H,
                    (SeaRegions.COLORS[c.region()] & 0xFFFFFF) | 0xFF000000);

            // difficulté + objectif
            ctx.drawText(textRenderer, t(stars(c.diff())), tx, cy + 19, HarborLayout.GOLD, false);
            ctx.drawText(textRenderer, objective(c), tx, cy + 32, TXT2, false);

            // prime + permis
            ctx.drawText(textRenderer, t(tr("harbor.ui.voyages.reward",
                            gg.echelon.harbor.game.Gold.format(c.rewardCoinz()), c.rewardXp())
                            + (c.rewardKeys() > 0 ? "  +" + c.rewardKeys() + "🗝" : "")),
                    tx, cy + 45, HarborLayout.GREEN, false);

            // bouton accepter / verrou / plein (état désactivé porté par le kit)
            String label = !unlocked ? tr("harbor.ui.voyages.locked")
                    : full ? tr("harbor.ui.voyages.busy")
                    : tr("harbor.ui.voyages.accept", c.permitCost());
            int bw = 100, bx = ox + ow - bw - 10, by = cy + CARD_H - 26;
            boolean can = unlocked && !full;
            boolean hover = HarborLayout.hit(mouseX, mouseY, bx, by, bw, 20);
            HarborLayout.button(ctx, textRenderer, bx, by, bw, 20, label, hover, can, accent);
            // hit-test seulement si le bouton est ENTIÈREMENT dans la fenêtre
            if (can && by >= listY && by + 20 <= bottom)
                acceptZones.add(new int[]{bx, by, bw, 20, c.id()});
        }
        ctx.disableScissor();

        HarborLayout.scrollbar(ctx, ox + ow + 4, listY, viewH, contentH, viewH, off);
    }

    // ══ colonne EN COURS ══════════════════════════════════════════════
    private void renderActive(DrawContext ctx, int ax, int top, int listY, int bottom, int aw,
                              int mouseX, int mouseY) {
        abandonZones.clear();
        HarborLayout.sectionHeader(ctx, textRenderer, ax, top,
                tr("harbor.ui.voyages.active", data.active().size()));

        // conteneur CREUSÉ (les lignes vivent dedans)
        int ah = bottom - listY;
        HarborShaders.rrect(ctx, ax, listY, aw, ah, HarborLayout.RADIUS, HarborLayout.PANEL_BG);
        HarborShaders.embossInset(ctx, ax, listY, aw, ah, HarborLayout.RADIUS);

        int rx = ax + 6, rw = aw - 12;
        if (data.active().isEmpty()) {
            HarborLayout.left(ctx, textRenderer, t(tr("harbor.ui.voyages.none")),
                    rx + 8, listY + 8, HarborLayout.ROW_H, TXT3);
            return;
        }

        int pitch = ACT_H + HarborLayout.GAP;
        ctx.enableScissor(ax, listY, ax + aw, listY + ah);
        for (int i = 0; i < data.active().size(); i++) {
            var c = data.active().get(i);
            int cy = listY + 6 + i * pitch;
            if (cy + ACT_H < listY || cy > listY + ah) continue;
            int accent = TYPE_ACCENT[MathHelper.clamp(c.type(), 0, TYPE_ACCENT.length - 1)];
            boolean hoverRow = HarborLayout.hit(mouseX, mouseY, rx, cy, rw, ACT_H);

            HarborLayout.rowBg(ctx, rx, cy, rw, ACT_H, false, hoverRow);
            HarborShaders.rrect(ctx, rx + 6, cy + 6, 3, ACT_H - 12, 2, accent);

            int tx = rx + 14, rightX = rx + rw - 10;
            // nom + zone, tronqué avant la croix d'abandon
            String head = tr(TYPE_KEY[c.type()]) + "  "
                    + Text.translatable(SeaRegions.nameKey(c.region())).getString();
            ctx.drawText(textRenderer, t(clip(head, rw - 24 - 26)), tx, cy + 5, TXT, false);
            ctx.drawText(textRenderer, objective(c), tx, cy + 17, TXT2, false);

            // jauge de progression + compteur ALIGNÉ À DROITE
            float frac = c.target() <= 0 ? 0f
                    : MathHelper.clamp(c.progress() / (float) c.target(), 0f, 1f);
            String prog = c.progress() + "/" + c.target();
            int pw = textRenderer.getWidth(t(prog));
            int gx = tx, gw = rightX - pw - 8 - gx, gy = cy + ACT_H - 12;
            if (gw > 8) {
                HarborShaders.rrect(ctx, gx, gy, gw, 4, 2, HarborLayout.SLOT_BG);
                HarborShaders.embossInset(ctx, gx, gy, gw, 4, 2);
                if (frac > 0) HarborShaders.rrect(ctx, gx, gy, gw * frac, 4, 2, HarborLayout.GREEN);
            }
            HarborLayout.right(ctx, textRenderer, prog, rightX, gy - 3,
                    HarborLayout.TEXT_H, HarborLayout.GREEN);

            // abandonner
            int abs = 16, abx = rx + rw - abs - 6, aby = cy + 5;
            boolean hover = HarborLayout.hit(mouseX, mouseY, abx, aby, abs, abs);
            HarborLayout.iconButton(ctx, textRenderer, abx, aby, abs, "✕", hover, RED);
            if (aby >= listY && aby + abs <= listY + ah)
                abandonZones.add(new int[]{abx, aby, abs, abs, c.id()});
        }
        ctx.disableScissor();
    }

    // ══ pied : reroll + carte ═════════════════════════════════════════
    private void renderFooter(DrawContext ctx, int fx, int by, int mouseX, int mouseY) {
        int bw = 160, h = HarborLayout.BTN_H;
        int mm = (data.secondsToReroll() / 60), ss = data.secondsToReroll() % 60;
        String rlabel = tr("harbor.ui.voyages.reroll") + String.format("  (%d:%02d)", mm, ss);
        boolean rh = HarborLayout.hit(mouseX, mouseY, fx, by, bw, h);
        HarborLayout.button(ctx, textRenderer, fx, by, bw, h, rlabel, rh, true, ORANGE);
        rerollZone = new int[]{fx, by, bw, h};

        int mx2 = fx + bw + HarborLayout.GAP;
        boolean mh = HarborLayout.hit(mouseX, mouseY, mx2, by, bw, h);
        HarborLayout.button(ctx, textRenderer, mx2, by, bw, h,
                tr("harbor.ui.voyages.open_map"), mh, true, CYAN);
        mapZone = new int[]{mx2, by, bw, h};
    }

    // ── libellés ──────────────────────────────────────────────────────
    private static String stars(int diff) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 3; i++) b.append(i < diff ? "★" : "☆");
        return b.toString();
    }

    /** tronque à la largeur mesurée (anti-débordement des libellés variables). */
    private String clip(String s, int maxW) {
        if (maxW <= 0) return "";
        if (textRenderer.getWidth(t(s)) <= maxW) return s;
        while (s.length() > 1 && textRenderer.getWidth(t(s + "…")) > maxW) s = s.substring(0, s.length() - 1);
        return s + "…";
    }

    private Text objective(VoyagesDataPayload.C c) {
        switch (c.type()) {
            case 3 -> {   // CAPTURE
                Species s = Species.byId(c.species());
                Text sp = s != null ? Text.translatable(s.nameKey()) : Text.literal("?");
                return Text.translatable("harbor.voyage.obj.capture", c.target(), sp).setStyle(FONT);
            }
            case 4 -> { return Text.translatable("harbor.voyage.obj.dive", c.param()).setStyle(FONT); }
            case 1 -> { return Text.translatable("harbor.voyage.obj.bounty", c.target()).setStyle(FONT); }
            case 2 -> { return Text.translatable("harbor.voyage.obj.treasure", c.target()).setStyle(FONT); }
            case 5 -> { return Text.translatable("harbor.voyage.obj.fish", c.target()).setStyle(FONT); }
            default -> { return Text.translatable("harbor.voyage.obj.wreck", c.target()).setStyle(FONT); }
        }
    }

    // ── interactions ────────────────────────────────────────────────────
    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        for (int[] z : acceptZones) {
            if (HarborLayout.hit(mx, my, z[0], z[1], z[2], z[3])) {
                ClientPlayNetworking.send(new VoyagesActionPayload((byte) 1, z[4]));
                sfx(gg.echelon.harbor.HarborSounds.UI_REWARD, 1.1f);
                return true;
            }
        }
        for (int[] z : abandonZones) {
            if (HarborLayout.hit(mx, my, z[0], z[1], z[2], z[3])) {
                ClientPlayNetworking.send(new VoyagesActionPayload((byte) 3, z[4]));
                sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.9f);
                return true;
            }
        }
        if (rerollZone != null && HarborLayout.hit(mx, my, rerollZone[0], rerollZone[1], rerollZone[2], rerollZone[3])) {
            ClientPlayNetworking.send(new VoyagesActionPayload((byte) 2, 0));
            sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.2f);
            return true;
        }
        if (mapZone != null && HarborLayout.hit(mx, my, mapZone[0], mapZone[1], mapZone[2], mapZone[3])) {
            sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, 1.1f);
            if (client != null) client.setScreen(new VoyageMapScreen(data));
            return true;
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
