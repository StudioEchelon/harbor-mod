package gg.echelon.harbor.client;

import gg.echelon.harbor.network.VoiceRoomActionPayload;
import gg.echelon.harbor.network.VoiceRoomsPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.UUID;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * SALONS VOCAUX — le petit Discord en jeu : liste des salons, membres avec
 * indicateur "parle", création (publique/privée), invitations, mute individuel.
 * Touche Y.
 *
 * <p>Rendu 100 % kit Harbor : carte {@link HarborUi#panel} + formes SDF
 * ({@link HarborShaders}) et métriques {@link HarborLayout} — zéro
 * {@code ctx.fill()}, zéro hex hors palette.</p>
 */
public class VoiceRoomsScreen extends Screen {

    /** dernier état reçu du serveur (rafraîchi en direct pendant que l'écran est ouvert). */
    public static volatile VoiceRoomsPayload DATA = new VoiceRoomsPayload(java.util.List.of(), -1);

    private static final int W = 340, H = 300;

    /** hauteur UNIQUE d'une ligne de salon (dessin ET avance du curseur). */
    private static final int ROOM_H = 24;
    /** hauteur UNIQUE d'une ligne de membre. */
    private static final int MEMBER_H = 16;
    /** côté d'un bouton-icône (mute / haut-parleur). */
    private static final int ICON = 14;
    /** voile nuit posé sur le monde. */
    private static final int VEIL = 0xA8000A08;
    /** anneau de focus d'un champ de saisie. */
    private static final int FOCUS = (HarborUi.TEAL & 0xFFFFFF) | 0xCC000000;

    private TextFieldWidget nameField;
    private TextFieldWidget inviteField;
    private boolean createPrivate = false;
    private float scrollF = 0, scrollTarget = 0;
    private long openedAt;

    public VoiceRoomsScreen() { super(Text.translatable("harbor.ui.voice.title")); }

    private int px() { return width / 2 - W / 2; }
    private int py() { return height / 2 - H / 2; }

    // ── géométrie partagée rendu / hit-test ────────────────────────────────
    /** bord gauche du contenu. */
    private int lx(int x) { return x + HarborLayout.PAD; }
    /** bord droit du contenu (panel() dessine W-3 de large). */
    private int rx(int x) { return x + W - 3 - HarborLayout.PAD; }
    /** largeur intérieure utile. */
    private int innerW(int x) { return rx(x) - lx(x); }
    /** Y de la barre d'action du bas. */
    private int barY(int y) { return y + H - 52; }

    @Override
    protected void init() {
        openedAt = Util.getMeasuringTimeMs();
        int fx = lx(px()) + 6, fy = barY(py()) + (HarborLayout.BTN_H - 14) / 2;
        nameField = new TextFieldWidget(textRenderer, fx, fy, 120, 14, Text.literal(""));
        nameField.setMaxLength(24);
        nameField.setDrawsBackground(false);
        nameField.setEditableColor(0xF2E9DA);
        nameField.setPlaceholder(t(tr("harbor.ui.voice.name_placeholder")).copy().withColor(CYAN_PALE & 0xFFFFFF));
        addDrawableChild(nameField);
        inviteField = new TextFieldWidget(textRenderer, fx, fy, 120, 14, Text.literal(""));
        inviteField.setMaxLength(16);
        inviteField.setDrawsBackground(false);
        inviteField.setEditableColor(0xF2E9DA);
        inviteField.setPlaceholder(t(tr("harbor.ui.voice.invite_placeholder")).copy().withColor(CYAN_PALE & 0xFFFFFF));
        addDrawableChild(inviteField);
        ClientPlayNetworking.send(new VoiceRoomActionPayload((byte) 4, 0, ""));
    }

    private VoiceRoomsPayload.Room myRoom() {
        for (var r : DATA.rooms()) if (r.id() == DATA.myRoom()) return r;
        return null;
    }

    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : fond peint en tête de render(), sinon super.render() le repeindrait par-dessus l'UI
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        // voile plein écran : forme SDF grainée (plus de ctx.fill dur)
        HarborShaders.rrect(ctx, -8, -8, width + 16, height + 16, 0, VEIL, 0, 0, 0.06f);
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 220f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);
        int x = px(), y = py() + (int) ((1 - open) * 18);
        int lx = lx(x), rx = rx(x), inner = innerW(x);
        var me = MinecraftClient.getInstance().player;
        var mine = myRoom();
        boolean owner = mine != null && me != null && mine.owner().equals(me.getUuid());

        panel(ctx, x, y, W, H);

        // ── titre + pastille de comptage
        String count = tr("harbor.ui.voice.count", DATA.rooms().size());
        int badgeW = HarborLayout.badge(ctx, textRenderer, count, rx, y + 12, 16, CREAM);
        HarborLayout.title(ctx, textRenderer, lx, y + 10,
                tr("harbor.ui.voice.headline"), inner - badgeW - HarborLayout.GAP, INK);

        // ── liste des salons + membres (zone CREUSÉE + scroll)
        int ly = y + 44, lh = barY(y) - HarborLayout.GAP - ly;
        HarborShaders.rrect(ctx, lx - 6, ly - 4, inner + 12, lh + 8, HarborLayout.RADIUS,
                HarborLayout.SLOT_BG);
        HarborShaders.embossInset(ctx, lx - 6, ly - 4, inner + 12, lh + 8, HarborLayout.RADIUS);

        scrollF = MathHelper.lerp(0.35f, scrollF, scrollTarget);
        ctx.enableScissor(lx - 6, ly, rx + 6, ly + lh);
        int cy = ly - (int) scrollF;
        this._rowZones.clear();
        this._muteZones.clear();
        if (DATA.rooms().isEmpty()) {
            HarborLayout.left(ctx, textRenderer, tr("harbor.ui.voice.empty"), lx, cy, ROOM_H, DIM);
        }
        for (var r : DATA.rooms()) {
            boolean isMine = r.id() == DATA.myRoom();
            boolean hover = HarborLayout.hit(mouseX, mouseY, lx, cy, inner, ROOM_H)
                    && mouseY >= ly && mouseY <= ly + lh;

            // ligne à hauteur CONSTANTE, états sélection / survol du kit
            HarborLayout.rowBg(ctx, lx, cy, inner, ROOM_H, isMine, hover);
            if (isMine) HarborShaders.rrect(ctx, lx + 4, cy + 5, 3, ROOM_H - 10, 1.5f, HarborLayout.GREEN);

            String n = r.members().size() + "";
            int nw = textRenderer.getWidth(t(n));
            // le nom long est TRONQUÉ à la largeur disponible (plus de débordement)
            int nameMax = inner - 14 - nw - 18;
            String label = r.isPrivate() ? "🔒 " : "🔊 ";
            String name = textRenderer.trimToWidth(r.name(),
                    Math.max(8, nameMax - textRenderer.getWidth(t(label))));
            if (!name.equals(r.name())) name = name + "…";
            HarborLayout.left(ctx, textRenderer, label + name, lx + 12, cy, ROOM_H,
                    isMine ? HarborLayout.GOLD : INK);
            HarborLayout.right(ctx, textRenderer, n, rx - 6, cy, ROOM_H, GOLD);

            if (!isMine) _rowZones.add(new int[]{lx, cy, inner, ROOM_H, r.id()});
            cy += ROOM_H;

            // membres
            for (var m : r.members()) {
                boolean speaking = Voice.ACTIVE.containsKey(m.id())
                        && now - Voice.ACTIVE.get(m.id()) < 350;
                boolean muted = Voice.MUTED.contains(m.id());
                // pastille "parle" : petit rond SDF (plus de carré de 4 px)
                HarborShaders.rrect(ctx, lx + 20, cy + MEMBER_H / 2f - 2.5f, 5, 5, 2.5f,
                        speaking ? HarborLayout.GREEN : ((INK & 0xFFFFFF) | 0x44000000));
                boolean self = me != null && m.id().equals(me.getUuid());
                HarborLayout.left(ctx, textRenderer,
                        m.name() + (self ? "  " + tr("harbor.ui.voice.you") : ""),
                        lx + 32, cy, MEMBER_H, self ? TEAL : DIM);
                if (!self) {
                    int ix = rx - ICON, iy = cy + (MEMBER_H - ICON) / 2;
                    boolean ihov = HarborLayout.hit(mouseX, mouseY, ix, iy, ICON, ICON)
                            && mouseY >= ly && mouseY <= ly + lh;
                    // cible cliquable VISIBLE + état survol (avant : glyphe nu)
                    HarborLayout.iconButton(ctx, textRenderer, ix, iy, ICON,
                            muted ? "🔇" : "🔊", ihov, muted ? RED : TEAL);
                    _muteZones.add(new Object[]{ix, iy, ICON, ICON, m.id()});
                }
                cy += MEMBER_H;
            }
            cy += HarborLayout.GAP;
        }
        ctx.disableScissor();

        // ── barre du bas : créer / inviter + quitter
        int by = barY(y), bh = HarborLayout.BTN_H;
        if (mine == null) {
            int fw = 132, pw = 62, cw = inner - fw - pw - HarborLayout.GAP * 2;
            field(ctx, nameField, lx, by, fw, bh);
            nameField.setX(lx + 6);
            nameField.setY(by + (bh - 14) / 2);
            nameField.setWidth(fw - 12);

            int pxx = lx + fw + HarborLayout.GAP;
            this._privZone = new int[]{pxx, by, pw, bh};
            HarborLayout.button(ctx, textRenderer, pxx, by, pw, bh,
                    (createPrivate ? "☑ " : "☐ ") + tr("harbor.ui.voice.private"),
                    HarborLayout.hit(mouseX, mouseY, pxx, by, pw, bh), true,
                    createPrivate ? HarborUi.TEAL : HarborUi.DIM);

            int axx = pxx + pw + HarborLayout.GAP;
            this._actionZone = new int[]{axx, by, cw, bh};
            HarborLayout.button(ctx, textRenderer, axx, by, cw, bh, tr("harbor.ui.voice.create"),
                    HarborLayout.hit(mouseX, mouseY, axx, by, cw, bh),
                    !nameField.getText().isBlank(), HarborLayout.GREEN);
            this._inviteZone = null;
            inviteField.visible = false;
            nameField.visible = true;
        } else {
            nameField.visible = false;
            int lw = owner ? 75 : 88;
            int lxx = rx - lw;
            if (owner) {
                int fw = 132, iw = inner - fw - lw - HarborLayout.GAP * 2;
                field(ctx, inviteField, lx, by, fw, bh);
                inviteField.setX(lx + 6);
                inviteField.setY(by + (bh - 14) / 2);
                inviteField.setWidth(fw - 12);
                inviteField.visible = true;
                int ixx = lx + fw + HarborLayout.GAP;
                this._inviteZone = new int[]{ixx, by, iw, bh};
                HarborLayout.button(ctx, textRenderer, ixx, by, iw, bh, tr("harbor.ui.voice.invite"),
                        HarborLayout.hit(mouseX, mouseY, ixx, by, iw, bh),
                        !inviteField.getText().isBlank(), HarborUi.CYAN);
            } else {
                inviteField.visible = false;
                this._inviteZone = null;
            }
            this._privZone = null;
            this._actionZone = new int[]{lxx, by, lw, bh};
            HarborLayout.button(ctx, textRenderer, lxx, by, lw, bh, tr("harbor.ui.voice.leave"),
                    HarborLayout.hit(mouseX, mouseY, lxx, by, lw, bh), true, HarborUi.RED);
        }
        HarborLayout.left(ctx, textRenderer, mine == null
                        ? tr("harbor.ui.voice.hint_join")
                        : tr("harbor.ui.voice.hint_in_room"),
                lx, y + H - 28, HarborLayout.TEXT_H + 4, DIM);
        super.render(ctx, mouseX, mouseY, delta);
    }

    /** champ de saisie : cuve CREUSÉE + ANNEAU DE FOCUS quand le champ a le focus. */
    private void field(DrawContext ctx, TextFieldWidget f, int fx, int fy, int fw, int fh) {
        HarborShaders.rrect(ctx, fx, fy, fw, fh, 6, HarborLayout.NAVY);
        HarborShaders.embossInset(ctx, fx, fy, fw, fh, 6);
        if (f.isFocused()) HarborShaders.outline(ctx, fx, fy, fw, fh, 6, 1.4f, FOCUS);
    }

    private final java.util.List<int[]> _rowZones = new java.util.ArrayList<>();
    private final java.util.List<Object[]> _muteZones = new java.util.ArrayList<>();
    private int[] _privZone, _actionZone, _inviteZone;

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        for (Object[] z : _muteZones) {
            if (HarborLayout.hit(mx, my, (int) z[0], (int) z[1], (int) z[2], (int) z[3])) {
                UUID id = (UUID) z[4];
                if (!Voice.MUTED.remove(id)) Voice.MUTED.add(id);
                click();
                return true;
            }
        }
        for (int[] z : _rowZones) {
            if (HarborLayout.hit(mx, my, z[0], z[1], z[2], z[3])) {
                ClientPlayNetworking.send(new VoiceRoomActionPayload((byte) 1, z[4], ""));
                click();
                return true;
            }
        }
        if (_privZone != null && HarborLayout.hit(mx, my, _privZone[0], _privZone[1], _privZone[2], _privZone[3])) {
            createPrivate = !createPrivate;
            click();
            return true;
        }
        if (_actionZone != null && HarborLayout.hit(mx, my, _actionZone[0], _actionZone[1], _actionZone[2], _actionZone[3])) {
            if (myRoom() == null) {
                if (!nameField.getText().isBlank()) {
                    ClientPlayNetworking.send(new VoiceRoomActionPayload((byte) 0,
                            createPrivate ? 1 : 0, nameField.getText().strip()));
                    nameField.setText("");
                    click();
                }
            } else {
                ClientPlayNetworking.send(new VoiceRoomActionPayload((byte) 2, 0, ""));
                click();
            }
            return true;
        }
        if (_inviteZone != null && HarborLayout.hit(mx, my, _inviteZone[0], _inviteZone[1], _inviteZone[2], _inviteZone[3])) {
            if (!inviteField.getText().isBlank()) {
                ClientPlayNetworking.send(new VoiceRoomActionPayload((byte) 3, 0,
                        inviteField.getText().strip()));
                inviteField.setText("");
                click();
            }
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    private void click() {
        var c = MinecraftClient.getInstance();
        if (c.player != null) {
            c.player.playSound(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.4f, 1.7f);
        }
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double hx, double vy) {
        scrollTarget = Math.max(0, scrollTarget - (float) vy * 20);
        return true;
    }

    @Override public boolean shouldPause() { return false; }
}
