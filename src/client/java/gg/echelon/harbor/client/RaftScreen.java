package gg.echelon.harbor.client;

import gg.echelon.harbor.network.RaftCrewPayload;
import gg.echelon.harbor.network.RaftPreviewPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.List;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * ÉCRAN /RAFT — refonte sur les PNG dessinés par la direction
 * ({@code textures/gui/raft/}). Exception DA assumée, comme le LOTO :
 * panneau, boutons et plaques d'ombre = drawTexture aux ratios natifs ;
 * textes, pastilles, jauges = kit HarborUi/HarborShaders.
 *
 * <p>Pièce centrale : la MINIATURE 3D du vrai radeau (blocs réels), posée
 * sur une plaque {@code raftshadow}. À droite : équipage (inviter/kicker)
 * et radeaux amis (visiter). Iso-fonctionnel avec l'ancien écran.</p>
 */
public class RaftScreen extends Screen {

    // panneau SANS le logo (la direction a séparé les deux : le logo se dessine
    // maintenant en DERNIER, par-dessus tout le contenu — plus jamais « derrière ».
    private static final Identifier TEX_PANEL = Identifier.of("harbor", "textures/gui/raft/raftguiempty.png");
    private static final Identifier TEX_LOGO = Identifier.of("harbor", "textures/gui/raft/raftlogo.png");
    private static final Identifier TEX_BTN_GLOSS = Identifier.of("harbor", "textures/gui/raft/raftbutton1.png");
    private static final Identifier TEX_BTN_FLAT = Identifier.of("harbor", "textures/gui/raft/raftbutton.png");
    private static final Identifier TEX_SHADOW = Identifier.of("harbor", "textures/gui/raft/raftshadow.png");

    // dimensions réelles des PNG + bords MESURÉS pixel par pixel (raftguiempty.png :
    // même cadre que raftgui.png, juste sans le logo baked-in — bords identiques)
    private static final int IMG_W = 2278, IMG_H = 1676;
    /** intérieur orange uni du panneau (sous le liseré brun). */
    private static final float INT_L = 242, INT_R = 2036, INT_T = 303, INT_B = 1392;
    private static final int GLOSS_W = 717, GLOSS_H = 167;   // bouton normal/hover
    private static final int FLAT_W = 513, FLAT_H = 180;     // bouton pressé/désactivé
    private static final int SHADOW_W = 1195, SHADOW_H = 648;
    private static final int LOGO_W = 835, LOGO_H = 507;

    // ── encres sur l'orange (liseré brun mesuré 0x4A2E1B) ─────────────
    private static final int INK = 0xFF4A2E1B;          // texte principal
    private static final int INK_SOFT = 0xB34A2E1B;     // texte secondaire
    private static final int PLATE_CREAM = 0xFFFFEBD4;  // texte posé sur une plaque raftshadow
    private static final int PLATE_SOFT = 0xCCFFDDBC;   // secondaire sur plaque
    private static final int BTN_CREAM = 0xFFFDF6EC;    // libellé de bouton
    private static final int BTN_DIM = 0x99EFDCC4;      // libellé désactivé
    private static final int SAILING_BG = 0xE61E8A6E;   // pastille « en mer »
    private static final int TRACK = 0x3D4A2E1B;        // piste de la jauge de blocs
    private static final int KICK_IDLE = 0x66A03224;    // bouton ✖ au repos
    private static final int GROUND_SHADOW = 0x2E000000; // ombre au sol de la maquette

    private RaftCrewPayload data;
    private TextFieldWidget inviteField;
    private long openedAt;
    private boolean opened;

    // ── miniature 3D
    private RaftMiniature.View view;
    private float yaw = RaftMiniature.START_YAW, pitch = RaftMiniature.START_PITCH, zoom = 1f;
    private boolean dragging;
    private long lastFrameMs;
    private int refreshTicks;

    // état « enfoncé » : id du bouton cliqué + instant, pour montrer raftbutton.png ~130 ms
    private int pressedId = -1;
    private long pressedAt;

    public RaftScreen(RaftCrewPayload data) {
        super(Text.translatable("harbor.ui.raft.title"));
        this.data = data;
    }

    public void update(RaftCrewPayload d) { this.data = d; }

    /** sync vivante : nouvelle structure de radeau reçue du serveur. */
    public void updatePreview(RaftPreviewPayload p) {
        this.view = RaftMiniature.build(p.status(), p.total(), p.rel(), p.stateIds(), this.view);
    }

    @Override
    public void removed() {
        super.removed();
        if (view != null) { view.close(); view = null; }   // libère la VRAM du maillage
    }

