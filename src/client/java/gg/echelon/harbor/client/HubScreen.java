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
 * ÉCRAN HUB (boussole de la hotbar) — dossier DA Harbor sur le thème de la
 * rose des vents. Une rose des vents tourne doucement en fond ; par-dessus,
 * une grille de gros boutons-cartes iconographiques regroupés en trois
 * familles (Navigation / Social / Boutique). Chaque carte envoie la commande
 * correspondante puis referme l'écran.
 * <p>Seules des commandes RÉELLEMENT enregistrées côté serveur sont câblées.</p>
 */
public class HubScreen extends Screen {

    /** une carte-raccourci : icône, clé i18n du label, commande (sans /), accent. */
    private record Shortcut(String icon, String key, String command, int accent) {}

    /** un groupe visuel : clé i18n du titre + ses cartes. */
    private record Group(String key, List<Shortcut> items) {}

    private static final int W = 460, H = 408;

    /** fond de carte au survol (PANEL_BG éclairci) — seule couleur propre à cet écran. */
    private static final int CARD_HOVER = 0x66123086;
    private static final int LABEL = 0xFFE8F5EC, LABEL_HOVER = 0xFFFFFFFF;

    private final int unlocked;   // masque de bits (réservé : griser des cartes par rang)
    private final List<Group> groups = new ArrayList<>();

    private long openedAt;
    private boolean captured;
    private int hovered = -1;          // index à plat de la carte survolée
    private final List<int[]> rects = new ArrayList<>();   // {x,y,w,h} par carte (aligné à hovered)
    private final List<Shortcut> flat = new ArrayList<>(); // cartes à plat (aligné à rects)

    public HubScreen(int unlocked) {
        super(Text.translatable("harbor.ui.hub.title"));
        this.unlocked = unlocked;

        // NAVIGATION : se déplacer sur la carte
        groups.add(new Group("harbor.ui.hub.group.nav", List.of(
                new Shortcut("⚓", "harbor.ui.hub.spawn",   "spawn",   CYAN),
                new Shortcut("🧭", "harbor.ui.hub.warps",   "warps",   CYAN),
                new Shortcut("🛶", "harbor.ui.hub.raft",    "raft",    CYAN),
                new Shortcut("☠", "harbor.ui.hub.donjons", "donjons", CYAN),
                new Shortcut("🏠", "harbor.ui.hub.home",    "homes",   CYAN),
                new Shortcut("📜", "harbor.ui.hub.voyages", "voyages", ORANGE),
                new Shortcut("🗺", "harbor.ui.hub.carte",   "carte",   CYAN),
                new Shortcut("📘", "harbor.ui.hub.wiki",    "wiki",    YELLOW))));

        // SOCIAL : les autres joueurs
        groups.add(new Group("harbor.ui.hub.group.social", List.of(
                new Shortcut("⚔", "harbor.ui.hub.clan",    "clan",    TEAL),
                new Shortcut("📖", "harbor.ui.hub.journal", "journal", TEAL),
                new Shortcut("💠", "harbor.ui.hub.coinz",   "coinz",   TEAL))));

        // BOUTIQUE : dépenser / récompenses
        groups.add(new Group("harbor.ui.hub.group.shop", List.of(
                new Shortcut("🛒", "harbor.ui.hub.shop",    "marchand",   ORANGE),
                new Shortcut("🎁", "harbor.ui.hub.kits",    "kits",       ORANGE),
                new Shortcut("🏅", "harbor.ui.hub.bp",      "battlepass", ORANGE),
                new Shortcut("🗳", "harbor.ui.hub.vote",    "vote",       ORANGE))));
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
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : fond peint en tête de render()
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 260f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);
        int x = width / 2 - W / 2, y = height / 2 - H / 2 + (int) ((1 - open) * 26);

        // dossier
        HarborUi.folder(ctx, textRenderer, x, y, W, H,
                new String[]{tr("harbor.ui.hub.tab")}, 0, mouseX, mouseY, CYAN, CYAN_DARK);
        int bodyY = HarborUi.bodyY(y);
        // bloc titre : titre display → sous-titre → contenu, tout en tokens du kit
        int descY = HarborLayout.contentY(bodyY) - HarborLayout.GAP;
        int top = descY + HarborLayout.TEXT_H + HarborLayout.GAP;

