package gg.echelon.harbor.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.narration.NarrationMessageBuilder;
import net.minecraft.client.gui.widget.PressableWidget;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Util;

import java.util.function.BooleanSupplier;

/** Bouton de la barre de chat, rendu kit HarborUi (fond sombre + liseré accent,
 *  état actif doré). */
public class ChatBarButton extends PressableWidget {

    private final Runnable action;
    private final BooleanSupplier active;
    private final int accent;
    /** pastille « non lu » (canal MP notamment) — null = jamais affichée. */
    private BooleanSupplier unread;

    public ChatBarButton withUnread(BooleanSupplier s) { this.unread = s; return this; }

    public ChatBarButton(int x, int y, int w, int h, Text label, int accent,
                         Runnable action, BooleanSupplier active) {
        super(x, y, w, h, label);
        this.action = action;
        this.active = active;
        this.accent = accent;
    }

    @Override
    public void onPress() { action.run(); }

    /** jamais focusable (Tab/clic) : le focus doit rester sur le champ de chat. */
    @Override
    public net.minecraft.client.gui.navigation.GuiNavigationPath getNavigationPath(
            net.minecraft.client.gui.navigation.GuiNavigation navigation) {
        return null;
    }

    @Override
    public void playDownSound(net.minecraft.client.sound.SoundManager sm) {
        sm.play(PositionedSoundInstance.master(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.6f, 0.4f));
    }

    @Override
    protected void renderWidget(DrawContext ctx, int mouseX, int mouseY, float delta) {
        var tr = MinecraftClient.getInstance().textRenderer;
        boolean on = active.getAsBoolean();
        boolean hover = isHovered();
        int a = accent & 0xFFFFFF;
        int x = getX(), y = getY(), w = getWidth(), h = getHeight();
        int lift = hover && !on ? 1 : 0;
        // pilule SDF moderne : actif = crème pleine, sinon nuit translucide + liseré accent
        if (on) {
            HarborShaders.rrect(ctx, x + 1, y + 2, w - 1, h, h / 2f, 0x9A050B10);
            HarborShaders.rrect(ctx, x, y, w, h, h / 2f, 0xFFF2E9DA, 0, 0, 0.05f);
        } else {
            HarborShaders.rrect(ctx, x, y - lift, w, h, h / 2f,
                    hover ? 0xE6152430 : 0xC80D161E, 0, 0, 0.07f);
            HarborShaders.outline(ctx, x, y - lift, w, h, h / 2f, 1.1f,
                    ((hover ? 0xB4 : 0x50) << 24) | a);
        }
        int tc = on ? 0xFF17242A : hover ? 0xFFFFFFFF : 0xFF000000 | a;
        ctx.drawText(tr, getMessage(),
                x + w / 2 - tr.getWidth(getMessage()) / 2, y - lift + (h - 8) / 2 + 1, tc, false);
        // pastille « non lu » : petit point corail pulsé en haut à droite
        if (unread != null && unread.getAsBoolean() && !on) {
            float pulse = 0.6f + 0.4f * (float) Math.sin(Util.getMeasuringTimeMs() * 0.006);
            int alpha = (int) (170 + 85 * pulse) & 0xFF;
            HarborShaders.rrect(ctx, x + w - 4.5f, y - lift - 1.5f, 5, 5, 2.5f,
                    (alpha << 24) | 0xFF7A5A);
        }
    }

    @Override
    protected void appendClickableNarrations(NarrationMessageBuilder builder) {
        appendDefaultNarrations(builder);
    }
}
