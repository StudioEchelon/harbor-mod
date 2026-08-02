package gg.echelon.harbor.client;

import gg.echelon.harbor.game.Profiles;
import gg.echelon.harbor.network.ProfileActionPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.List;

import static gg.echelon.harbor.client.HarborUi.t;

/**
 * PROFIL — plein écran, même DA codée que l'arbre de quêtes : aperçu du
 * personnage à gauche, TEINTE et SKIN à droite.
 *
 * <p>Le skin s'exprime en une ligne : un pseudo premium (« Notch ») ou un lien
 * PNG (NovaSkin, MineSkin…). La teinte s'applique AU SKIN lui-même, pas à un
 * accent d'interface — c'est la texture qui est recolorée.</p>
 *
 * <p>Rien n'est décidé localement : l'écran envoie une intention, le serveur
 * valide et rediffuse à tous. Ce que tu vois ici est ce que les autres voient.</p>
 */
public class ProfileScreen extends Screen {

    private static final int VEIL     = 0xF0081512;
    private static final int CARD     = 0xFF14302A;
    private static final int EDGE     = 0xFF3E7A68;
    private static final int INK      = 0xFFCFF5E4;
    private static final int INK_SOFT = 0xB3CFF5E4;
    private static final int MINT     = 0xFF5AE68C;
    private static final int GOLD     = 0xFFF2B33D;

    private final List<int[]> tintZones = new ArrayList<>();   // x,y,x2,y2,tint
    private int[] closeZone, applyZone, clearZone;
    private TextFieldWidget skinField;

    public ProfileScreen() {
        super(Text.translatable("harbor.ui.profile.title"));
    }

    @Override public boolean shouldPause() { return false; }
    @Override public void renderBackground(DrawContext ctx, int mx, int my, float delta) { }

    @Override
    protected void init() {
        int pad = Math.max(16, width / 40);
        int prevW = Math.min(230, width / 3);
        int rx = pad + prevW + 16;
        int rw = width - pad - rx;
        skinField = new TextFieldWidget(textRenderer, rx + 2, skinFieldY(), rw - 96, 16,
                Text.translatable("harbor.ui.profile.skin.hint"));
        skinField.setMaxLength(240);
        skinField.setDrawsBackground(false);
        skinField.setEditableColor(0xF2E9DA);
        skinField.setPlaceholder(Text.translatable("harbor.ui.profile.skin.hint")
                .setStyle(HarborUi.FONT.withColor(0x7E96A2)));
        // pré-rempli avec le choix courant, sous une forme lisible
        String cur = ClientProfiles.selfSkin();
        if (cur.startsWith("p:") || cur.startsWith("u:")) skinField.setText(cur.substring(2));
        addDrawableChild(skinField);
    }

