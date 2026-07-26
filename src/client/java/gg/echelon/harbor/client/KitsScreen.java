package gg.echelon.harbor.client;

import gg.echelon.harbor.network.KitClaimPayload;
import gg.echelon.harbor.network.KitManagePayload;
import gg.echelon.harbor.network.KitsDataPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.List;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * /kit, /kits — CAISSES DE RAVITAILLEMENT. Chaque kit est une carte : aperçu du
 * contenu en mini-slots, bouton RÉCLAMER (vert si prêt) ; sinon temps restant en
 * texte + barre de cooldown simple. Accent or/orange. Le serveur re-vérifie tout.
 */
public class KitsScreen extends Screen {

    private static final int W = 400, H = 250;

    // couleurs propres au thème « caisse de bois » de cet écran
    private static final int CRATE_BG = 0x59201408;      // corps de caisse
    private static final int CRATE_DESC = 0xCCFBE6C8;    // sous-titre d'écran
    private static final int CRATE_DIM = 0xAAE8D9B8;     // description d'un kit

    private KitsDataPayload data;
    private long openedAt;
    private boolean captured;
    private int hovered = -1;
    // gestion staff : index survolés des boutons éditer / supprimer, + bouton créer
    private int editHovered = -1, deleteHovered = -1;
    private boolean createHovered;
    private int createX, createY, createW, createH;
    private TextFieldWidget newNameField;

    public KitsScreen(KitsDataPayload data) {
        super(Text.translatable("harbor.ui.kits.title"));
        this.data = data;
    }

    /** rafraîchi par le serveur après chaque réclamation (anneaux de cooldown). */
    public void update(KitsDataPayload d) { this.data = d; }

    private boolean canManage() { return data.canManage(); }

