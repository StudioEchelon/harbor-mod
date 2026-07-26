package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.HarborShaders;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.widget.PressableWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * BOUTONS VANILLA → PILULES HARBOR : tous les boutons pressables du jeu
 * (menu multijoueur, écran de mort, déconnexion, options…) passent en SDF
 * arrondi navy, liseré vert Harbor au survol, libellé en fonte smooth.
 * Les boutons à texture propre (TexturedButtonWidget…) redéfinissent
 * renderWidget et ne sont donc pas touchés.
 */
@Mixin(PressableWidget.class)
public abstract class PressableWidgetMixin extends net.minecraft.client.gui.widget.ClickableWidget {

    // ces membres vivent sur ClickableWidget, pas sur PressableWidget : on passe
    // par l'héritage du mixin, un @Shadow ne les y trouverait pas
    protected PressableWidgetMixin(int x, int y, int w, int h, Text message) { super(x, y, w, h, message); }

    @Unique private static final Identifier HARBOR$SMOOTH = Identifier.of("harbor", "smooth");

    /** libellé restylé, mis en cache (zéro allocation par frame). */
    @Unique private Text harbor$label;
    @Unique private Text harbor$labelSrc;

    @Inject(method = "renderWidget", at = @At("HEAD"), cancellable = true)
    private void harbor$pill(DrawContext ctx, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        ci.cancel();
        int x = getX(), y = getY(), w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        boolean hover = this.active && isSelected();
        int alpha = (int) (Math.max(0.25f, Math.min(1f, this.alpha)) * 255f) << 24;
        float r = Math.min(9f, h / 2f);

        HarborShaders.rrect(ctx, x, y + 2, w, h, r, (alpha >>> 1) & 0xFF000000 | 0x040709, 3.5f, 0);
        HarborShaders.rrect(ctx, x, y, w, h, r,
                alpha | (this.active ? (hover ? 0x16303C : 0x0D181E) : 0x121A1F), 0, 0, 0.05f);
        HarborShaders.outline(ctx, x, y, w, h, r, 1.2f,
                this.active ? (hover ? alpha | 0x5AE68C : 0x33FFFFFF) : 0x22FFFFFF);
        HarborShaders.rrect(ctx, x + r * 0.7f, y + 1.4f, w - r * 1.4f, 1.6f, 0.8f, 0x1AFFFFFF);

        Text src = getMessage();
        if (src != harbor$labelSrc) {
            harbor$labelSrc = src;
            harbor$label = src.copy().styled(s -> s.withFont(HARBOR$SMOOTH));
        }
        var tr = MinecraftClient.getInstance().textRenderer;
        int col = this.active ? (hover ? 0x5AE68C : 0xE6F2EC) : 0x6C7C86;
        ctx.drawText(tr, harbor$label, x + w / 2 - tr.getWidth(harbor$label) / 2,
                y + (h - 8) / 2, alpha | col, false);
    }
}
