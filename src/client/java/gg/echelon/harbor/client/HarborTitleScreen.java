package gg.echelon.harbor.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.world.SelectWorldScreen;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

import java.util.Random;

/** Menu principal Harbor : océan peint, logo qui tangue, embruns, boutons cascade. */
public class HarborTitleScreen extends Screen {

    private static final Style FONT = Style.EMPTY.withFont(Identifier.of("harbor", "smooth"));
    private static final Identifier LOGO = Identifier.of("harbor", "textures/gui/logo.png");
    private static final Identifier BG = Identifier.of("harbor", "textures/gui/menu_bg.png");
    private static final Identifier BTN = Identifier.of("harbor", "textures/gui/btn.png");
    private static final Identifier BTN_H = Identifier.of("harbor", "textures/gui/btn_h.png");

    private record Spray(float x, float speed, float size, float phase) {}
    private final Spray[] sprays = new Spray[22];
    private final long openedNanos = System.nanoTime();

    // ── pastille « SERVEUR EN LIGNE » : compteur vivant qui dérive doucement,
    // pur habillage (avant connexion on n'a pas le vrai chiffre du serveur) ──
    private int onlineCount = 34 + new Random().nextInt(14);
    private long lastPopTick;

    public HarborTitleScreen() {
        super(Text.literal("Harbor"));
        Random rnd = new Random();
        for (int i = 0; i < sprays.length; i++)
            sprays[i] = new Spray(rnd.nextFloat(), 8 + rnd.nextFloat() * 18, 2 + rnd.nextFloat() * 4,
                    rnd.nextFloat() * 6.28f);
    }

    @Override public boolean shouldPause() { return false; }
    @Override public boolean shouldCloseOnEsc() { return false; }

    private record Btn(String key, String label, String sub, Runnable action) {}

    private Btn[] buttons() {
        MinecraftClient c = MinecraftClient.getInstance();
        return new Btn[]{
                new Btn("⛵", "harbor.ui.title.play", "harbor.ui.title.play_sub", () -> {
                    var addr = net.minecraft.client.network.ServerAddress.parse("142.4.219.127:25600");
                    var info = new net.minecraft.client.network.ServerInfo("Harbor",
                            "142.4.219.127:25600", net.minecraft.client.network.ServerInfo.ServerType.OTHER);
                    net.minecraft.client.gui.screen.multiplayer.ConnectScreen.connect(this, c, addr, info, false, null);
                }),
                new Btn("S", "harbor.ui.title.solo", null, () -> c.setScreen(new SelectWorldScreen(this))),
                new Btn("R", "harbor.ui.title.options", null, () -> c.setScreen(new HarborOptionsScreen(this, c.options))),
                new Btn("Q", "harbor.ui.title.quit", null, c::scheduleStop),
        };
    }

    // ── palette de la maquette index.html ──
    private static final int PAPER = 0xFFF2F5F1, INK = 0xFF0C2B33, CYAN = 0xFF1AA6B7,
            TEAL = 0xFF0E7C82, FOAM = 0xFFD8F0EC, NAVY = 0xFF0A3C55;

    private int btnW() { return Math.min(380, width / 2 - 40); }
    /** hauteur PAR INDEX : le bouton primaire (0) domine, comme la pile de tampons du kit. */
    private int btnH(int i) { return i == 0 ? 64 : 36; }
    private static final int BTN_GAP = 12;

    private int logoW() { return Math.min(Math.min(300, width / 2 - 50), (int) (height * 0.42f)); }
    private int logoH() { return logoW() * 312 / 480; }
    /** bas du pavillon « en ligne » : la pile ne doit JAMAIS remonter au-dessus. */
    private int flagBottom() { return (int) (height * 0.09f) + logoH() + 12 + 26; }
    private int stackTotalH() {
        int total = 0;
        for (int i = 0; i < 4; i++) total += btnH(i) + BTN_GAP;
        return total - BTN_GAP;
    }
    /** échelle de la pile : rétrécit quand la fenêtre est basse, au lieu de
     *  déborder sur le logo (le bug du premier rendu). */
    private float stackScale() {
        int avail = height - 16 - flagBottom() - 8;
        return Math.max(0.35f, Math.min(1f, avail / (float) stackTotalH()));
    }
    private int stackOriginY() { return height - 16 - (int) (stackTotalH() * stackScale()); }

    /** multiplie l'alpha d'un ARGB (fondus d'entrée). */
    private static int mulA(int argb, float f) {
        int a = (int) (((argb >>> 24) & 0xFF) * Math.max(0f, Math.min(1f, f)));
        return (a << 24) | (argb & 0x00FFFFFF);
    }