    @Override
    protected void init() {
        openedAt = Util.getMeasuringTimeMs();
        if (!captured) {
            FrostedBackground.capture();
            captured = true;
            sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f);
        }
        if (canManage()) {
            int x = width / 2 - W / 2, y = height / 2 - H / 2;
            newNameField = new TextFieldWidget(textRenderer, x + 20, y + H - 26, 150, 14, Text.literal(""));
            newNameField.setPlaceholder(t(tr("harbor.ui.kitedit.new_name")));
            newNameField.setDrawsBackground(false);
            newNameField.setMaxLength(24);
            newNameField.setEditableColor(0xF2E9DA);
            addDrawableChild(newNameField);
        }
    }

    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : fond peint en tête de render()
    }

    private static String human(long ms) {
        long s = ms / 1000;
        if (s < 60) return s + "s";
        if (s < 3600) return (s / 60) + "min";
        if (s < 86400) return (s / 3600) + "h";
        return (s / 86400) + "j";
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 260f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);
        int x = width / 2 - W / 2, y = height / 2 - H / 2 + (int) ((1 - open) * 26);

        HarborUi.folder(ctx, textRenderer, x, y, W, H,
                new String[]{tr("harbor.ui.kits.tab")}, 0, mouseX, mouseY, ORANGE, GOLD);
        int bodyY = HarborUi.bodyY(y);
        int descY = HarborLayout.contentY(bodyY) - HarborLayout.GAP;

        HarborLayout.title(ctx, textRenderer, x + HarborLayout.PAD, HarborLayout.titleY(bodyY),
                tr("harbor.ui.kits.headline"), W - HarborLayout.PAD * 2, CREAM);
        ctx.drawText(textRenderer, t(tr("harbor.ui.kits.desc")),
                x + HarborLayout.PAD, descY, CRATE_DESC, false);

        List<KitsDataPayload.Entry> kits = data.kits();
        hovered = -1; editHovered = -1; deleteHovered = -1;
        int cardY = descY + HarborLayout.TEXT_H + HarborLayout.GAP;
        int cardH = 60, listX = x + HarborLayout.PAD;
        for (int i = 0; i < kits.size(); i++) {
            KitsDataPayload.Entry k = kits.get(i);
            float ease = MathHelper.clamp((now - openedAt - 45L * i) / 220f, 0f, 1f);
            ease = 1 - (1 - ease) * (1 - ease);
            int cx = listX - (int) ((1 - ease) * 26);
            int cy = cardY + i * (cardH + 6);
            int cw = W - HarborLayout.PAD * 2;

            // caisse de ravitaillement (bloc bombé)
            HarborShaders.shadow(ctx, cx + 1, cy + 2, cw, cardH, HarborLayout.RADIUS, 6f, 0x4A17242A);
            HarborShaders.rrect(ctx, cx, cy, cw, cardH, HarborLayout.RADIUS, CRATE_BG);
            HarborShaders.embossTop(ctx, cx, cy, cw, cardH, HarborLayout.RADIUS);
            // planche latérale (accent caisse)
            HarborShaders.rrect(ctx, cx, cy, 5, cardH, 2, ORANGE);

            // bouton RÉCLAMER ; cooldown en texte + barre simple (jauge type RaftScreen)
            boolean ready = k.readyMs() <= 0;
            int bw = 96, bh = HarborLayout.BTN_H, bxx = cx + cw - bw - 18;
            int byy = cy + (cardH - bh) / 2;
            boolean bhov = HarborLayout.hit(mouseX, mouseY, bxx, byy, bw, bh);

            // titre du kit : passe par le clamp anti-débordement du kit
            int textW = bxx - HarborLayout.GAP - (cx + 16);
            HarborLayout.title(ctx, textRenderer, cx + 16, cy + 8,
                    k.name().toUpperCase(), textW, CREAM);
            ctx.drawText(textRenderer, t(clip(k.desc(), textW)), cx + 16, cy + 24, CRATE_DIM, false);

            // aperçu contenu : mini-slots
            int slotSize = 16, sx = cx + 16, sy = cy + cardH - slotSize - 8;
            int max = Math.min(6, k.items().size());
            for (int j = 0; j < max; j++) {
                int ssx = sx + j * (slotSize + 4);
                HarborUi.slot(ctx, ssx, sy, slotSize);
            }

            HarborLayout.button(ctx, textRenderer, bxx, byy, bw, bh,
                    ready ? tr("harbor.ui.kits.claim") : human(k.readyMs()),
                    bhov, ready, ready ? GREEN : HarborLayout.GOLD);
            if (!ready) {
                float frac = 1f - Math.min(1f, k.readyMs() / (float) (k.cooldownSec() * 1000L));
                HarborShaders.rrect(ctx, bxx, byy + bh + 3, bw, 4, 2, HarborLayout.PANEL_BG);
                if (frac > 0f) HarborShaders.rrect(ctx, bxx + 1, byy + bh + 4,
                        Math.max(3f, (bw - 2) * frac), 2, 1, HarborLayout.GOLD);
            }
            if (ready && bhov) hovered = i;

            // ── gestion staff : éditer (✎) + supprimer (✕) en haut à droite ──
            if (canManage()) {
                int ic = 14, iy = cy + 4;
                int ex = cx + cw - ic * 2 - 6, dx = cx + cw - ic - 3;
                boolean ehov = HarborLayout.hit(mouseX, mouseY, ex, iy, ic, ic);
                boolean dhov = HarborLayout.hit(mouseX, mouseY, dx, iy, ic, ic);
                HarborLayout.button(ctx, textRenderer, ex, iy, ic, ic, "✎", ehov, true, GOLD);
                HarborLayout.button(ctx, textRenderer, dx, iy, ic, ic, "✕", dhov, true, ORANGE);
                if (ehov) editHovered = i;
                if (dhov) deleteHovered = i;
            }
        }

        // ── barre de création (staff) : champ nom + bouton « Créer » ──────
        if (canManage() && newNameField != null) {
            createW = 70; createH = 16;
            createX = x + 178; createY = y + H - 27;
            createHovered = HarborLayout.hit(mouseX, mouseY, createX, createY, createW, createH);
            HarborLayout.button(ctx, textRenderer, createX, createY, createW, createH,
                    tr("harbor.ui.kitedit.create"), createHovered, true, GREEN);
        }

        // dessin des items PAR-DESSUS (passe items séparée)
        for (int i = 0; i < kits.size(); i++) {
            KitsDataPayload.Entry k = kits.get(i);
            int cy = cardY + i * (cardH + 6);
            int slotSize = 16, sx = listX + 16, sy = cy + cardH - slotSize - 8;
            int max = Math.min(6, k.items().size());
            for (int j = 0; j < max; j++) {
                ItemStack st = k.items().get(j);
                ctx.drawItem(st, sx + j * (slotSize + 4), sy);
                if (st.getCount() > 1) ctx.drawItemInSlot(textRenderer, st, sx + j * (slotSize + 4), sy);
            }
        }
        super.render(ctx, mouseX, mouseY, delta);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        // gestion staff : éditer / supprimer un kit existant, créer un nouveau kit
        if (canManage()) {
            if (editHovered >= 0 && editHovered < data.kits().size()) {
                sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.2f);
                ClientPlayNetworking.send(new KitManagePayload((byte) 1, data.kits().get(editHovered).name()));
                return true;
            }
            if (deleteHovered >= 0 && deleteHovered < data.kits().size()) {
                sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.8f);
                ClientPlayNetworking.send(new KitManagePayload((byte) 2, data.kits().get(deleteHovered).name()));
                return true;
            }
            if (createHovered && newNameField != null) {
                String n = newNameField.getText().trim();
                if (!n.isEmpty()) {
                    sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.3f);
                    ClientPlayNetworking.send(new KitManagePayload((byte) 1, n));
                }
                return true;
            }
        }
        if (hovered >= 0 && hovered < data.kits().size()) {
            sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.1f);
            ClientPlayNetworking.send(new KitClaimPayload(data.kits().get(hovered).name()));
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
