package gg.echelon.harbor.client;

import gg.echelon.harbor.network.VoiceRoomActionPayload;
import gg.echelon.harbor.network.VoiceRoomsPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static gg.echelon.harbor.client.HarborUi.t;
import static gg.echelon.harbor.client.HarborUi.tr;

/**
 * SALONS VOCAUX — plein écran, même DA codée que l'arbre de quêtes. Touche Y.
 *
 * <p>Ancienne forme : une fenêtre de 340×300 qui empilait dans la même colonne
 * la liste des salons, leurs membres, le formulaire de création et le champ
 * d'invitation. Tout se disputait la même largeur, et cliquer la ligne d'un
 * salon la REJOIGNAIT aussitôt — impossible de regarder qui s'y trouve sans
 * s'y connecter.</p>
 *
 * <p>Ici : les salons en cartes à gauche, le salon SÉLECTIONNÉ détaillé à
 * droite (membres, sourdine par personne, invitation), la création isolée en
 * pied de colonne. Consulter et rejoindre sont deux gestes distincts.</p>
 */
public class VoiceRoomsScreen extends Screen {

    /** dernier état reçu du serveur (rafraîchi en direct, lu aussi par le HUD). */
    public static volatile VoiceRoomsPayload DATA = new VoiceRoomsPayload(java.util.List.of(), -1);

    private static final int VEIL     = 0xF0081512;
    private static final int CARD     = 0xFF14302A;
    private static final int CARD_DIM = 0xFF0E241F;
    private static final int EDGE     = 0xFF3E7A68;
    private static final int INK      = 0xFFCFF5E4;
    private static final int INK_SOFT = 0xB3CFF5E4;
    private static final int MINT     = 0xFF5AE68C;
    private static final int GOLD     = 0xFFF2B33D;
    private static final int RED      = 0xFFE0736A;
    private static final int BAR_BG   = 0x6605100D;

    private static final int ROOM_H = 34;

    private TextFieldWidget nameField, inviteField;
    private boolean createPrivate = false;
    private int selected = -1;
    private float scroll, scrollTarget, maxScroll;

    private final List<int[]> roomZones = new ArrayList<>();
    private final List<Object[]> muteZones = new ArrayList<>();
    private int[] joinZone, leaveZone, createZone, privZone, inviteZone, closeZone, listRect;

    public VoiceRoomsScreen() { super(Text.translatable("harbor.ui.voice.title")); }

    @Override public boolean shouldPause() { return false; }
    @Override public void renderBackground(DrawContext ctx, int mx, int my, float delta) { }

    @Override
    protected void init() {
        nameField = new TextFieldWidget(textRenderer, 0, 0, 100, 14, Text.literal(""));
        nameField.setMaxLength(24);
        nameField.setDrawsBackground(false);
        nameField.setEditableColor(0xF2E9DA);
        nameField.setPlaceholder(t(tr("harbor.ui.voice.name_placeholder")).copy().withColor(0x7E96A2));
        addDrawableChild(nameField);

        inviteField = new TextFieldWidget(textRenderer, 0, 0, 100, 14, Text.literal(""));
        inviteField.setMaxLength(16);
        inviteField.setDrawsBackground(false);
        inviteField.setEditableColor(0xF2E9DA);
        inviteField.setPlaceholder(t(tr("harbor.ui.voice.invite_placeholder")).copy().withColor(0x7E96A2));
        addDrawableChild(inviteField);

        // op 4 = abonnement : le serveur pousse l'état tant que l'écran est ouvert
        ClientPlayNetworking.send(new VoiceRoomActionPayload((byte) 4, 0, ""));
    }

    private int indexOf(int id) {
        var rooms = DATA.rooms();
        for (int i = 0; i < rooms.size(); i++) if (rooms.get(i).id() == id) return i;
        return -1;
    }

    // ══ RENDU ═════════════════════════════════════════════════════════════

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        ctx.fill(0, 0, width, height, VEIL);
        roomZones.clear();
        muteZones.clear();
        joinZone = leaveZone = createZone = privZone = inviteZone = closeZone = null;

        int pad = Math.max(16, width / 40);
        ctx.drawText(textRenderer, HarborUi.big("SALONS VOCAUX"), pad, pad, INK, false);
        ctx.drawText(textRenderer, t("Rejoins un salon ou crée le tien. La sourdine n'affecte que toi."),
                pad, pad + 14, INK_SOFT, false);

