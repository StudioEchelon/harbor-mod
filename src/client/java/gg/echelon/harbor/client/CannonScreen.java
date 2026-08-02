package gg.echelon.harbor.client;

import gg.echelon.harbor.game.Cannons;
import gg.echelon.harbor.network.CannonActionPayload;
import gg.echelon.harbor.network.CannonUiPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.List;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * GUI DU CANON — DA du kit ({@link BuildToolScreen} pour la référence) : dossier
 * cyan, sections crème, boutons pilules, passes formes → items → texte avec
 * {@code ctx.draw()} implicite entre chaque.
 *
 * <p>Deux colonnes :
 * <ol>
 *   <li><b>SOUTE</b> : les 5 munitions, leur stock chargé, le type sélectionné
 *       (liseré), et par ligne « charger » (vide l'inventaire dans la pièce) /
 *       « vider » (rend le stock au joueur) ;</li>
 *   <li><b>PIÈCE</b> : poudre, cap, élévation, PORTÉE ESTIMÉE (calculée serveur
 *       avec la balistique réelle), jauge de rechargement et bouton FEU.</li>
 * </ol>
 * Chaque bouton envoie un {@link CannonActionPayload} ; le serveur revérifie le
 * rattachement au canon, la distance, les stocks et le rechargement.
 */
public class CannonScreen extends Screen {

    private static final int W = 440, H = 262;

    private CannonUiPayload data;
    private long openedAt;
    private boolean captured;

    private final List<Zone> zones = new ArrayList<>();
    private record Zone(int x, int y, int w, int h, Runnable action) {}

    public CannonScreen(CannonUiPayload data) {
        super(Text.translatable("harbor.ui.cannon.title"));
        this.data = data;
    }

    public void update(CannonUiPayload d) { this.data = d; }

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

    private void send(byte op, int extra) {
        if (client != null && client.getNetworkHandler() != null) {
            ClientPlayNetworking.send(new CannonActionPayload(op, (byte) 0, extra));
            sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.1f);
        }
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        zones.clear();
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 260f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);
        // débord réservé au mot-symbole Harbor posé à cheval sur le bord haut
        int over = MachineSkin.wordOverhang(W);
        int x = width / 2 - W / 2;
        int y = Math.max(over + 2, height / 2 - H / 2 + over / 2) + (int) ((1 - open) * 26);

        // DA MÉTAL commune aux écrans de bloc : cadre machine_back en structure,
        // languettes en touche métal, plaques d'ombre (cf. MachineSkin).
        MachineSkin.folder(ctx, textRenderer, x, y, W, H,
                new String[]{tr("harbor.ui.cannon.tab")}, 0, mouseX, mouseY);
        int bodyY = HarborUi.bodyY(y);
        int top = bodyY + HarborLayout.GAP;

        // ══ colonne gauche : SOUTE ═════════════════════════════════════
        int lx = x + HarborLayout.PAD, lw = 236;
        HarborLayout.sectionHeader(ctx, textRenderer, lx, top, tr("harbor.ui.cannon.hold"));
        int rowH = 26, gy = top + 14;

        // passe 1 : formes
        for (int i = 0; i < Cannons.AMMO_COUNT; i++) {
            int ry = gy + i * (rowH + 4);
            boolean sel = i == data.selected();
            HarborLayout.rowBg(ctx, lx, ry, lw, rowH, sel,
                    HarborLayout.hit(mouseX, mouseY, lx, ry, lw, rowH));
            HarborUi.slot(ctx, lx + 4, ry + 4, 18);
            if (sel) HarborShaders.outline(ctx, lx, ry, lw, rowH, 6, 1.5f, HarborLayout.TEAL);
            int bw = 52, bh = 18, bx = lx + lw - bw * 2 - 12;
            HarborLayout.button(ctx, textRenderer, bx, ry + 4, bw, bh, tr("harbor.ui.cannon.load"),
                    HarborLayout.hit(mouseX, mouseY, bx, ry + 4, bw, bh), true, TEAL);
            HarborLayout.button(ctx, textRenderer, bx + bw + 6, ry + 4, bw, bh, tr("harbor.ui.cannon.unload"),
                    HarborLayout.hit(mouseX, mouseY, bx + bw + 6, ry + 4, bw, bh), ammoAt(i) > 0, ORANGE);
            final int type = i;
            zones.add(new Zone(bx, ry + 4, bw, bh, () -> send(CannonActionPayload.OP_LOAD, type)));
            zones.add(new Zone(bx + bw + 6, ry + 4, bw, bh, () -> send(CannonActionPayload.OP_UNLOAD, type)));
            zones.add(new Zone(lx, ry, lw - bw * 2 - 14, rowH, () -> send(CannonActionPayload.OP_SELECT, type)));
        }
        // passe 2 : items
        for (int i = 0; i < Cannons.AMMO_COUNT; i++) {
            int ry = gy + i * (rowH + 4);
            if (Cannons.AMMO_ITEMS[i] != null) {
                ctx.drawItem(new ItemStack(Cannons.AMMO_ITEMS[i]), lx + 5, ry + 5);
            }
        }
        // passe 3 : texte
        for (int i = 0; i < Cannons.AMMO_COUNT; i++) {
            int ry = gy + i * (rowH + 4);
            ctx.drawText(textRenderer, t(clip(tr(Cannons.NAME_KEY[i]), 100)), lx + 28, ry + 4, CREAM, false);
            ctx.drawText(textRenderer, t(ammoAt(i) + " / " + Cannons.MAX_PER_TYPE),
                    lx + 28, ry + 15, ammoAt(i) > 0 ? HarborLayout.GREEN : HarborLayout.PALE, false);
        }

        // ══ colonne droite : PIÈCE ═════════════════════════════════════
        int rx = x + 24 + lw + 16, rw = W - (rx - x) - HarborLayout.PAD;
        HarborLayout.sectionHeader(ctx, textRenderer, rx, top, tr("harbor.ui.cannon.piece"));
        int ry = top + 16;

        row(ctx, rx, ry, rw, tr("harbor.ui.cannon.powder"), data.powder() + " / " + Cannons.MAX_POWDER,
                data.powder() > 0 ? HarborLayout.GREEN : RED);
        int pbY = ry + 16;
        HarborLayout.button(ctx, textRenderer, rx, pbY, rw, 20, tr("harbor.ui.cannon.powder.load"),
                HarborLayout.hit(mouseX, mouseY, rx, pbY, rw, 20), true, YELLOW);
        zones.add(new Zone(rx, pbY, rw, 20, () -> send(CannonActionPayload.OP_POWDER, 0)));

        int iy = pbY + 28;
        row(ctx, rx, iy, rw, tr("harbor.ui.cannon.bearing"), Math.round(data.yaw()) + "°", CREAM);
        row(ctx, rx, iy + 14, rw, tr("harbor.ui.cannon.elev"), Math.round(data.pitch()) + "°", CREAM);
        row(ctx, rx, iy + 28, rw, tr("harbor.ui.cannon.range"), data.range() + " m", HarborLayout.GOLD);

        // jauge de rechargement
        int gaugeY = iy + 48;
        int total = Cannons.RELOAD[Cannons.clampType(data.selected())];
        float ratio = total <= 0 ? 1f : 1f - MathHelper.clamp(data.reload() / (float) total, 0f, 1f);
        ctx.drawText(textRenderer, t(tr("harbor.ui.cannon.reload")), rx, gaugeY, HarborLayout.PALE, false);
        HarborShaders.rrect(ctx, rx, gaugeY + 12, rw, 8, 4, HarborLayout.SLOT_BG);
        if (ratio > 0) HarborShaders.rrect(ctx, rx, gaugeY + 12, rw * ratio, 8, 4,
                ratio >= 1f ? HarborLayout.GREEN : YELLOW);

        // FEU
        int fireY = gaugeY + 30;
        boolean can = data.reload() <= 0 && data.powder() > 0 && ammoAt(data.selected()) > 0;
        HarborLayout.button(ctx, textRenderer, rx, fireY, rw, 26, tr("harbor.ui.cannon.fire"),
                HarborLayout.hit(mouseX, mouseY, rx, fireY, rw, 26), can, RED);
        zones.add(new Zone(rx, fireY, rw, 26, () -> send(CannonActionPayload.OP_FIRE, 0)));

        ctx.drawText(textRenderer, t(clip(tr("harbor.ui.cannon.hint"), rw)), rx, fireY + 32,
                HarborLayout.PALE, false);

        super.render(ctx, mouseX, mouseY, delta);
        MachineSkin.wordmark(ctx, x, y, W);   // EN DERNIER (règle projet)
    }

    private int ammoAt(int i) {
        int[] a = data.ammo();
        return i < 0 || i >= a.length ? 0 : a[i];
    }

    private void row(DrawContext ctx, int x, int y, int w, String label, String value, int color) {
        ctx.drawText(textRenderer, t(label), x, y, HarborLayout.PALE, false);
        int vw = textRenderer.getWidth(t(value));
        ctx.drawText(textRenderer, t(value), x + w - vw, y, color, false);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        for (Zone z : zones) {
            if (mx >= z.x && mx <= z.x + z.w && my >= z.y && my <= z.y + z.h) {
                z.action.run();
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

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
