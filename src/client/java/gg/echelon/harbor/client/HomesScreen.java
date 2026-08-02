package gg.echelon.harbor.client;

import gg.echelon.harbor.network.HomeGoPayload;
import gg.echelon.harbor.network.HomesDataPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.List;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * /homes — panneau {@code compassUi/compass.png} : asset DÉDIÉ (dossier
 * {@code HarborAsset/compassUi/} correspond exactement au thème navigation de
 * cet écran), plus le dossier « timbre » {@link HarborUi#folder}. Image unique
 * (cadre + mot-symbole « COMPASS » déjà cuits dans le PNG, pas de calque
 * séparé à blitter en dernier) posée sur sa plaque d'ombre, ratio préservé
 * comme {@link RaftScreen}/{@link HullScreen} — seule différence : la hauteur
 * ici est pilotée par le CONTENU (nombre de domiciles), pas par la fenêtre.
 *
 * <p>Chaque domicile est une ligne (ancre, nom, coords, bouton RENTRER),
 * compteur « utilisés/limite » en badge selon le rang. L'ajout est grisé quand
 * la limite est atteinte (→ /sethome). Le serveur re-résout la destination.</p>
 */
public class HomesScreen extends Screen {

    private static final Identifier TEX_PANEL = Identifier.of("harbor", "textures/gui/compass/compass.png");
    // dimensions réelles du PNG + intérieur MESURÉ pixel par pixel (aplat menthe,
    // sous le mot-symbole cuit dans l'image)
    private static final int IMG_W = 3731, IMG_H = 1981;
    private static final float INT_L = 356, INT_R = 3227, INT_T = 585, INT_B = 1876;

    // ── encres mesurées sur l'aplat menthe clair du panneau ────────────────
    private static final int INK = 0xFF03252D;          // texte principal (sombre sur clair)
    private static final int INK_SOFT = 0xB0022027;     // texte secondaire
    private static final int INK_OFF = 0x66022027;      // ligne d'ajout désactivée

    private final HomesDataPayload data;
    private long openedAt;
    private boolean captured;
    private int hovered = -1;

    /** {x,y,w,h} du bouton RENTRER de chaque ligne — SOURCE UNIQUE partagée
     *  entre le dessin et {@link #mouseClicked} (jamais deux calculs séparés). */
    private int[][] zones = new int[0][];

    public HomesScreen(HomesDataPayload data) {
        super(Text.translatable("harbor.ui.homes.title"));
        this.data = data;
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

        List<HomesDataPayload.Entry> homes = data.homes();
        int n = homes.size();
        int used = n, limit = data.limit();

        final int pad = HarborLayout.PAD;
        final int rowH = HarborLayout.ROW_H - 4;
        // hauteur d'intérieur requise par le contenu (en-tête + lignes + ajout)
        int headerH = HarborLayout.TITLE_BLOCK - HarborLayout.GAP + HarborLayout.TEXT_H + HarborLayout.GAP;
        int contentH = headerH + n * HarborLayout.ROW_H + rowH + 14;

        // échelle : au moins la largeur de référence (400 px, gabarit d'origine),
        // davantage si le contenu (beaucoup de domiciles) a besoin de plus de
        // hauteur d'intérieur — SEULE façon de faire grandir un panneau à ratio fixe.
        float sW = 400f / IMG_W;
        float sH = contentH / (INT_B - INT_T);
        float s = Math.max(sW, sH);

        int frameW = Math.round(IMG_W * s), frameH = Math.round(IMG_H * s);
        int dx = width / 2 - frameW / 2;
        int dy = height / 2 - frameH / 2 + (int) ((1 - open) * 26);

        MachineSkin.shadowPlate(ctx, dx - 6, dy - 2, frameW + 12, frameH + 14);
        ctx.drawTexture(TEX_PANEL, dx, dy, frameW, frameH, 0, 0, IMG_W, IMG_H, IMG_W, IMG_H);

        int ix = dx + Math.round(INT_L * s), iy = dy + Math.round(INT_T * s);
        int iw = Math.round((INT_R - INT_L) * s);

        // compteur utilisés/limite, pilule (dessinée avant le titre pour connaître sa largeur)
        int badgeW = HarborLayout.badge(ctx, textRenderer, tr("harbor.ui.homes.count", used, limit),
                ix + iw - 4, iy + 6, 18, HarborLayout.GOLD);
        HarborLayout.title(ctx, textRenderer, ix + 4, iy + 6,
                tr("harbor.ui.homes.headline"), iw - badgeW - HarborLayout.GAP - 8, INK);
        int descY = iy + 6 + HarborLayout.TITLE_DY + HarborLayout.TEXT_H + 2;
        ctx.drawText(textRenderer, t(tr("harbor.ui.homes.desc")), ix + 4, descY, INK_SOFT, false);

        int top = descY + HarborLayout.TEXT_H + HarborLayout.GAP;
        int rw = iw - 8;
        int rx0 = ix + 4;

        if (zones.length != n) zones = new int[n][];
        hovered = -1;
        for (int i = 0; i < n; i++) {
            HomesDataPayload.Entry e = homes.get(i);
            float ease = MathHelper.clamp((now - openedAt - 40L * i) / 220f, 0f, 1f);
            ease = 1 - (1 - ease) * (1 - ease);
            int rx = rx0 - (int) ((1 - ease) * 26);
            int ry = top + i * HarborLayout.ROW_H;

            int bw = 88, bh = 18, bxx = rx + rw - bw - HarborLayout.GAP, byy = ry + (rowH - bh) / 2;
            boolean bhov = HarborLayout.hit(mouseX, mouseY, bxx, byy, bw, bh);

            // entrée de carnet : liseré creusé sur l'aplat menthe (neutre, marche
            // sur n'importe quel fond clair ou sombre)
            HarborLayout.rowBg(ctx, rx, ry, rw, rowH, false, HarborLayout.hit(mouseX, mouseY, rx, ry, rw, rowH));
            // séparateur fin entre deux lignes (en-têtes de section discrets)
            if (i > 0) HarborShaders.rrect(ctx, rx + 4, ry - 2, rw - 8, 1, 0.5f, 0x28022027);
            ctx.drawText(textRenderer, t("⚓"), rx + HarborLayout.GAP + 2, ry + 7, HarborLayout.GOLD, false);
            int nameX = rx + 26;
            int nameW = bxx - HarborLayout.GAP - nameX;
            ctx.drawText(textRenderer, t(clip(e.name(), nameW)), nameX, ry + 3, INK, false);
            ctx.drawText(textRenderer, t(clip(e.x() + ", " + e.y() + ", " + e.z(), nameW)),
                    nameX, ry + 13, INK_SOFT, false);

            HarborLayout.button(ctx, textRenderer, bxx, byy, bw, bh,
                    tr("harbor.ui.homes.go"), bhov, true, HarborLayout.GOLD);
            if (bhov) hovered = i;
            if (zones[i] == null) zones[i] = new int[4];
            zones[i][0] = bxx; zones[i][1] = byy; zones[i][2] = bw; zones[i][3] = bh;
        }

        // ligne d'ajout informative (désactivée si limite atteinte → /sethome)
        int addY = top + n * HarborLayout.ROW_H;
        boolean full = used >= limit;
        HarborShaders.rrect(ctx, rx0, addY, rw, rowH, 9, 0x18022027);
        HarborShaders.embossInset(ctx, rx0, addY, rw, rowH, 9);
        String addText = full ? tr("harbor.ui.homes.full") : tr("harbor.ui.homes.add");
        HarborLayout.left(ctx, textRenderer, clip(addText, rw - HarborLayout.PAD),
                rx0 + 10, addY, rowH, full ? INK_OFF : HarborLayout.GOLD);

        super.render(ctx, mouseX, mouseY, delta);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        // MÊME source de coordonnées que le dessin : le tableau zones[].
        if (hovered >= 0 && hovered < zones.length && zones[hovered] != null
                && HarborLayout.hit(mx, my, zones[hovered][0], zones[hovered][1], zones[hovered][2], zones[hovered][3])
                && hovered < data.homes().size()) {
            sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.1f);
            ClientPlayNetworking.send(new HomeGoPayload(data.homes().get(hovered).name()));
            if (client != null) client.setScreen(null);
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    /** tronque un libellé variable à {@code maxW} px avec « … » (fonte smooth). */
    private String clip(String s, int maxW) {
        if (maxW <= 0 || textRenderer.getWidth(t(s)) <= maxW) return s;
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() > 1 && textRenderer.getWidth(t(sb + "…")) > maxW)
            sb.setLength(sb.length() - 1);
        return sb + "…";
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
