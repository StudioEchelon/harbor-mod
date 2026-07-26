package gg.echelon.harbor.client;

import gg.echelon.harbor.network.EcheloniumDataPayload;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

import static gg.echelon.harbor.client.HarborUi.*;

/** CLASSEMENT ECHELONIUM : ton score, ton rang, le top 10 — thème CLAIR. */
public class EcheloniumScreen extends Screen {

    private final EcheloniumDataPayload data;
    private final long openedAt = System.nanoTime();

    private static final int INK = 0xFF14321F;       // texte principal (vert très sombre)
    private static final int INK_SOFT = 0xFF4A6B57;  // texte secondaire
    private static final int GREEN_D = 0xFF1E9A55;   // vert lisible sur fond clair

    public EcheloniumScreen(EcheloniumDataPayload data) {
        super(Text.translatable("harbor.ui.echelonium.title"));
        this.data = data;
    }

    private boolean captured;

    @Override
    protected void init() {
        if (!captured) {   // pas de re-capture au resize : on figerait l'UI elle-même
            FrostedBackground.capture();
            captured = true;
        }
    }

    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : fond peint en tête de render(), sinon super.render() le repeindrait par-dessus l'UI
    }

    /** panneau CLAIR 100 % vectoriel : carte ivoire, ombre douce, liseré vert. */
    private void lightPanel(DrawContext ctx, int x, int y, int w, int h) {
        HarborShaders.rrect(ctx, x, y + 3, w, h, 13, 0x66041008, 6f, 0);
        HarborShaders.rrect(ctx, x, y, w, h, 13, 0xFAF2F8F3, 0, 0, 0.05f);
        HarborShaders.embossTop(ctx, x, y, w, h, 13); // relief bombé
        HarborShaders.outline(ctx, x, y, w, h, 13, 1.3f, 0x805AE68C);
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        int w = 300, h = 236, x = width / 2 - w / 2, y = height / 2 - h / 2;
        double t2 = (System.nanoTime() - openedAt) / 1e9;
        float open = (float) Math.min(1.0, t2 / 0.26);
        open = 1 - (1 - open) * (1 - open);
        y += (int) ((1 - open) * 22);
        lightPanel(ctx, x, y, w, h);
        float pulse = 0.85f + 0.15f * (float) Math.sin(t2 * 3);

        // titre encre sombre + surligneur arrondi
        var title = t(tr("harbor.ui.echelonium.headline"));
        int tw = textRenderer.getWidth(title);
        HarborShaders.rrect(ctx, x + 9, y + 19, tw + 6, 5, 2.5f, 0x661E9A55);
        ctx.drawText(textRenderer, title, x + 12, y + 10, INK, false);

        // ta carte
        HarborShaders.rrect(ctx, x + 10, y + 28, w - 20, 28, 9, 0x2E5AE68C);
        HarborShaders.embossTop(ctx, x + 10, y + 28, w - 20, 28, 9);
        HarborShaders.rrect(ctx, x + 10, y + 31, 3, 22, 1.5f, 0xFF1E9A55);
        ctx.drawText(textRenderer, t(tr("harbor.ui.echelonium.you")), x + 18, y + 33, INK, false);
        int mineCol = 0xFF000000 | ((int) (0x1E * pulse) << 16) | ((int) (0x9A * pulse) << 8) | (int) (0x55 * pulse);
        ctx.drawText(textRenderer, t(tr("harbor.ui.echelonium.mined", data.mine())), x + 18, y + 44, mineCol, false);
        String rk = tr("harbor.ui.echelonium.rank", data.myRank());
        HarborLayout.right(ctx, textRenderer, rk, x + w - 18, y + 34, HarborLayout.TEXT_H, 0xFFB8860B);

        // top 10
        if (data.names().isEmpty()) {
            ctx.drawText(textRenderer, t(tr("harbor.ui.echelonium.empty1")), x + 16, y + 76, INK_SOFT, false);
            ctx.drawText(textRenderer, t(tr("harbor.ui.echelonium.empty2")), x + 16, y + 90, INK_SOFT, false);
            ctx.drawText(textRenderer, t(tr("harbor.ui.echelonium.empty3")), x + 16, y + 101, INK_SOFT, false);
        }
        for (int i = 0; i < data.names().size(); i++) {
            int ry = y + 64 + i * 16;
            boolean top3 = i < 3;
            if (i % 2 == 0) HarborShaders.rrect(ctx, x + 10, ry - 2, w - 20, 14, 6, 0x0C1E9A55);
            String medal = i == 0 ? "①" : i == 1 ? "②" : i == 2 ? "③" : (i + 1) + ".";
            int mc = i == 0 ? 0xFFB8860B : i == 1 ? 0xFF7A8A94 : i == 2 ? 0xFFB0663E : INK_SOFT;
            ctx.drawText(textRenderer, t(medal), x + 16, ry, mc, false);
            ctx.drawText(textRenderer, t(data.names().get(i)), x + 38, ry, top3 ? INK : INK_SOFT, false);
            String pts = data.points().get(i) + " ✦";
            HarborLayout.right(ctx, textRenderer, pts, x + w - 16, ry, HarborLayout.TEXT_H, GREEN_D);
        }
        super.render(ctx, mouseX, mouseY, delta);
    }

    @Override public boolean shouldPause() { return false; }
}