        int cx = width - pad - 18, cyy = pad - 2, bh = 16;
        boolean chov = in(mouseX, mouseY, cx, cyy, 18, bh);
        HarborShaders.rrect(ctx, cx, cyy, 18, bh, bh / 2f, chov ? 0xFF6B2B24 : CARD);
        closeZone = new int[]{cx, cyy, cx + 18, cyy + bh};
        ctx.draw();
        HarborLayout.label(ctx, textRenderer, t("✕"), cx, cyy, 18, bh, INK);

        int top = pad + 40, bot = height - pad;
        int colW = Math.min(300, Math.max(180, width * 2 / 5));
        int formTop = bot - 20;
        int listBot = formTop - 10;

        var rooms = DATA.rooms();
        if (selected < 0 || indexOf(selected) < 0) {
            selected = DATA.myRoom() >= 0 ? DATA.myRoom() : (rooms.isEmpty() ? -1 : rooms.get(0).id());
        }

        // ══ COLONNE DES SALONS ══
        listRect = new int[]{pad, top, pad + colW, listBot};
        maxScroll = Math.max(0, rooms.size() * (ROOM_H + 6) - (listBot - top));
        scrollTarget = MathHelper.clamp(scrollTarget, 0, maxScroll);
        scroll += (scrollTarget - scroll) * 0.35f;
        if (Math.abs(scrollTarget - scroll) < 0.5f) scroll = scrollTarget;
        int off = Math.round(scroll);

        if (rooms.isEmpty()) {
            ctx.drawText(textRenderer, t("Aucun salon ouvert."), pad, top + 4, INK_SOFT, false);
        }
        ctx.enableScissor(pad, top, pad + colW, listBot);
        for (int i = 0; i < rooms.size(); i++) {
            var r = rooms.get(i);
            int ry = top + i * (ROOM_H + 6) - off;
            if (ry + ROOM_H < top || ry > listBot) continue;
            boolean sel = r.id() == selected, mine = r.id() == DATA.myRoom();
            HarborShaders.rrect(ctx, pad, ry, colW, ROOM_H, 9f, mine ? CARD : CARD_DIM);
            HarborShaders.outline(ctx, pad, ry, colW, ROOM_H, 9f, sel ? 2.4f : 1.2f,
                    mine || sel ? MINT : EDGE);
            roomZones.add(new int[]{pad, ry, pad + colW, ry + ROOM_H, r.id()});
        }
        ctx.draw();
        for (int i = 0; i < rooms.size(); i++) {
            var r = rooms.get(i);
            int ry = top + i * (ROOM_H + 6) - off;
            if (ry + ROOM_H < top || ry > listBot) continue;
            boolean mine = r.id() == DATA.myRoom();
            ctx.drawText(textRenderer, t((r.isPrivate() ? "🔒 " : "🔊 ") + r.name()),
                    pad + 10, ry + 7, mine ? MINT : INK, false);
            int n = r.members().size();
            ctx.drawText(textRenderer, t(n + (n > 1 ? " connectés" : " connecté")),
                    pad + 10, ry + 19, INK_SOFT, false);
            if (mine) {
                String here = "● ICI";
                ctx.drawText(textRenderer, t(here),
                        pad + colW - 10 - textRenderer.getWidth(t(here)), ry + 7, MINT, false);
            }
        }
        ctx.disableScissor();
        if (maxScroll > 0) {
            int sx = pad + colW - 3, sh = listBot - top;
            float frac = sh / (float) (sh + maxScroll);
            float th = Math.max(18, sh * frac);
            HarborShaders.rrect(ctx, sx, top, 3, sh, 1.5f, BAR_BG);
            HarborShaders.rrect(ctx, sx, top + (sh - th) * (scroll / maxScroll), 3, th, 1.5f, 0x995AE68C);
        }

