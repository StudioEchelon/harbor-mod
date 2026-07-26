package gg.echelon.harbor.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.narration.NarrationMessageBuilder;
import net.minecraft.client.gui.widget.PressableWidget;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.text.Text;

import java.util.function.IntConsumer;

/**
 * Pastille de couleur de la palette de chat : disque SDF plein, halo au survol,
 * liseré crème. Le mode « effacer » affiche une croix sur un fond neutre.
 */
public class ColorSwatchButton extends PressableWidget {

    private final int rgb;
    private final boolean eraser;
    private final IntConsumer action;

    public ColorSwatchButton(int x, int y, int size, int rgb, boolean eraser, IntConsumer action) {
        super(x, y, size, size, Text.empty());
        this.rgb = rgb;
        this.eraser = eraser;
        this.action = action;
    }

    @Override
    public void onPress() { action.accept(rgb); }

    /** jamais focusable : le focus doit rester sur le champ de chat. */
    @Override
    public net.minecraft.client.gui.navigation.GuiNavigationPath getNavigationPath(
            net.minecraft.client.gui.navigation.GuiNavigation navigation) {
        return null;
    }

    @Override
    public void playDownSound(net.minecraft.client.sound.SoundManager sm) {
        sm.play(PositionedSoundInstance.master(gg.echelon.harbor.HarborSounds.UI_SELECT, 1.5f, 0.5f));
    }

    @Override
    protected void renderWidget(DrawContext ctx, int mouseX, int mouseY, float delta) {
        int x = getX(), y = getY(), w = getWidth(), h = getHeight();
        boolean hover = isHovered();
        float r = w / 2f;
        // ombre portée douce, puis disque, puis liseré
        HarborShaders.shadow(ctx, x, y + 1, w, h, r, hover ? 8f : 6f, 0x50050B10);
        HarborShaders.rrect(ctx, x, y, w, h, r, 0xFF000000 | (eraser ? 0x1B2A36 : rgb));
        HarborShaders.outline(ctx, x, y, w, h, r, hover ? 1.6f : 1.0f,
                hover ? 0xFFF2E9DA : 0x55FFFFFF);
        if (eraser) {
            var tr = MinecraftClient.getInstance().textRenderer;
            Text x2 = HarborUi.t("✖");
            ctx.drawText(tr, x2, x + w / 2 - tr.getWidth(x2) / 2, y + (h - 8) / 2, 0xFFE0908A, false);
        }
    }

    @Override
    protected void appendClickableNarrations(NarrationMessageBuilder builder) {
        appendDefaultNarrations(builder);
    }
}