    /** texte traduit à la fonte Harbor (harbor:smooth). */
    private static Text tk(String key, Object... args) {
        return Text.translatable(key, args).setStyle(FONT);
    }

    @Override
    protected void init() {
        if (openedAt == 0) openedAt = Util.getMeasuringTimeMs();
        lastFrameMs = Util.getMeasuringTimeMs();
        if (!opened) {
            opened = true;
            sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f);
            requestPreview();
        }
        inviteField = new TextFieldWidget(textRenderer, 0, 0, 70, 12, Text.literal(""));
        // brun ~50 % pré-mélangé sur la plaque (les styles de texte n'ont pas d'alpha)
        inviteField.setPlaceholder(Text.translatable("harbor.ui.raft.invite_placeholder").setStyle(FONT.withColor(0xB88A5E)));
        inviteField.setDrawsBackground(false);
        inviteField.setMaxLength(16);
        inviteField.setEditableColor(0xFFEBD4);
        addDrawableChild(inviteField);
    }

    private void requestPreview() {
        if (client != null && client.getNetworkHandler() != null) {
            ClientPlayNetworking.send(gg.echelon.harbor.network.RaftPreviewRequestPayload.INSTANCE);
        }
    }

    /** re-scan léger toutes les ~2 s TANT QUE l'écran est ouvert. */
    @Override
    public void tick() {
        super.tick();
        if (++refreshTicks >= 40) {
            refreshTicks = 0;
            requestPreview();
        }
    }

    private void command(String cmd) {
        if (client != null && client.getNetworkHandler() != null) {
            client.getNetworkHandler().sendChatCommand(cmd);
        }
    }

    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : layer sombre peint en tête de render() (fade-in ~150 ms)
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        long now = Util.getMeasuringTimeMs();

        // ── layer sombre progressif au-dessus du jeu ──
        float fade = MathHelper.clamp((now - openedAt) / 150f, 0f, 1f);
        ctx.fill(0, 0, width, height, ((int) (fade * 0xB4) << 24));

        // rotation lente automatique (suspendue pendant un clic-glisser)
        long dt = Math.min(80, now - lastFrameMs);
        lastFrameMs = now;
        if (!dragging) yaw = MathHelper.wrapDegrees(yaw + dt * 0.012f);

        // ── panneau raftguiempty.png centré, ratio préservé. RÈGLE PARTAGÉE avec
        // LotoScreen (mêmes deux fractions) : les deux panneaux s'adaptent à
        // l'identique à toute résolution/échelle GUI — rien ne bouge séparément. ──
        float s = Math.min(0.84f * height / IMG_H, 0.90f * width / IMG_W);
        int dw = (int) (IMG_W * s), dh = (int) (IMG_H * s);
        int dx = (width - dw) / 2, dy = (int) ((height - dh) * 0.5f);
        ctx.drawTexture(TEX_PANEL, dx, dy, dw, dh, 0, 0, IMG_W, IMG_H, IMG_W, IMG_H);

        // intérieur orange (bords mesurés) en coordonnées écran
        int ix = dx + (int) (INT_L * s), iy = dy + (int) (INT_T * s);
        int iw = (int) ((INT_R - INT_L) * s), ih = (int) ((INT_B - INT_T) * s);
        int pad = Math.max(6, iw / 42);

        _goZone = _inviteZone = _viewZone = null;
        _kickZones.clear();
        _visitZones.clear();

        // ══ colonne gauche : la vitrine 3D sur sa plaque ═══════════════
        int lx = ix + pad, lw = (int) (iw * 0.56f) - pad;

        // nom du radeau / capitaine au-dessus de la plaque
        String owner = client != null && client.player != null
                ? client.player.getGameProfile().getName() : "";
        Text title = bold(tk("harbor.ui.raft.tab"));
        centered(ctx, title, lx + lw / 2, iy + 2, INK, 1.15f);
        if (!owner.isEmpty()) {
            centered(ctx, t("⚓ " + owner), lx + lw / 2, iy + 13, INK_SOFT, 1f);
        }

        // bouton bas de colonne : ALLER AU RADEAU / CRÉER (glossy)
        int bh = MathHelper.clamp((int) (ih * 0.115f), 18, 26);
        int bw = Math.min(lw - 4, (int) (bh * (GLOSS_W / (float) GLOSS_H)));
        int by = iy + ih - bh - 2;
        int bx = lx + (lw - bw) / 2;
        boolean goHov = HarborLayout.hit(mouseX, mouseY, bx, by, bw, bh);
        _goZone = new int[]{bx, by, bx + bw, by + bh, 0};
        drawTexButton(ctx, 0, bx, by, bw, bh,
                data.hasRaft() ? tr("harbor.ui.raft.go") : tr("harbor.ui.raft.create"),
                true, goHov, now);

        // stats posées entre plaque et bouton
        int statsTop = by - 42;

        // grande plaque raftshadow : le socle de la maquette
        int py0 = iy + 24;
        int ph = statsTop - 6 - py0;
        drawPlate(ctx, lx, py0, lw, ph);
        int vx = lx + 5, vy = py0 + 3, vw = lw - 10, vh = ph - 8;
        // ombre au sol : ancre la maquette (large et feutrée)
        HarborShaders.rrect(ctx, vx + vw / 2f - vw * 0.24f, vy + vh - vh * 0.22f,
                vw * 0.48f, vh * 0.13f, vh * 0.065f, GROUND_SHADOW, 6f, 0);

        byte st = view == null ? RaftPreviewPayload.LOADING : view.status;
        if (view != null && !view.isEmpty()) {
            RaftMiniature.render(ctx, vx, vy, vw, vh, view, yaw, pitch, zoom);
        } else {
            Text mt = tk(switch (st) {
                case RaftPreviewPayload.NONE -> "harbor.raft.empty.none";
                case RaftPreviewPayload.LOADING -> "harbor.raft.empty.loading";
                default -> "harbor.raft.empty.scan";
            });
            HarborLayout.label(ctx, textRenderer, mt, vx, vy, vw, vh, PLATE_CREAM);
        }
        ctx.drawText(textRenderer, tk("harbor.raft.hint"), vx + 4, vy + vh - 10, PLATE_SOFT, false);
        _viewZone = new int[]{vx, vy, vx + vw, vy + vh, 0};

        // ── état + stats sous la plaque
        Text badge = tk(switch (st) {
            case RaftPreviewPayload.SAILING -> "harbor.raft.status.sailing";
            case RaftPreviewPayload.DOCKED -> "harbor.raft.status.docked";
            case RaftPreviewPayload.NONE -> "harbor.raft.status.none";
            default -> "harbor.raft.status.loading";
        });
        int pw = textRenderer.getWidth(badge) + 16;
        boolean sailing = st == RaftPreviewPayload.SAILING;
        HarborShaders.rrect(ctx, lx, statsTop, pw, 14, 7, sailing ? SAILING_BG : INK);
        HarborLayout.label(ctx, textRenderer, badge, lx, statsTop, pw, 14, BTN_CREAM);

        int blocks = view == null ? 0 : view.total;
        final int max = gg.echelon.harbor.game.Rafts.MAX_RAFT_BLOCKS;
        HarborLayout.left(ctx, textRenderer, tk("harbor.raft.blocks", blocks),
                lx + pw + 8, statsTop, 14, INK);
        // jauge d'occupation : remplissage en retrait de 1 px dans sa piste
        HarborShaders.rrect(ctx, lx, statsTop + 18, lw, 5, 2.5f, TRACK);
        float frac = MathHelper.clamp(blocks / (float) max, 0f, 1f);
        if (frac > 0f) HarborShaders.rrect(ctx, lx + 1, statsTop + 19,
                Math.max(3f, (lw - 2) * frac), 3, 1.5f,
                blocks > max * 0.9f ? RED : HarborLayout.GREEN);

        String dims = view == null || view.isEmpty()
                ? "—" : view.dimX + " × " + view.dimY + " × " + view.dimZ;
        ctx.drawText(textRenderer, tk("harbor.raft.stats", dims, view == null ? 0 : view.chests),
                lx, statsTop + 28, INK_SOFT, false);

        // ══ colonne droite : équipage + radeaux amis ════════════════════
        int rx = lx + lw + pad, rw = ix + iw - pad - rx;

        ctx.drawText(textRenderer, bold(t(tr("harbor.ui.raft.crew", data.members().size()))),
                rx, iy + 2, INK, false);
        int cy = iy + 14;
        int ch = Math.max(30, Math.min(data.members().size(), 4) * 15 + 10);
        drawPlate(ctx, rx, cy, rw, ch);
        if (data.members().isEmpty()) {
            ctx.drawText(textRenderer, t(tr("harbor.ui.raft.crew_empty")), rx + 6, cy + ch / 2 - 4,
                    PLATE_SOFT, false);
        } else {
            for (int i = 0; i < data.members().size() && i < 4; i++) {
                int ry = cy + 5 + i * 15;
                boolean hov = HarborLayout.hit(mouseX, mouseY, rx + rw - 28, ry, 24, 12);
                HarborLayout.left(ctx, textRenderer,
                        t(clip("• " + data.members().get(i), rw - 40)), rx + 6, ry, 12,
                        PLATE_CREAM);
                HarborShaders.rrect(ctx, rx + rw - 28, ry, 24, 12, 6, hov ? RED : KICK_IDLE);
                HarborLayout.label(ctx, textRenderer, t("✖"), rx + rw - 28, ry, 24, 12, BTN_CREAM);
                _kickZones.add(new int[]{rx + rw - 28, ry, rx + rw - 4, ry + 12, i});
            }
        }

        // champ d'invitation + bouton INVITER (glossy à ratio natif)
        int fy = cy + ch + 6;
        int ibw = Math.min(56, (int) (rw * 0.42f));
        int ibh = Math.max(13, (int) (ibw * (GLOSS_H / (float) GLOSS_W)));
        int fw = rw - ibw - 6;
        int fh = Math.max(16, ibh);
        // logement du champ : creux brun sur l'orange
        HarborShaders.rrect(ctx, rx, fy, fw, fh, fh / 2f, 0x594A2E1B);
        HarborLayout.left(ctx, textRenderer, t("👤"), rx + 5, fy, fh, INK);
        inviteField.setX(rx + 16);
        inviteField.setY(fy + (fh - 8) / 2);
        inviteField.setWidth(fw - 22);
        boolean invHov = HarborLayout.hit(mouseX, mouseY, rx + fw + 6, fy + (fh - ibh) / 2, ibw, ibh);
        _inviteZone = new int[]{rx + fw + 6, fy + (fh - ibh) / 2, rx + rw, fy + (fh + ibh) / 2, 0};
        drawTexButton(ctx, 1, rx + fw + 6, fy + (fh - ibh) / 2, ibw, ibh,
                tr("harbor.ui.raft.invite"), true, invHov, now);

        // ── radeaux amis
        int gy = fy + fh + 7;
        ctx.drawText(textRenderer, bold(t(tr("harbor.ui.raft.guest_of", data.friendRafts().size()))),
                rx, gy, INK, false);
        int gListY = gy + 12;
        int gh = Math.max(24, iy + ih - 2 - gListY);
        drawPlate(ctx, rx, gListY, rw, gh);
        if (data.friendRafts().isEmpty()) {
            ctx.drawText(textRenderer, t(tr("harbor.ui.raft.guest_empty")), rx + 6, gListY + gh / 2 - 4,
                    PLATE_SOFT, false);
        } else {
            for (int i = 0; i < data.friendRafts().size() && i < 5; i++) {
                int ry = gListY + 4 + i * 15;
                if (ry + 13 > gListY + gh) break;
                String name = data.friendRafts().get(i);
                boolean hov = HarborLayout.hit(mouseX, mouseY, rx + 2, ry, rw - 4, 13);
                if (hov) HarborShaders.rrect(ctx, rx + 2, ry, rw - 4, 13, 6.5f, 0x26FFE0BF);
                HarborLayout.left(ctx, textRenderer, t(clip("⛵ " + name, rw - 24)), rx + 6, ry, 13,
                        PLATE_CREAM);
                if (hov) HarborLayout.right(ctx, textRenderer, t("→"), rx + rw - 6, ry, 13, BTN_CREAM);
                _visitZones.add(new int[]{rx + 2, ry, rx + rw - 2, ry + 13, i});
            }
        }

        super.render(ctx, mouseX, mouseY, delta);

        // ── logo « RAFT » : dessiné EN DERNIER, par-dessus tout le contenu du
        // panneau — l'artiste a séparé le wordmark du cadre exprès pour qu'il
        // ne soit plus jamais recouvert. Centré, dépasse au-dessus du cadre,
        // les crocs plongent légèrement dans le bandeau de titre.
        int logoW = (int) (dw * 0.40f), logoH = (int) (logoW * (LOGO_H / (float) LOGO_W));
        int logoX = dx + dw / 2 - logoW / 2;
        int logoBottom = dy + (int) (INT_T * s) + (int) (logoH * 0.34f);
        int logoY = logoBottom - logoH;
        ctx.drawTexture(TEX_LOGO, logoX, logoY, logoW, logoH, 0, 0, LOGO_W, LOGO_H, LOGO_W, LOGO_H);
    }

    // ── plaque raftshadow étirée : le socle de chaque bloc de contenu ──
    private void drawPlate(DrawContext ctx, int x, int y, int w, int h) {
        ctx.drawTexture(TEX_SHADOW, x, y, w, h, 0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
    }

    // ── bouton PNG : glossy (raftbutton1) au repos/hover, plat (raftbutton)
    //    enfoncé ~130 ms après clic et pour les états désactivés. Chaque état
    //    est dessiné à SON ratio natif, même largeur, même centre vertical. ──
    private void drawTexButton(DrawContext ctx, int id, int x, int y, int w, int h,
                               String label, boolean enabled, boolean hov, long now) {
        boolean pressed = !enabled || (pressedId == id && now - pressedAt < 130);
        int cy = y + h / 2;
        int dw = w, dh, dy;
        if (pressed) {
            dh = (int) (w * (FLAT_H / (float) FLAT_W));
            dy = cy - dh / 2 + 1;   // enfoncé d'1 px
            ctx.drawTexture(TEX_BTN_FLAT, x, dy, dw, dh, 0, 0, FLAT_W, FLAT_H, FLAT_W, FLAT_H);
            if (!enabled) HarborShaders.rrect(ctx, x + 1, dy + 1, dw - 2, dh - 2, dh / 2.6f, 0x66504438);
        } else {
            dh = (int) (w * (GLOSS_H / (float) GLOSS_W));
            dy = cy - dh / 2;
            ctx.drawTexture(TEX_BTN_GLOSS, x, dy, dw, dh, 0, 0, GLOSS_W, GLOSS_H, GLOSS_W, GLOSS_H);
            // légère montée de luminosité au survol
            if (hov) HarborShaders.rrect(ctx, x + 2, dy + 2, dw - 4, dh - 4, dh / 2.6f, 0x2BFFFFFF);
        }
        Text t = bold(t(label));
        float sc = Math.min(1f, (dw - 14) / (float) Math.max(1, textRenderer.getWidth(t)));
        ctx.getMatrices().push();
        ctx.getMatrices().translate(x + dw / 2f, dy + dh / 2f, 0);
        ctx.getMatrices().scale(sc, sc, 1f);
        ctx.drawText(textRenderer, t, -textRenderer.getWidth(t) / 2, -textRenderer.fontHeight / 2,
                enabled ? BTN_CREAM : BTN_DIM, false);
        ctx.getMatrices().pop();
    }

    /** texte centré horizontalement, échelle libre. */
    private void centered(DrawContext ctx, Text t, int x, int y, int color, float sc) {
        ctx.getMatrices().push();
        ctx.getMatrices().translate(x, y, 0);
        ctx.getMatrices().scale(sc, sc, 1f);
        ctx.drawText(textRenderer, t, -textRenderer.getWidth(t) / 2, 0, color, false);
        ctx.getMatrices().pop();
    }

    private int[] _goZone, _inviteZone, _viewZone;
    private final List<int[]> _kickZones = new ArrayList<>();
    private final List<int[]> _visitZones = new ArrayList<>();

    private void press(int id) { pressedId = id; pressedAt = Util.getMeasuringTimeMs(); }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (in(_viewZone, mx, my)) {
            dragging = true;
            return true;
        }
        if (in(_goZone, mx, my)) {
            press(0);
            close();
            command("raft go");
            sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.2f);
            return true;
        }
        if (in(_inviteZone, mx, my)) {
            press(1);
            String name = inviteField.getText().trim();
            if (!name.isEmpty()) {
                command("raft inviter " + name);
                inviteField.setText("");
                sfx(gg.echelon.harbor.HarborSounds.UI_REWARD, 1.3f);
            } else {
                sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.8f);
            }
            return true;
        }
        for (int[] z : _kickZones) {
            if (in(z, mx, my)) {
                command("raft kick " + data.members().get(z[4]));
                sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.9f);
                return true;
            }
        }
        for (int[] z : _visitZones) {
            if (in(z, mx, my)) {
                close();
                command("raft visiter " + data.friendRafts().get(z[4]));
                sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.4f);
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (dragging) {
            yaw = MathHelper.wrapDegrees(yaw + (float) dx * 0.9f);
            pitch = MathHelper.clamp(pitch + (float) dy * 0.5f, -10f, 78f);
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        dragging = false;
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double hAmount, double vAmount) {
        if (in(_viewZone, mx, my)) {
            zoom = MathHelper.clamp(zoom * (float) Math.pow(1.12, vAmount), 0.45f, 3.2f);
            return true;
        }
        return super.mouseScrolled(mx, my, hAmount, vAmount);
    }

    /** tronque un libellé variable à {@code maxW} px avec « … » (fonte smooth). */
    private String clip(String s, int maxW) {
        if (maxW <= 0 || textRenderer.getWidth(t(s)) <= maxW) return s;
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() > 1 && textRenderer.getWidth(t(sb + "…")) > maxW)
            sb.setLength(sb.length() - 1);
        return sb + "…";
    }

    private static boolean in(int[] z, double mx, double my) {
        return z != null && mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3];
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