        // ── création, isolée sous la liste ──
        int fw = colW - 86;
        HarborShaders.rrect(ctx, pad, formTop, fw, 20, 7f, 0xE00D161E, 0, 0, 0.07f);
        HarborShaders.outline(ctx, pad, formTop, fw, 20, 7f, 1.1f, 0x40FFFFFF);
        boolean phov = in(mouseX, mouseY, pad + fw + 6, formTop, 22, 20);
        HarborShaders.rrect(ctx, pad + fw + 6, formTop, 22, 20, 7f,
                createPrivate ? GOLD : (phov ? CARD : CARD_DIM));
        HarborShaders.outline(ctx, pad + fw + 6, formTop, 22, 20, 7f, 1.2f, EDGE);
        privZone = new int[]{pad + fw + 6, formTop, pad + fw + 28, formTop + 20};
        boolean nhov = in(mouseX, mouseY, pad + fw + 34, formTop, 52, 20);
        HarborShaders.rrect(ctx, pad + fw + 34, formTop, 52, 20, 9f, nhov ? 0xFFFFD060 : GOLD);
        createZone = new int[]{pad + fw + 34, formTop, pad + fw + 86, formTop + 20};
        ctx.draw();
        HarborLayout.label(ctx, textRenderer, t("🔒"), pad + fw + 6, formTop, 22, 20,
                createPrivate ? 0xFF3A2410 : INK_SOFT);
        HarborLayout.label(ctx, textRenderer, HarborUi.bold(t("CRÉER")),
                pad + fw + 34, formTop, 52, 20, 0xFF3A2410);
        nameField.setX(pad + 6);
        nameField.setY(formTop + 3);
        nameField.setWidth(Math.max(40, fw - 12));

        // ══ PANNEAU DU SALON SÉLECTIONNÉ ══
        int panX = pad + colW + 16, panW = width - pad - panX;
        HarborLayout.panel(ctx, panX, top, panW, bot - top);
        ctx.draw();

        int idx = indexOf(selected);
        if (idx < 0) {
            inviteField.visible = false;
            HarborLayout.label(ctx, textRenderer, t("Sélectionne un salon à gauche"),
                    panX, top + (bot - top) / 2 - 6, panW, 12, INK_SOFT);
            super.render(ctx, mouseX, mouseY, delta);
            return;
        }
        var room = rooms.get(idx);
        boolean here = room.id() == DATA.myRoom();
        int tx = panX + 18, ty = top + 14, tw = panW - 36;

        ctx.drawText(textRenderer, HarborUi.bold(t((room.isPrivate() ? "🔒 " : "🔊 ") + room.name())),
                tx, ty, here ? MINT : INK, false);
        ty += 14;
        ctx.drawText(textRenderer, t(room.isPrivate() ? "Salon privé — sur invitation" : "Salon public"),
                tx, ty, INK_SOFT, false);
        ty += 20;
        ctx.drawText(textRenderer, HarborUi.bold(t("MEMBRES")), tx, ty, INK, false);
        ty += 14;

        UUID self = client != null && client.player != null ? client.player.getUuid() : null;
        int memberBot = bot - 90;
        for (var m : room.members()) {
            if (ty > memberBot) break;
            boolean muted = Voice.MUTED.contains(m.id());
            boolean isSelf = m.id().equals(self);
            HarborShaders.rrect(ctx, tx, ty, tw, 18, 6f, isSelf ? CARD : CARD_DIM);
            ctx.draw();
            ctx.drawText(textRenderer, t(m.name()), tx + 8, ty + 5, isSelf ? MINT : INK, false);
            if (!isSelf) {
                // sourdine PAR PERSONNE, purement locale : elle ne change que
                // ce que CE client entend, jamais ce que les autres reçoivent.
                int bw = 56, bx = tx + tw - bw - 6;
                boolean mhov = in(mouseX, mouseY, bx, ty + 2, bw, 14);
                HarborShaders.rrect(ctx, bx, ty + 2, bw, 14, 7f, muted ? 0xFF4A1F1B : CARD);
                HarborShaders.outline(ctx, bx, ty + 2, bw, 14, 7f, 1.1f, muted ? RED : EDGE);
                muteZones.add(new Object[]{bx, ty + 2, bw, 14, m.id()});
                ctx.draw();
                HarborLayout.label(ctx, textRenderer, t(muted ? "COUPÉ" : "couper"),
                        bx, ty + 2, bw, 14, muted ? RED : (mhov ? INK : INK_SOFT));
            }
            ty += 22;
        }

