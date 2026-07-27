package gg.echelon.harbor.client;

import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.RotationAxis;

/**
 * ÉCRAN DE CONNEXION — « LEVÉE DE L'ANCRE » : plaque d'encre titrée, billet
 * d'embarquement (route, coordonnées, jauge de traversée, talon perforé),
 * houle en 3 passes d'encre décalées. Peint PAR-DESSUS ConnectScreen via
 * {@code ConnectScreenMixin} ; le statut vanilla devient la ligne « cap ».
 */
public final class HarborConnectArt {

    private static final int PAPER = 0xFFF2F5F1, INK = 0xFF0C2B33, CYAN = 0xFF1AA6B7,
            TEAL = 0xFF0E7C82, FOAM = 0xFFD8F0EC, NAVY = 0xFF0A3C55;

    private HarborConnectArt() {}

    public static void render(DrawContext ctx, TextRenderer tr, int width, int height,
                              Text status, long openedAt) {
        long nowMs = Util.getMeasuringTimeMs();
        double t = (nowMs - openedAt) / 1000.0;

        // fond encre + voile teal turbulent + trame sérigraphique
        ctx.fill(0, 0, width, height, INK);
        HarborShaders.rrect(ctx, 0, 0, width, height, 0, 0x300E7C82, 0, 0, 0.14f);
        HarborShaders.screen(ctx, 0, 0, width, height, 0x121AA6B7, 8f, 0.35f);

        // ── houle 3 couches (drift opposés) ──
        waves(ctx, width, height, t);

        // ── plaque titre, rotée -1°, ombre cyan décalée ──
        var title = Text.translatable("harbor.ui.connect.title").setStyle(HarborUi.BOLD);
        float ts = 1.7f;
        int tw = (int) (tr.getWidth(title) * ts) + 34;
        int plateX = width / 2 - tw / 2, plateY = (int) (height * 0.16f);
        ctx.getMatrices().push();
        ctx.getMatrices().translate(plateX + tw / 2f, plateY + 14, 0);
        ctx.getMatrices().multiply(RotationAxis.POSITIVE_Z.rotationDegrees(-1f));
        ctx.getMatrices().translate(-(plateX + tw / 2f), -(plateY + 14), 0);
        HarborShaders.rrect(ctx, plateX + 4, plateY + 3, tw, 28, 0, 0xCC1AA6B7);
        HarborShaders.rrect(ctx, plateX, plateY, tw, 28, 0, INK, 0, 0, 0.10f);
        ctx.getMatrices().push();
        ctx.getMatrices().translate(plateX + 17, plateY + 7, 0);
        ctx.getMatrices().scale(ts, ts, 1f);
        ctx.drawText(tr, title, 0, 0, PAPER, false);
        ctx.getMatrices().pop();
        ctx.getMatrices().pop();

        // ── le billet ──
        int cw = Math.min(340, width - 60);
        int chh = 118;
        int cx = width / 2 - cw / 2, cy = (int) (height * 0.16f) + 44;
        ctx.getMatrices().push();
        ctx.getMatrices().translate(cx + cw / 2f, cy + chh / 2f, 0);
        ctx.getMatrices().multiply(RotationAxis.POSITIVE_Z.rotationDegrees(-0.35f));
        ctx.getMatrices().translate(-(cx + cw / 2f), -(cy + chh / 2f), 0);

        HarborShaders.rrect(ctx, cx + 3.2f, cy + 2.6f, cw, chh, 0, 0xB01AA6B7);   // ghost cyan
        HarborShaders.rrect(ctx, cx - 1.5f, cy - 1.5f, cw + 3, chh + 3, 0, INK);  // bord encre
        HarborShaders.rrect(ctx, cx, cy, cw, chh, 0, PAPER, 0, 0, 0.08f);         // papier

        // micro-typo haut
        var card = Text.translatable("harbor.ui.connect.card").setStyle(HarborUi.FONT);
        ctx.drawText(tr, card, cx + 14, cy + 10, TEAL, false);
        var num = Text.literal("N° 07").setStyle(HarborUi.FONT);
        ctx.drawText(tr, num, cx + cw - 14 - tr.getWidth(num), cy + 10, TEAL, false);

        // route + coordonnées
        var route = Text.translatable("harbor.ui.connect.route").setStyle(HarborUi.BOLD);
        ctx.drawText(tr, route, cx + 14, cy + 26, INK, false);
        var coords = Text.translatable("harbor.ui.connect.coords").setStyle(HarborUi.FONT);
        ctx.drawText(tr, coords, cx + 14, cy + 40, 0x800C2B33, false);

        // jauge de traversée : progression asymptotique (pas de vrai % réseau)
        float p = (float) Math.min(0.95, 1 - Math.exp(-t / 2.6));
        int gx = cx + 14, gy = cy + 54, gw = cw - 28, gh = 14;
        HarborShaders.rrect(ctx, gx + 2.8f, gy + 2.4f, gw, gh, 0, 0xB01AA6B7);
        HarborShaders.rrect(ctx, gx - 1.5f, gy - 1.5f, gw + 3, gh + 3, 0, INK);
        HarborShaders.rrect(ctx, gx, gy, gw, gh, 0, 0xFFE2E9E4);
        if (p > 0.02f) HarborShaders.rrect(ctx, gx + 2, gy + 2, (gw - 4) * p, gh - 4, 0, TEAL, 0, 0, 0.10f);
        var pct = Text.literal((int) (p * 100) + "%").setStyle(HarborUi.BOLD);
        ctx.drawText(tr, pct, gx + gw - tr.getWidth(pct) - 5, gy + 3, INK, false);

        // ligne « cap » : le statut réseau vanilla, en majuscules teal
        if (status != null) {
            var cap = Text.literal(status.getString()).setStyle(HarborUi.FONT);
            ctx.drawText(tr, cap, cx + 14, gy + gh + 8, TEAL, false);
        }

        // perforation + talon
        int py2 = cy + chh - 24;
        for (int px = cx + 8; px < cx + cw - 8; px += 7) ctx.fill(px, py2, px + 3, py2 + 1, 0x520C2B33);
        HarborShaders.rrect(ctx, cx - 8, py2 - 8, 16, 16, 8, INK);
        HarborShaders.rrect(ctx, cx + cw - 8, py2 - 8, 16, 16, 8, INK);
        var stubL = Text.literal("Studio Echelon").setStyle(HarborUi.FONT);
        ctx.drawText(tr, stubL, cx + 14, py2 + 9, 0x8C0C2B33, false);
        var stubR = Text.translatable("harbor.ui.connect.stub").setStyle(HarborUi.FONT);
        ctx.drawText(tr, stubR, cx + cw - 14 - tr.getWidth(stubR), py2 + 9, 0x8C0C2B33, false);

        ctx.getMatrices().pop();
    }

    /** houle : 3 couches de sinus qui dérivent, du fond (navy) vers l'avant (cyan). */
    private static void waves(DrawContext ctx, int width, int height, double t) {
        wave(ctx, width, height, height - 46, 9f, t * 16, 0x59A3C55 | 0x50000000);
        wave(ctx, width, height, height - 34, 8f, -t * 11, 0x8C0E7C82);
        wave(ctx, width, height, height - 22, 7f, t * 9, 0xE61AA6B7);
    }

    private static void wave(DrawContext ctx, int width, int height, int base, float amp, double phase, int argb) {
        for (int x = 0; x < width; x += 5) {
            int yy = base + (int) (Math.sin((x + phase) / 34.0) * amp);
            ctx.fill(x, yy, x + 5, height, argb);
        }
    }
}