        HarborLayout.title(ctx, textRenderer, x + HarborLayout.PAD, HarborLayout.titleY(bodyY),
                tr("harbor.ui.hub.headline"), W - HarborLayout.PAD * 2, CREAM);
        ctx.drawText(textRenderer, t(tr("harbor.ui.hub.desc")),
                x + HarborLayout.PAD, descY, HarborLayout.PALE, false);

        // grille : chaque groupe = un en-tête + rangées de cartes (3 par rangée)
        rects.clear();
        flat.clear();
        hovered = -1;

        final int cols = 3;
        final int gut = HarborLayout.GAP + 4;
        final int gridX = x + HarborLayout.PAD;
        final int gridW = W - HarborLayout.PAD * 2;
        final int cardW = HarborLayout.colW(gridW, gut, cols);
        final int cardH = 40;

        int cy = top;
        int idx = 0;
        for (Group g : groups) {
            HarborLayout.sectionHeader(ctx, textRenderer, gridX, cy, tr(g.key()));
            cy += 16;
            int col = 0;
            for (Shortcut s : g.items()) {
                int cx = HarborLayout.colX(gridX, gridW, gut, cols, col);
                // apparition en cascade
                float ease = MathHelper.clamp((now - openedAt - 35L * idx) / 220f, 0f, 1f);
                ease = 1 - (1 - ease) * (1 - ease);
                int dy = (int) ((1 - ease) * 18);
                card(ctx, cx, cy - dy, cardW, cardH, s, mouseX, mouseY);
                rects.add(new int[]{cx, cy, cardW, cardH});
                flat.add(s);
                if (HarborLayout.hit(mouseX, mouseY, cx, cy, cardW, cardH)) hovered = idx;
                idx++;
                if (++col >= cols) { col = 0; cy += cardH + gut; }
            }
            if (col != 0) cy += cardH + gut;   // termine la rangée entamée
            cy += 4;
        }

        super.render(ctx, mouseX, mouseY, delta);
    }

    /** carte iconographique : rrect bombée + glyphe + label, liseré au survol. */
    private void card(DrawContext ctx, int cx, int cy, int cw, int ch, Shortcut s, int mx, int my) {
        boolean hover = HarborLayout.hit(mx, my, cx, cy, cw, ch);
        int lift = hover ? 1 : 0;
        HarborShaders.shadow(ctx, cx + 1, cy + 2 + lift, cw, ch, 10, hover ? 8f : 6f, 0x4A17242A);
        HarborShaders.rrect(ctx, cx, cy - lift, cw, ch, HarborLayout.RADIUS,
                hover ? CARD_HOVER : HarborLayout.PANEL_BG);
        HarborShaders.embossTop(ctx, cx, cy - lift, cw, ch, HarborLayout.RADIUS);
        // pastille d'accent (carré coloré) — pas d'emoji (rendus en carrés dans la police)
        int p = ch - 16;
        HarborShaders.rrect(ctx, cx + 8, cy - lift + 8, p, p, 7, s.accent());
        HarborShaders.embossTop(ctx, cx + 8, cy - lift + 8, p, p, 7);
        // label tronqué à la place restante, centré verticalement après la pastille
        HarborLayout.left(ctx, textRenderer, clip(tr(s.key()), cw - ch - 8),
                cx + ch, cy - lift, ch, hover ? LABEL_HOVER : LABEL);
    }

    /** tronque un libellé variable à {@code maxW} px avec « … » (fonte smooth). */
    private String clip(String s, int maxW) {
        if (maxW <= 0 || textRenderer.getWidth(t(s)) <= maxW) return s;
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() > 1 && textRenderer.getWidth(t(sb + "…")) > maxW)
            sb.setLength(sb.length() - 1);
        return sb + "…";
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (hovered >= 0 && hovered < flat.size()) {
            String cmd = flat.get(hovered).command();
            sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.15f);
            if (client != null && client.player != null) {
                client.player.networkHandler.sendChatCommand(cmd);
            }
            close();
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