        // ── invitation : seulement dans MON salon privé ──
        int iy = bot - 26;
        boolean canInvite = here && room.isPrivate();
        inviteField.visible = canInvite;
        if (canInvite) {
            int ifw = tw - 62;
            HarborShaders.rrect(ctx, tx, iy, ifw, 20, 7f, 0xE00D161E, 0, 0, 0.07f);
            HarborShaders.outline(ctx, tx, iy, ifw, 20, 7f, 1.1f, 0x40FFFFFF);
            boolean ihov = in(mouseX, mouseY, tx + ifw + 6, iy, 56, 20);
            HarborShaders.rrect(ctx, tx + ifw + 6, iy, 56, 20, 9f, ihov ? 0xFF1E4038 : CARD);
            HarborShaders.outline(ctx, tx + ifw + 6, iy, 56, 20, 9f, 1.2f, EDGE);
            inviteZone = new int[]{tx + ifw + 6, iy, tx + ifw + 62, iy + 20};
            ctx.draw();
            HarborLayout.label(ctx, textRenderer, t("INVITER"), tx + ifw + 6, iy, 56, 20, INK);
            inviteField.setX(tx + 6);
            inviteField.setY(iy + 3);
            inviteField.setWidth(Math.max(40, ifw - 12));
            iy -= 26;
        }

        // ── rejoindre / quitter ──
        int bh2 = 22, by2 = iy - bh2 - 4;
        boolean hov = in(mouseX, mouseY, tx, by2, tw, bh2);
        if (here) {
            HarborShaders.rrect(ctx, tx, by2, tw, bh2, bh2 / 2f, hov ? 0xFF6B2B24 : CARD);
            HarborShaders.outline(ctx, tx, by2, tw, bh2, bh2 / 2f, 1.4f, RED);
            leaveZone = new int[]{tx, by2, tx + tw, by2 + bh2};
            ctx.draw();
            HarborLayout.label(ctx, textRenderer, HarborUi.bold(t("QUITTER LE SALON")), tx, by2, tw, bh2, RED);
        } else {
            HarborShaders.rrect(ctx, tx, by2 + 2, tw, bh2, bh2 / 2f, 0xFF6E4A12);
            HarborShaders.rrect(ctx, tx, by2 + (hov ? 1 : 0), tw, bh2, bh2 / 2f, hov ? 0xFFFFD060 : GOLD);
            joinZone = new int[]{tx, by2, tx + tw, by2 + bh2};
            ctx.draw();
            HarborLayout.label(ctx, textRenderer, HarborUi.bold(t("REJOINDRE")), tx, by2, tw, bh2, 0xFF3A2410);
        }

        super.render(ctx, mouseX, mouseY, delta);
    }

    // ══ ENTRÉES ═══════════════════════════════════════════════════════════

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        for (Object[] z : muteZones) {
            if (in(mx, my, (int) z[0], (int) z[1], (int) z[2], (int) z[3])) {
                UUID id = (UUID) z[4];
                if (!Voice.MUTED.remove(id)) Voice.MUTED.add(id);
                click();
                return true;
            }
        }
        // SÉLECTION seulement : cliquer un salon ne le rejoint plus.
        for (int[] z : roomZones) {
            if (mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3]) {
                selected = z[4];
                click();
                return true;
            }
        }
        if (hit(joinZone, mx, my)) {
            ClientPlayNetworking.send(new VoiceRoomActionPayload((byte) 1, selected, ""));
            click();
            return true;
        }
        if (hit(leaveZone, mx, my)) {
            ClientPlayNetworking.send(new VoiceRoomActionPayload((byte) 2, 0, ""));
            click();
            return true;
        }
        if (hit(privZone, mx, my)) { createPrivate = !createPrivate; click(); return true; }
        if (hit(createZone, mx, my)) {
            if (!nameField.getText().isBlank()) {
                ClientPlayNetworking.send(new VoiceRoomActionPayload((byte) 0,
                        createPrivate ? 1 : 0, nameField.getText().strip()));
                nameField.setText("");
                click();
            }
            return true;
        }
        if (hit(inviteZone, mx, my)) {
            if (!inviteField.getText().isBlank()) {
                ClientPlayNetworking.send(new VoiceRoomActionPayload((byte) 3, 0,
                        inviteField.getText().strip()));
                inviteField.setText("");
                click();
            }
            return true;
        }
        if (hit(closeZone, mx, my)) { close(); return true; }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double hx, double vy) {
        if (listRect != null && mx >= listRect[0] && mx <= listRect[2]
                && my >= listRect[1] && my <= listRect[3]) {
            scrollTarget = MathHelper.clamp(scrollTarget - (float) vy * 30f, 0, maxScroll);
        }
        return true;
    }

    private void click() {
        MinecraftClient c = MinecraftClient.getInstance();
        if (c.player != null) {
            c.player.playSound(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.4f, 1.7f);
        }
    }

    private static boolean hit(int[] z, double mx, double my) {
        return z != null && mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3];
    }

    private static boolean in(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }
}
