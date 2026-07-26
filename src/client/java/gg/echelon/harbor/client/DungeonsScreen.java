package gg.echelon.harbor.client;

import gg.echelon.harbor.game.DungeonTypes;
import gg.echelon.harbor.network.DungeonDataPayload;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * MENU DES DONJONS — dossier géant cyan à onglets posé sur le monde :
 * onglet LISTE (10 donjons + fiche) et onglet CLASSEMENT. DA éditoriale SDF.
 */
public class DungeonsScreen extends Screen {

    private static final int W = 500, H = 316;

    // ── couleurs PROPRES à cet écran ────────────────────────────────────────
    private static final int WATERMARK = 0x40FFFFFF;  // gros numéro filigrane de la fiche
    private static final int SLOGAN = 0xFFCFE9F8;     // devise du donjon
    private static final int SKY = 0xFFA8D4EE;        // intitulés de la fiche

    /** largeur de la colonne de liste (zone cliquable) et de son conteneur. */
    private static final int LIST_W = 206, LIST_BOX_W = 218;

    // géométrie de la liste mémorisée pour mouseScrolled (scroll en PIXELS)
    private int listViewH, listContentH;

    private final DungeonDataPayload data;
    private int tab = 0;
    private int selected = 0;
    private float scrollF = 0, scrollTarget = 0;
    private long openedAt;

    public DungeonsScreen(DungeonDataPayload data) {
        super(Text.translatable("harbor.ui.dungeons.title"));
        this.data = data;
    }

    private boolean captured;