    /** y du champ de saisie — partagé par init() et render(). */
    private int skinFieldY() {
        int pad = Math.max(16, width / 40);
        int top = pad + 40;
        int prevW = Math.min(230, width / 3);
        int rw = width - pad - (pad + prevW + 16);
        int sw = 26, gap = 8;
        int perRow = Math.max(1, (rw + gap) / (sw + gap));
        int rows = (Profiles.TINTS.length + 1 + perRow - 1) / perRow;
        return top + 16 + rows * (sw + gap) + 10 + 16;
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        ctx.fill(0, 0, width, height, VEIL);
        tintZones.clear();
        closeZone = applyZone = clearZone = null;

        int pad = Math.max(16, width / 40);
        ctx.drawText(textRenderer, HarborUi.big("PROFIL"), pad, pad, INK, false);
        ctx.drawText(textRenderer, t("Ton skin et ta teinte sont visibles par tout l'équipage."),
                pad, pad + 14, INK_SOFT, false);

        int cx = width - pad - 18, cyy = pad - 2, bh = 16;
        boolean chov = in(mouseX, mouseY, cx, cyy, 18, bh);
        HarborShaders.rrect(ctx, cx, cyy, 18, bh, bh / 2f, chov ? 0xFF6B2B24 : CARD);
        closeZone = new int[]{cx, cyy, cx + 18, cyy + bh, 0};
        ctx.draw();
        HarborLayout.label(ctx, textRenderer, t("✕"), cx, cyy, 18, bh, INK);

        int top = pad + 40, bot = height - pad;

        // ══ APERÇU (gauche) ══
        int prevW = Math.min(230, width / 3);
        HarborLayout.panel(ctx, pad, top, prevW, bot - top);
        ctx.draw();
        if (client != null && client.player != null) {
            int cyTop = top + 20, cyBot = bot - 40;
            InventoryScreen.drawEntity(ctx, pad + 12, cyTop, pad + prevW - 12, cyBot,
                    Math.max(24, (cyBot - cyTop) / 2 - 6), 0.0625f,
                    mouseX, mouseY, client.player);
            HarborLayout.label(ctx, textRenderer,
                    HarborUi.bold(t(client.player.getGameProfile().getName())),
                    pad, cyBot + 6, prevW, 12, INK);
            HarborLayout.label(ctx, textRenderer, t("aperçu en direct"),
                    pad, cyBot + 20, prevW, 10, INK_SOFT);
        }

        // ══ TEINTE ══
        int rx = pad + prevW + 16, rw = width - pad - rx, ry = top;
        ctx.drawText(textRenderer, HarborUi.bold(t("TEINTE DU SKIN")), rx, ry, INK, false);
        ry += 16;

        int cur = ClientProfiles.selfTint();
        int sw = 26, gap = 8, perRow = Math.max(1, (rw + gap) / (sw + gap));
        // case 0 = AUCUNE : sans elle on ne pourrait plus revenir au skin brut
        for (int i = 0; i <= Profiles.TINTS.length; i++) {
            int col = i == 0 ? 0 : Profiles.TINTS[i - 1];
            int sx = rx + (i % perRow) * (sw + gap);
            int sy = ry + (i / perRow) * (sw + gap);
            boolean on = col == cur;
            boolean hov = in(mouseX, mouseY, sx, sy, sw, sw);
            HarborShaders.rrect(ctx, sx, sy, sw, sw, 8f, i == 0 ? CARD : (0xFF000000 | col));
            HarborShaders.outline(ctx, sx, sy, sw, sw, 8f, on ? 2.6f : (hov ? 1.8f : 1.0f),
                    on ? 0xFFFFFFFF : 0x66051009);
            tintZones.add(new int[]{sx, sy, sx + sw, sy + sw, col});
        }
        int rows = (Profiles.TINTS.length + 1 + perRow - 1) / perRow;
        ctx.draw();
        HarborLayout.label(ctx, textRenderer, t("✕"), rx, ry, sw, sw, INK_SOFT);
        ry += rows * (sw + gap) + 10;

        // ══ SKIN ══
        ctx.drawText(textRenderer, HarborUi.bold(t("SKIN")), rx, ry, INK, false);
        ry += 16;

        int fw = rw - 96, fh = 16;
        HarborShaders.rrect(ctx, rx, ry, fw + 4, fh + 4, 7f, 0xE00D161E, 0, 0, 0.07f);
        HarborShaders.outline(ctx, rx, ry, fw + 4, fh + 4, 7f, 1.1f, 0x40FFFFFF);
        boolean ahov = in(mouseX, mouseY, rx + fw + 12, ry, 40, fh + 4);
        HarborShaders.rrect(ctx, rx + fw + 12, ry, 40, fh + 4, 9f, ahov ? 0xFFFFD060 : GOLD);
        applyZone = new int[]{rx + fw + 12, ry, rx + fw + 52, ry + fh + 4, 0};
        boolean rhov = in(mouseX, mouseY, rx + fw + 56, ry, 34, fh + 4);
        HarborShaders.rrect(ctx, rx + fw + 56, ry, 34, fh + 4, 9f, rhov ? 0xFF6B2B24 : CARD);
        HarborShaders.outline(ctx, rx + fw + 56, ry, 34, fh + 4, 9f, 1.2f, EDGE);
        clearZone = new int[]{rx + fw + 56, ry, rx + fw + 90, ry + fh + 4, 0};
        ctx.draw();
        HarborLayout.label(ctx, textRenderer, HarborUi.bold(t("OK")),
                rx + fw + 12, ry, 40, fh + 4, 0xFF3A2410);
        HarborLayout.label(ctx, textRenderer, t("✕"), rx + fw + 56, ry, 34, fh + 4, INK_SOFT);

        ry += fh + 14;
        ctx.drawText(textRenderer, t("Un pseudo premium (ex. Notch) ou un lien PNG direct."),
                rx, ry, INK_SOFT, false);
        ry += 11;
        ctx.drawText(textRenderer, t("Liens acceptés : novaskin · mineskin · crafatar · minotar"),
                rx, ry, INK_SOFT, false);
        ry += 11;
        ctx.drawText(textRenderer,
                t("Les autres domaines sont refusés : le lien est téléchargé par tous les joueurs."),
                rx, ry, 0x99A6BD, false);
        ry += 16;

        String spec = ClientProfiles.selfSkin();
        String etat = spec.isEmpty() ? "Skin actuel : celui de ton compte"
                : (spec.startsWith("p:") ? "Skin actuel : compte « " + spec.substring(2) + " »"
                                         : "Skin actuel : lien externe");
        ctx.drawText(textRenderer, t(etat), rx, ry, spec.isEmpty() ? INK_SOFT : MINT, false);

        super.render(ctx, mouseX, mouseY, delta);
    }

    /** transforme la saisie libre en spec : un lien reste un lien, sinon pseudo. */
    private void applySkin() {
        if (skinField == null) return;
        String s = skinField.getText().trim();
        if (s.isEmpty()) { send(""); return; }
        send(s.startsWith("http") ? "u:" + s : "p:" + s);
    }

    private void send(String spec) {
        gg.echelon.harbor.Harbor.LOGGER.info("[profil] envoi skin '{}'", spec);
        ClientPlayNetworking.send(new ProfileActionPayload(ProfileActionPayload.OP_SKIN, 0, spec));
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        for (int[] z : tintZones) {
            if (mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3]) {
                ClientPlayNetworking.send(new ProfileActionPayload(
                        ProfileActionPayload.OP_TINT, z[4], ""));
                return true;
            }
        }
        if (hit(applyZone, mx, my)) { applySkin(); return true; }
        if (hit(clearZone, mx, my)) {
            if (skinField != null) skinField.setText("");
            send("");
            return true;
        }
        if (hit(closeZone, mx, my)) { close(); return true; }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        // Entrée dans le champ = appliquer (et ne pas fermer l'écran)
        if ((keyCode == 257 || keyCode == 335) && skinField != null && skinField.isFocused()) {
            applySkin();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private static boolean hit(int[] z, double mx, double my) {
        return z != null && mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3];
    }

    private static boolean in(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }
}
