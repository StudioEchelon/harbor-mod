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

    public HarborTitleScreen() {
        super(Text.literal("Harbor"));
        Random rnd = new Random();
        for (int i = 0; i < sprays.length; i++)
            sprays[i] = new Spray(rnd.nextFloat(), 8 + rnd.nextFloat() * 18, 2 + rnd.nextFloat() * 4,
                    rnd.nextFloat() * 6.28f);
    }

    @Override public boolean shouldPause() { return false; }
    @Override public boolean shouldCloseOnEsc() { return false; }

    private record Btn(String label, Runnable action) {}

    private Btn[] buttons() {
        MinecraftClient c = MinecraftClient.getInstance();
        return new Btn[]{
                new Btn("harbor.ui.title.play", () -> {
                    var addr = net.minecraft.client.network.ServerAddress.parse("142.4.219.127:25600");
                    var info = new net.minecraft.client.network.ServerInfo("Harbor",
                            "142.4.219.127:25600", net.minecraft.client.network.ServerInfo.ServerType.OTHER);
                    net.minecraft.client.gui.screen.multiplayer.ConnectScreen.connect(this, c, addr, info, false, null);
                }),
                new Btn("harbor.ui.title.solo", () -> c.setScreen(new SelectWorldScreen(this))),
                new Btn("harbor.ui.title.options", () -> c.setScreen(new HarborOptionsScreen(this, c.options))),
                new Btn("harbor.ui.title.quit", c::scheduleStop),
        };
    }

    private int btnW() { return Math.min(168, width / 2 - 60); }
    private int btnH() { return 26; }

    private int btnAt(double mx, double my) {
        int bw = btnW(), bh = btnH();
        int x = 34, y0 = height - 4 * (bh + 5) - 24;
        for (int i = 0; i < 4; i++) {
            int y = y0 + i * (bh + 6);
            if (mx >= x && mx <= x + bw && my >= y && my <= y + bh) return i;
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

        // embruns qui remontent
        for (Spray s : sprays) {
            double sy = height - ((t * s.speed() + s.phase() * 40) % (height + 30));
            double sx = s.x() * width + Math.sin(t + s.phase()) * 14;
            ctx.fill((int) sx, (int) sy, (int) sx + (int) s.size(), (int) sy + (int) s.size(), 0x44CFF0FF);
        }

        // VRAI logo Harbor (480×312) qui TANGUE (roulis de bateau)
        int lw = Math.min(Math.min(230, width / 2 - 50), (int) (height * 0.55f));
        int lh = lw * 312 / 480;
        float roll = (float) Math.sin(t * 0.9) * 3.2f;
        float bob = (float) Math.sin(t * 1.3) * 6f;
        ctx.getMatrices().push();
        ctx.getMatrices().translate(34 + lw / 2f + px * -6, height * 0.10f + lh / 2f + bob, 0);
        ctx.getMatrices().multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Z.rotationDegrees(roll));
        ctx.drawTexture(LOGO, -lw / 2, -lh / 2, 0, 0, lw, lh, lw, lh);
        ctx.getMatrices().pop();

        // boutons cascade : pilules SDF modernes (primaire crème, secondaires nuit)
        Btn[] btns = buttons();
        int bw = btnW(), bh = btnH();
        int bx = 34, by0 = height - 4 * (bh + 5) - 24;
        int hov = btnAt(mouseX, mouseY);
        for (int i = 0; i < btns.length; i++) {
            double at = t - 0.35 - i * 0.10;
            if (at < 0) continue;
            float in = (float) Math.min(1, at * 4);
            float ease = 1 - (1 - in) * (1 - in);
            int slide = (int) ((1 - ease) * -160);
            int y = by0 + i * (bh + 6);
            boolean isHov = hov == i && t > 0.6;
            boolean primary = i == 0;
            int lift = isHov ? 2 : 0;
            // TOUCHES « TIMBRE » : coins chanfreinés + material toon, comme
            // partout ailleurs. L'ancienne pilule (rayon h/2, ombre dure
            // 0xB0050E16, embossTop ~10 quads) était le dernier reste de
            // l'ancienne DA sur cet écran.
            float ch = Math.min(7f, (bh - 2) * 0.30f);
            HarborShaders.key(ctx, bx + slide, y - lift, bw - 2, bh - 2, ch,
                    primary ? (isHov ? 0xFFFFFBF2 : 0xFFF2E9DA)
                            : (isHov ? 0xF01B4A3E : 0xE00F3A30), true);
            // graisse Bold : ce sont des actions, comme les touches du kit
            var label = Text.translatable(btns[i].label()).setStyle(HarborUi.BOLD);
            ctx.drawText(textRenderer, label,
                    bx + slide + (bw - 2 - textRenderer.getWidth(label)) / 2,
                    y - lift + (bh - 10) / 2,
                    primary ? 0xFF17242A : (isHov ? 0xFFFFFFFF : 0xFFCFE0EC), false);
        }

        ctx.drawText(textRenderer, Text.literal("HARBOR — Studio Echelon").setStyle(FONT),
                8, height - 12, 0x66B0D8E8, false);
        ctx.drawText(textRenderer, Text.translatable("harbor.ui.title.version").setStyle(FONT),
                width - 130, height - 12, 0x66B0D8E8, false);
    }
}