    @Override
    protected void init() {
        openedAt = Util.getMeasuringTimeMs();
        // capture UNE fois par ouverture : init() est rappelé à chaque resize
        // (re-capturer = stall glReadPixels en rafale + le menu se floute lui-même)
        if (!captured) {
            FrostedBackground.capture();
            captured = true;
            sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f);
        }
    }

    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : le fond est peint en tête de render(). En 1.21.1 super.render()
        // rappelle renderBackground() en fin de frame — s'il peignait ici, il
        // recouvrirait tout le dossier (UI invisible).
    }

    private static int stars(float mult) {
        return MathHelper.clamp(Math.round((mult - 1f) * 4f) + 1, 1, 5);
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);   // monde figé flouté, UI nette
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 260f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);
        int x = width / 2 - W / 2, y = height / 2 - H / 2 + (int) ((1 - open) * 26);

        this._hoverTab = HarborUi.folder(ctx, textRenderer, x, y, W, H,
                new String[]{tr("harbor.ui.dungeons.tab.list"), tr("harbor.ui.dungeons.tab.top")}, tab, mouseX, mouseY, CYAN, CYAN_DARK);
        int bodyY = HarborUi.bodyY(y);

        String clears = tr("harbor.ui.dungeons.my_clears", data.myClears());
        int badgeW = HarborLayout.badge(ctx, textRenderer, clears, x + W - HarborLayout.PAD,
                HarborLayout.titleY(bodyY), 17, HarborLayout.CREAM);
        int titleW = W - HarborLayout.PAD * 2 - badgeW - HarborLayout.GAP;

        if (tab == 0) {
            renderList(ctx, x, bodyY, titleW, mouseX, mouseY, now);
        } else {
            renderTop(ctx, x, bodyY, titleW);
        }
        super.render(ctx, mouseX, mouseY, delta);
    }

    private void renderList(DrawContext ctx, int x, int bodyY, int titleW, int mouseX, int mouseY, long now) {
        // ── colonne gauche : la liste
        int listX = x + HarborLayout.PAD;
        HarborLayout.title(ctx, textRenderer, listX, HarborLayout.titleY(bodyY),
                tr("harbor.ui.dungeons.headline"), titleW, CREAM);

        final int rowH = 20;
        int listY = HarborLayout.contentY(bodyY) + HarborLayout.GAP;
        // la liste s'arrête au MÊME bas que la fiche de droite (colonnes alignées)
        int viewH = (bodyY + 4 + H - 68) - 6 - listY;
        listViewH = viewH;
        listContentH = DungeonTypes.ALL.length * rowH;

        // défilement en PIXELS, lissé + clampé (patron WikiScreen)
        int maxScroll = Math.max(0, listContentH - viewH);
        scrollTarget = MathHelper.clamp(scrollTarget, 0, maxScroll);
        scrollF = MathHelper.lerp(0.35f, scrollF, scrollTarget);
        if (Math.abs(scrollTarget - scrollF) < 0.5f) scrollF = scrollTarget;
        int off = (int) scrollF;

        HarborShaders.rrect(ctx, listX - 6, listY - 6, LIST_BOX_W, viewH + 12,
                HarborLayout.RADIUS, HarborLayout.PANEL_BG);
        HarborShaders.embossInset(ctx, listX - 6, listY - 6, LIST_BOX_W, viewH + 12,
                HarborLayout.RADIUS); // zone creusée
        ctx.enableScissor(listX, listY, listX + LIST_W, listY + viewH);
        this._rowZones = new java.util.ArrayList<>();
        for (int i = 0; i < DungeonTypes.ALL.length; i++) {
            var dt = DungeonTypes.ALL[i];
            int ry = listY + i * rowH - off;
            if (ry + rowH < listY || ry > listY + viewH) continue;
            boolean sel = i == selected;
            boolean hover = HarborLayout.hit(mouseX, mouseY, listX, ry, LIST_W, rowH - 3)
                    && mouseY >= listY && mouseY <= listY + viewH;
            if (sel) {
                // le donjon choisi garde le fond « papier crème » signature de l'écran
                HarborShaders.rrect(ctx, listX, ry, LIST_W, rowH - 3, 8, CREAM);
                HarborShaders.embossTop(ctx, listX, ry, LIST_W, rowH - 3, 8);
            } else {
                HarborLayout.rowBg(ctx, listX, ry, LIST_W, rowH - 3, false, hover);
            }
            // compteur de clears : colonne de chiffres alignée à DROITE
            String cl = data.clearsByType().get(i) + "✔";
            int clRight = listX + LIST_W - HarborLayout.GAP;
            HarborLayout.right(ctx, textRenderer, cl, clRight, ry, rowH - 3,
                    sel ? GOLD : HarborLayout.GOLD);
            int nameW = clRight - textRenderer.getWidth(t(cl)) - HarborLayout.GAP - (listX + 10);
            HarborLayout.left(ctx, textRenderer, t(clip((i + 1) + ".  " + dt.name(), nameW)),
                    listX + 10, ry, rowH - 3, sel ? INK : HarborLayout.CREAM);
            _rowZones.add(new int[]{listX, ry, listX + LIST_W, ry + rowH - 3, i});
        }
        ctx.disableScissor();
        HarborLayout.scrollbar(ctx, listX + LIST_W + 2, listY, viewH, listContentH, viewH, off);

        // ── fiche à droite
        var dt = DungeonTypes.ALL[selected];
        int dx = x + 244, dw = W - 244 - HarborLayout.PAD;
        HarborShaders.rrect(ctx, dx - 10, bodyY + 4, dw + 20, H - 68, HarborLayout.RADIUS,
                HarborLayout.PANEL_BG);
        HarborShaders.embossInset(ctx, dx - 10, bodyY + 4, dw + 20, H - 68, HarborLayout.RADIUS);
        ctx.drawText(textRenderer, big(String.valueOf(selected + 1)), dx, bodyY + 12, WATERMARK, false);
        ctx.drawText(textRenderer, t(clip(dt.name(), dw - 30)), dx + 30, bodyY + 22,
                HarborLayout.CREAM, false);
        ctx.drawText(textRenderer, t(clip("« " + dt.slogan() + " »", dw)), dx, bodyY + 50,
                SLOGAN, false);

        int iy = bodyY + 74;
        String[][] rows = {
                {tr("harbor.ui.dungeons.difficulty"), "☠".repeat(stars(dt.rewardMult()))},
                {tr("harbor.ui.dungeons.loot"), "×" + dt.rewardMult()},
                {tr("harbor.ui.dungeons.your_clears"), data.clearsByType().get(selected) + " ✔"},
        };
        for (String[] r : rows) {
            ctx.drawText(textRenderer, t(clip(r[0], 80)), dx, iy, SKY, false);
            ctx.drawText(textRenderer, t(clip(r[1], dw - 84)), dx + 84, iy,
                    HarborLayout.CREAM, false);
            iy += 16;
        }
        StringBuilder mobs = new StringBuilder();
        for (var mt : dt.mobs()) {
            if (mobs.length() > 0) mobs.append(" · ");
            mobs.append(Text.translatable(mt.getTranslationKey()).getString());
        }
        ctx.drawText(textRenderer, t(tr("harbor.ui.dungeons.crew")), dx, iy + 4, SKY, false);
        ctx.drawText(textRenderer, t(clip(mobs.toString(), dw)), dx, iy + 17,
                HarborLayout.CREAM, false);

        // bouton d'action : bouton STANDARD du kit
        int goY = bodyY + H - 96, goH = 28;
        this._goZone = new int[]{dx, goY, dx + dw, goY + goH};
        boolean hov = HarborLayout.hit(mouseX, mouseY, dx, goY, dw, goH);
        HarborLayout.button(ctx, textRenderer, dx, goY, dw, goH,
                tr("harbor.ui.dungeons.open_portal"), hov, true, CREAM);
    }

    private void renderTop(DrawContext ctx, int x, int bodyY, int titleW) {
        int px0 = x + HarborLayout.PAD;
        HarborLayout.title(ctx, textRenderer, px0, HarborLayout.titleY(bodyY),
                tr("harbor.ui.dungeons.top_headline"), titleW, CREAM);
        int top = HarborLayout.contentY(bodyY) + HarborLayout.GAP;
        if (data.topNames().isEmpty()) {
            ctx.drawText(textRenderer, t(tr("harbor.ui.dungeons.top_empty")),
                    px0, top, HarborLayout.PALE, false);
            return;
        }
        final int rowH = 22, pitch = 24, rw = W - HarborLayout.PAD * 2;
        for (int i = 0; i < data.topNames().size(); i++) {
            int ry = top + i * pitch;
            if (ry + rowH > y0(bodyY)) break;      // ne jamais déborder du dossier
            HarborLayout.rowBg(ctx, px0, ry, rw, rowH, i == 0, false);
            String medal = i == 0 ? "①" : i == 1 ? "②" : i == 2 ? "③" : (i + 1) + ".";
            HarborLayout.left(ctx, textRenderer, t(medal), px0 + 10, ry, rowH,
                    i < 3 ? HarborLayout.GOLD : HarborLayout.PALE);
            // points : colonne de chiffres alignée à DROITE
            String pts = data.topClears().get(i) + " ✔";
            int ptsRight = px0 + rw - HarborLayout.GAP;
            HarborLayout.right(ctx, textRenderer, pts, ptsRight, ry, rowH, HarborLayout.GOLD);
            int nameW = ptsRight - textRenderer.getWidth(t(pts)) - HarborLayout.GAP - (px0 + 34);
            HarborLayout.left(ctx, textRenderer, t(clip(data.topNames().get(i), nameW)),
                    px0 + 34, ry, rowH, CREAM);
        }
    }

    /** ordonnée du bas utile du corps de dossier (marge basse comprise). */
    private int y0(int bodyY) { return bodyY - HarborUi.TAB_H + H - HarborLayout.PAD; }

    /** tronque un libellé variable à {@code maxW} px avec « … » (fonte smooth). */
    private String clip(String s, int maxW) {
        if (maxW <= 0 || textRenderer.getWidth(t(s)) <= maxW) return s;
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() > 1 && textRenderer.getWidth(t(sb + "…")) > maxW)
            sb.setLength(sb.length() - 1);
        return sb + "…";
    }

    private int _hoverTab = -1;
    private java.util.List<int[]> _rowZones = new java.util.ArrayList<>();
    private int[] _goZone;

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (_hoverTab >= 0) {
            tab = _hoverTab;
            sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.0f);
            return true;
        }
        if (tab == 0) {
            for (int[] z : _rowZones) {
                if (mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3]) {
                    selected = z[4];
                    sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, 1.1f);
                    return true;
                }
            }
            if (_goZone != null && mx >= _goZone[0] && mx <= _goZone[2]
                    && my >= _goZone[1] && my <= _goZone[3] && client != null) {
                client.setScreen(new net.minecraft.client.gui.screen.ChatScreen(
                        "/portail creer mondonjon " + (selected + 1)));
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    private void click() {
        sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.0f);
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) {
            client.player.playSound(e, 0.5f, pitch);
        }
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double hx, double vy) {
        if (tab == 0) {
            scrollTarget = MathHelper.clamp(scrollTarget - (float) vy * 20f, 0,
                    Math.max(0, listContentH - listViewH));
        }
        return true;
    }

    @Override public boolean shouldPause() { return false; }
}
