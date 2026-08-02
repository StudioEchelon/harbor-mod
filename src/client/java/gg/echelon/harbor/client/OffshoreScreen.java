package gg.echelon.harbor.client;

import gg.echelon.harbor.network.OffshoreActionPayload;
import gg.echelon.harbor.network.OffshoreDataPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import static gg.echelon.harbor.client.HarborUi.*;

/** CONSOLE DE LA PLATEFORME OFFSHORE : niveau, débit, réservoir de brut, récolte
 *  (→ CoinZ), amélioration. Le tycoon du large — MÊME DA MÉTAL que les autres
 *  écrans de machine ({@link MachineSkin}) : cadre en structure, plaques
 *  d'ombre, boutons à la couleur du cadre, mot-symbole Harbor en haut. */
public class OffshoreScreen extends Screen {

    private static final int PANEL_W = 300, PANEL_H = 210;

    private OffshoreDataPayload data;
    private long openedAt;
    private boolean captured;

    public OffshoreScreen(OffshoreDataPayload data) {
        super(Text.translatable("harbor.ui.offshore.title"));
        this.data = data;
    }

    /** rafraîchi par le serveur après chaque action / récolte. */
    public void update(OffshoreDataPayload d) { this.data = d; }

    @Override protected void init() {
        openedAt = Util.getMeasuringTimeMs();
        if (!captured) { FrostedBackground.capture(); captured = true; }
    }

    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : fond peint en tête de render()
    }

    private int bx() { return width / 2 - PANEL_W / 2; }

    /** le cadre descend du demi-débord réservé au mot-symbole. */
    private int by() {
        int over = MachineSkin.wordOverhang(PANEL_W);
        return Math.max(over + 2, height / 2 - PANEL_H / 2 + over / 2);
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 220f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);
        int w = PANEL_W, h = PANEL_H, x = bx(), y = by() + (int) ((1 - open) * 18);

        // cadre EN STRUCTURE (asset machine_back, 9-tranches) + plaque d'ombre
        MachineSkin.frame(ctx, x, y, w, h);
        // bandeau d'identité + plaque de contenu : le texte ne se pose JAMAIS
        // directement sur l'aplat métal (contraste), toujours sur une plaque.
        MachineSkin.shadowPlate(ctx, x + 5, y + 3, w - 10, 26);
        MachineSkin.plate(ctx, x + 8, y + 4, w - 16, 20, 5f);
        MachineSkin.shadowPlate(ctx, x + 5, y + 23, w - 10, h - 26);
        MachineSkin.plate(ctx, x + 8, y + 24, w - 16, h - 32, 5f);
        ctx.drawText(textRenderer, t(tr("harbor.ui.offshore.headline")),
                x + 14, y + 9, MachineSkin.CREAM, false);
        String stars = "★".repeat(data.level()) + "☆".repeat(5 - data.level());
        String niv = tr("harbor.ui.offshore.level", data.level()) + "  " + stars;
        HarborLayout.right(ctx, textRenderer, niv, x + w - 14, y + 6, HarborLayout.TEXT_H, GOLD);

        // débit
        ctx.drawText(textRenderer, t(tr("harbor.ui.offshore.rate", data.ratePerMin())),
                x + 12, y + 28, MachineSkin.CREAM_DIM, false);

        // pompe animée
        float pump = (float) Math.sin(now * 0.004);
        float px = x + w - 30, py = y + 30;
        HarborShaders.rrect(ctx, px, py, 4, 22, 2, 0xFF3A4A42);
        HarborShaders.rrect(ctx, px - 6, py + 8 + pump * 6, 16, 4, 2, 0xFF5AE68C);

        // réservoir : jauge
        boolean full = data.barrels() >= data.capacity();
        ctx.drawText(textRenderer, t(tr("harbor.ui.offshore.tank")), x + 12, y + 46,
                MachineSkin.CREAM, false);
        String gauge = tr("harbor.ui.offshore.gauge", data.barrels(), data.capacity());
        HarborLayout.right(ctx, textRenderer, gauge, x + w - 14, y + 42, HarborLayout.TEXT_H,
                full ? 0xFFFF7A5A : MachineSkin.CREAM_DIM);
        float gw = w - 24, gx = x + 12, gy = y + 60;
        HarborShaders.rrect(ctx, gx, gy, gw, 10, 5, MachineSkin.DEEP);
        float frac = data.capacity() > 0 ? Math.min(1f, (float) data.barrels() / data.capacity()) : 0f;
        if (frac > 0.01f)
            HarborShaders.rrect(ctx, gx, gy, gw * frac, 10, 5, full ? 0xFFF2B33D : 0xFF2AA88C);
        HarborShaders.embossInset(ctx, gx, gy, gw, 10, 5); // jauge creusée

        // valeur récoltable
        long value = (long) data.barrels() * data.coinPerBarrel();
        ctx.drawText(textRenderer, t(tr("harbor.ui.offshore.value", value, data.coinPerBarrel())), x + 12, y + 80, MachineSkin.CREAM_DIM, false);
        if (full)
            ctx.drawText(textRenderer, t(tr("harbor.ui.offshore.full")),
                    x + 12, y + 92, 0xFFFF7A5A, false);
        else {
            int remain = data.ratePerMin() > 0
                    ? Math.round((data.capacity() - data.barrels()) / (float) data.ratePerMin()) : 0;
            ctx.drawText(textRenderer, t(tr("harbor.ui.offshore.eta", remain)),
                    x + 12, y + 92, MachineSkin.CREAM_DIM, false);
        }

        // boutons
        int byy = y + h - 52;
        // boutons EXACTEMENT à la couleur du cadre (touche métal du patron)
        MachineSkin.button(ctx, textRenderer, x + 12, byy, 136, 18, tr("harbor.ui.offshore.collect"),
                HarborLayout.hit(mouseX, mouseY, x + 12, byy, 136, 18), true);
        boolean canUp = data.level() < 5;
        String upLabel = canUp ? tr("harbor.ui.offshore.upgrade", data.upgradeCost()) : tr("harbor.ui.offshore.max");
        boolean afford = data.coins() >= data.upgradeCost();
        MachineSkin.button(ctx, textRenderer, x + 152, byy, 136, 18, upLabel,
                HarborLayout.hit(mouseX, mouseY, x + 152, byy, 136, 18), canUp && afford);
        ctx.drawText(textRenderer, t(tr("harbor.ui.offshore.coins", data.coins())),
                x + 12, byy + 24, MachineSkin.CREAM_DIM, false);
        ctx.drawText(textRenderer, t(tr("harbor.ui.offshore.hint")),
                x + 12, byy + 35, MachineSkin.CREAM_FAINT, false);
        super.render(ctx, mouseX, mouseY, delta);
        MachineSkin.wordmark(ctx, x, y, w);   // EN DERNIER (règle projet)
    }

    private static final String CoinZ_SYMBOL = "⛃";

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        int x = bx(), y = by(), byy = y + 210 - 52;
        if (my >= byy && my <= byy + 18) {
            if (mx >= x + 12 && mx <= x + 148) {
                ClientPlayNetworking.send(new OffshoreActionPayload(data.pos(), (byte) 0));
                return true;
            }
            if (mx >= x + 152 && mx <= x + 288 && data.level() < 5) {
                ClientPlayNetworking.send(new OffshoreActionPayload(data.pos(), (byte) 1));
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override public boolean shouldPause() { return false; }
}