    /** BANNIÈRE CHEVRON de la maquette : corps rectangulaire + pointe droite
     *  (losange 45°). C'est LA silhouette des boutons du menu — pas une pilule. */
    private static void chevron(DrawContext ctx, float x, float y, float w, float h, int argb) {
        HarborShaders.rrect(ctx, x, y, w, h, 0, argb, 0, 0, 0.10f);
        float side = h * 0.7071f;
        ctx.getMatrices().push();
        ctx.getMatrices().translate(x + w, y + h / 2f, 0);
        ctx.getMatrices().multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Z.rotationDegrees(45f));
        HarborShaders.rrect(ctx, -side / 2f, -side / 2f, side, side, 0, argb, 0, 0, 0.10f);
        ctx.getMatrices().pop();
    }

    private int btnAt(double mx, double my) {
        float s = stackScale();
        double lx = (mx - 44) / s, ly = (my - stackOriginY()) / s;
        int bw = btnW(), y = 0;
        for (int i = 0; i < 4; i++) {
            int bh = btnH(i);
            if (lx >= 0 && lx <= bw && ly >= y && ly <= y + bh) return i;
            y += bh + BTN_GAP;
        }
        return -1;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        int i = btnAt(mouseX, mouseY);
        if (i >= 0 && (System.nanoTime() - openedNanos) / 1e9 > 0.6) {
            buttons()[i].action().run();
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        double t = (System.nanoTime() - openedNanos) / 1e9;
        float px = (mouseX - width / 2f) / width;
        float py = (mouseY - height / 2f) / height;

        int bgW = Math.max(width + 30, height * 1344 / 768 + 30);
        int bgH = bgW * 768 / 1344;
        ctx.drawTexture(BG, (int) (-15 + px * -12), (int) Math.min(0, (height - bgH) / 2f + py * -8),
                0, 0, bgW, bgH, bgW, bgH);
        // ── TRAITEMENT RISO DU KEY-ART (le fond lui-même est conservé) ──
        // 1. voile teal : tire la photo vers l'encre de la charte (duotone),
        //    sinon le key-art reste hors palette au milieu d'une UI teal.
        HarborShaders.rrect(ctx, 0, 0, width, height, 0, 0x3A0F5244);
        // 2. TRAME sérigraphique par-dessus l'image : la signature riso. En
        //    voile d'alpha, seule façon de tramer une texture.
        HarborShaders.screen(ctx, 0, 0, width, height, 0x42061F19, 5.2f, 0.30f);

        // scrim gauche : lisibilité logo + boutons sur le key-art
        ctx.fillGradient(0, 0, width / 2, height, 0x9A05121C, 0x2205121C);
        ctx.fillGradient(0, height - 120, width, height, 0x00000000, 0x66050E16);

        // fines rayures diagonales (pluie/trame) — détail discret de la maquette
        ctx.getMatrices().push();
        ctx.getMatrices().translate(0, 0, 0);
        for (int r = 0; r < 9; r++) {
            float rx = (r * 97 + (float) (t * 30)) % (width + 200) - 100;
            ctx.getMatrices().push();
            ctx.getMatrices().translate(rx, 0, 0);
            ctx.getMatrices().multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Z.rotationDegrees(18f));
            ctx.fill(0, -40, 1, height, 0x14CFF0FF);
            ctx.getMatrices().pop();
        }
        ctx.getMatrices().pop();

        // embruns qui remontent
        for (Spray s : sprays) {
            double sy = height - ((t * s.speed() + s.phase() * 40) % (height + 30));
            double sx = s.x() * width + Math.sin(t + s.phase()) * 14;
            ctx.fill((int) sx, (int) sy, (int) sx + (int) s.size(), (int) sy + (int) s.size(), 0x44CFF0FF);
        }

        // VRAI logo Harbor (480×312) qui TANGUE (roulis de bateau) — agrandi pour
        // porter l'écran comme sur la maquette (le logo EST la pièce maîtresse)
        int lw = logoW();
        int lh = logoH();
        float roll = (float) Math.sin(t * 0.9) * 3.2f;
        float bob = (float) Math.sin(t * 1.3) * 6f;
        ctx.getMatrices().push();
        ctx.getMatrices().translate(34 + lw / 2f + px * -6, height * 0.09f + lh / 2f + bob, 0);
        ctx.getMatrices().multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Z.rotationDegrees(roll));
        ctx.drawTexture(LOGO, -lw / 2, -lh / 2, 0, 0, lw, lh, lw, lh);
        ctx.getMatrices().pop();

        // ── PAVILLON « SERVEUR EN LIGNE » : fanion teal à ghost cyan, qui ondule ──
        double flagAt = t - 0.55;
        if (flagAt > 0) {
            float fEase = 1 - (1 - (float) Math.min(1, flagAt * 3.2)) * (1 - (float) Math.min(1, flagAt * 3.2));
            if (now() - lastPopTick > 4600) {
                lastPopTick = now();
                onlineCount = Math.max(20, onlineCount + (Math.random() < 0.5 ? -1 : 1));
            }
            var lbl = Text.translatable("harbor.ui.title.online_label").setStyle(HarborUi.BOLD);
            var pop = Text.translatable("harbor.ui.title.online", onlineCount).setStyle(FONT);
            int fw = 26 + textRenderer.getWidth(lbl) + 8 + textRenderer.getWidth(pop) + 18, fh = 22;
            int fy = (int) (height * 0.09f + lh + 12);
            int fx = 34 + (int) ((1 - fEase) * -40);
            float sway = (float) Math.sin(t * 1.1) * 0.5f;
            ctx.getMatrices().push();
            ctx.getMatrices().translate(fx, fy, 0);
            ctx.getMatrices().multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Z.rotationDegrees(-0.7f + sway));
            chevron(ctx, 2.6f, 2f, fw, fh, mulA(CYAN, fEase * 0.75f));  // ghost décalée
            chevron(ctx, 0, 0, fw, fh, mulA(TEAL, fEase));
            float pulse = (float) (0.5 + 0.5 * Math.sin(t * 2.9));
            HarborShaders.rrect(ctx, 8, fh / 2f - 7, 14, 14, 7, mulA(0xFF3ED598, pulse * 0.35f * fEase));
            HarborShaders.rrect(ctx, 11, fh / 2f - 4, 8, 8, 4, mulA(0xFF3ED598, fEase));
            ctx.drawText(textRenderer, lbl, 26, 7, mulA(FOAM, fEase), false);
            ctx.drawText(textRenderer, pop, 26 + textRenderer.getWidth(lbl) + 8, 7, mulA(0xBFD8F0EC, fEase), false);
            ctx.getMatrices().pop();
        }

        // ── PILE DE TAMPONS CHEVRON (la maquette) : le tampon s'ABAT sur le
        // papier (scale 1.7 → 0.94 → 1 + fade), ghost-encres décalées en sens
        // opposés, hover = glisse (6,-3) + ghosts qui s'écartent ──
        Btn[] btns = buttons();
        int bw = btnW(), bx = 0;
        int hov = btnAt(mouseX, mouseY);
        float ss = stackScale();
        ctx.getMatrices().push();
        ctx.getMatrices().translate(44, stackOriginY(), 0);
        ctx.getMatrices().scale(ss, ss, 1f);
        int y = 0;
        for (int i = 0; i < btns.length; i++) {
            int bh = btnH(i);
            double at = t - 0.55 - i * 0.11;
            if (at < 0) { y += bh + BTN_GAP; continue; }
            float in = (float) Math.min(1, at * 2.4);
            // stampIn : 1.7 → 0.94 (55 %) → 1.0
            float sc = in < 0.55f ? 1.7f - (1.7f - 0.94f) * (in / 0.55f)
                    : 0.94f + 0.06f * ((in - 0.55f) / 0.45f);
            float ap = Math.min(1f, in * 2.2f);
            boolean isHov = hov == i && t > 0.8;
            boolean primary = i == 0;
            float hoverX = isHov ? 6 : 0, hoverY = isHov ? -3 : 0;

            ctx.getMatrices().push();
            ctx.getMatrices().translate(bx + bw / 2f + hoverX, y + bh / 2f + hoverY, 0);
            ctx.getMatrices().scale(sc, sc, 1f);
            if (isHov) ctx.getMatrices().multiply(
                    net.minecraft.util.math.RotationAxis.POSITIVE_Z.rotationDegrees(-0.4f));
            ctx.getMatrices().translate(-(bx + bw / 2f), -(y + bh / 2f), 0);

            // ghost-encres : cyan vers bas-gauche ; primaire = + foam vers haut-droite
            float g = isHov ? 5 : 3;
            chevron(ctx, bx - g, y + g - 1, bw, bh, mulA(primary ? TEAL : CYAN, ap * (primary ? 1f : 0.7f)));
            if (primary) chevron(ctx, bx + g - 1, y - g + 1, bw, bh, mulA(FOAM, ap * 0.9f));
            // bord encre + corps
            chevron(ctx, bx - 1.5f, y - 1.5f, bw + 3, bh + 3, mulA(INK, ap));
            int bodyCol = primary ? PAPER : (isHov ? TEAL : NAVY);
            chevron(ctx, bx, y, bw, bh, mulA(bodyCol, ap));

            // touche clavier (carré bordé, comme .key de la maquette)
            int isz = primary ? 34 : 22, iy = y + (bh - isz) / 2, ixx = bx + 12;
            int keyBg = primary ? INK : 0x1ED8F0EC;
            int keyBorder = primary ? INK : 0x66D8F0EC;
            HarborShaders.rrect(ctx, ixx - 1.5f, iy - 1.5f, isz + 3, isz + 3, 0, mulA(keyBorder, ap));
            HarborShaders.rrect(ctx, ixx, iy, isz, isz, 0, mulA(keyBg, ap));
            var keyTxt = Text.literal(btns[i].key()).setStyle(HarborUi.BOLD);
            ctx.drawText(textRenderer, keyTxt, ixx + (isz - textRenderer.getWidth(keyTxt)) / 2,
                    iy + (isz - 8) / 2, mulA(FOAM, ap), false);

            int lx = ixx + isz + 14;
            var label = Text.translatable(btns[i].label()).setStyle(HarborUi.BOLD);
            if (primary) {
                // libellé ÉNORME, ombre cyan décalée (text-shadow de la maquette)
                float ls = 2.1f;
                ctx.getMatrices().push();
                ctx.getMatrices().translate(lx, y + 9, 0);
                ctx.getMatrices().scale(ls, ls, 1f);
                ctx.drawText(textRenderer, label, 2, 1, mulA(0x801AA6B7, ap), false);
                ctx.drawText(textRenderer, label, 0, 0, mulA(INK, ap), false);
                ctx.getMatrices().pop();
                if (btns[i].sub() != null) {
                    var sub = Text.translatable(btns[i].sub()).setStyle(FONT);
                    ctx.drawText(textRenderer, sub, lx + 2, y + 9 + 20 + 6, mulA(TEAL, ap), false);
                }
                float nudge = (float) (0.5 + 0.5 * Math.sin(t * (isHov ? 9 : 3.9))) * 8f;
                var arrow = Text.literal("➤").setStyle(HarborUi.BOLD);
                ctx.getMatrices().push();
                ctx.getMatrices().translate(bx + bw - 44 + nudge, y + bh / 2f - 9, 0);
                ctx.getMatrices().scale(2.0f, 2.0f, 1f);
                ctx.drawText(textRenderer, arrow, 0, 0, mulA(INK, ap), false);
                ctx.getMatrices().pop();
            } else {
                float ls = 1.35f;
                ctx.getMatrices().push();
                ctx.getMatrices().translate(lx, y + (bh - ls * 9) / 2f, 0);
                ctx.getMatrices().scale(ls, ls, 1f);
                ctx.drawText(textRenderer, label, 0, 0, mulA(isHov ? 0xFFFFFFFF : FOAM, ap), false);
                ctx.getMatrices().pop();
            }
            ctx.getMatrices().pop();
            y += bh + BTN_GAP;
        }
        ctx.getMatrices().pop();   // fin échelle de pile

        // ── marques de repérage d'imprimeur (4 coins) ──
        regmark(ctx, 12, 12); regmark(ctx, width - 25, 12);
        regmark(ctx, 12, height - 25); regmark(ctx, width - 25, height - 25);

        // ── colophon studio + nuancier de calibrage (détail d'imprimeur) ──
        ctx.drawText(textRenderer, Text.literal("HARBOR — Studio Echelon").setStyle(FONT),
                8, height - 12, 0x66B0D8E8, false);
        var ver = Text.translatable("harbor.ui.title.version").setStyle(FONT);
        int vw = textRenderer.getWidth(ver);
        int[] calib = {0xFF0C2B33, 0xFF1AA6B7, 0xFF0E7C82, 0xFF1F8F6E, 0xFFD8F0EC};
        int cx = width - 8 - calib.length * 9;
        for (int k = 0; k < calib.length; k++) ctx.fill(cx + k * 9, height - 20, cx + k * 9 + 7, height - 13, calib[k]);
        ctx.drawText(textRenderer, ver, cx - vw - 10, height - 12, 0x66B0D8E8, false);
    }

    /** marque de repérage : cercle + croix, opacité .4 (détail d'imprimeur). */
    private static void regmark(DrawContext ctx, int x, int y) {
        HarborShaders.rrect(ctx, x, y, 13, 13, 6.5f, 0x66D8F0EC, 0, 1.3f);
        ctx.fill(x, y + 6, x + 13, y + 7, 0x44D8F0EC);
        ctx.fill(x + 6, y, x + 7, y + 13, 0x44D8F0EC);
    }

    private static long now() { return System.currentTimeMillis(); }
}
