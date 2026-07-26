package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.HarborShaders;
import gg.echelon.harbor.client.HarborUi;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.DeathScreen;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ÉCRAN DE MORT HARBOR : le dégradé rouge pixelisé du vanilla laisse place à
 * une nuit d'abîme (voile navy + vignette rouge sourde en SDF flou), un bandeau
 * arrondi et le titre en fonte Glofin, mesuré et clampé. La cause de la mort et
 * le score sont posés sur des fiches. Les boutons sont déjà des pilules Harbor
 * (PressableWidgetMixin).
 */
@Mixin(DeathScreen.class)
public abstract class DeathScreenMixin extends net.minecraft.client.gui.screen.Screen {

    // title est hérité de Screen : on passe par l'héritage du mixin, un @Shadow
    // ne le trouverait pas dans DeathScreen
    protected DeathScreenMixin(Text title) { super(title); }

    @Shadow private Text scoreText;

    @Unique private long harbor$openedAt = 0L;
    @Unique private Text harbor$title;

    @Inject(method = "renderBackground", at = @At("HEAD"), cancellable = true)
    private void harbor$bg(DrawContext ctx, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        ci.cancel();
        DeathScreen self = (DeathScreen) (Object) this;
        int w = self.width, h = self.height;
        if (harbor$openedAt == 0L) harbor$openedAt = Util.getMeasuringTimeMs();
        float fade = MathHelper.clamp((Util.getMeasuringTimeMs() - harbor$openedAt) / 900f, 0f, 1f);

        // l'abîme : le monde s'éteint en navy, pas en rouge pixel
        ctx.fill(0, 0, w, h, ((int) (0xE0 * fade) << 24) | 0x050B10);

        // vignette rouge sourde : quatre bandes SDF très floues sur les bords
        int red = ((int) (0x60 * fade) << 24) | 0x2A0808;
        float b = Math.max(w, h) * 0.34f, blur = b * 0.55f;
        HarborShaders.rrect(ctx, -b, -b, w + b * 2, b, 0, red, blur, 0);
        HarborShaders.rrect(ctx, -b, h, w + b * 2, b, 0, red, blur, 0);
        HarborShaders.rrect(ctx, -b, 0, b, h, 0, red, blur, 0);
        HarborShaders.rrect(ctx, w, 0, b, h, 0, red, blur, 0);
    }

    @Inject(method = "render", at = @At("HEAD"))
    private void harbor$panel(DrawContext ctx, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        DeathScreen self = (DeathScreen) (Object) this;
        float cx = self.width / 2f;
        float fade = MathHelper.clamp((Util.getMeasuringTimeMs() - harbor$openedAt) / 700f, 0f, 1f);
        float rise = (1f - fade) * (1f - fade) * 18f;

        // bandeau du titre
        HarborShaders.rrect(ctx, cx - 154, 30 - rise, 308, 48, 14, 0x8C0D181E, 0, 0, 0.06f);
        HarborShaders.outline(ctx, cx - 154, 30 - rise, 308, 48, 14, 1.2f, 0x44E8544A);

        if (harbor$title == null) {
            harbor$title = Text.literal("TU AS SOMBRÉ").setStyle(HarborUi.TITLE);
        }
        var tr = MinecraftClient.getInstance().textRenderer;
        int tw = tr.getWidth(harbor$title);                 // Glofin est large : on mesure
        int tx = (int) (cx - Math.min(tw, 288) / 2f);        // et on clampe dans le bandeau
        ctx.drawText(tr, harbor$title, tx, (int) (44 - rise), 0xFFE8544A, false);

        // fiche cause de la mort + score (le vanilla écrit dessus, en smooth)
        HarborShaders.rrect(ctx, cx - 140, 78, 280, 38, 11, 0x700D181E);
    }

    /**
     * Titre vanilla neutralisé : on ne peut pas vider le champ (Screen.title est
     * final), donc on supprime son dessin — c'est le 1er des 3
     * drawCenteredTextWithShadow de render(), les 2 autres restent.
     */
    @org.spongepowered.asm.mixin.injection.Redirect(
            method = "render",
            at = @At(value = "INVOKE", ordinal = 0,
                     target = "Lnet/minecraft/client/gui/DrawContext;drawCenteredTextWithShadow("
                            + "Lnet/minecraft/client/font/TextRenderer;Lnet/minecraft/text/Text;III)V"))
    private void harbor$dropVanillaTitle(DrawContext ctx, net.minecraft.client.font.TextRenderer tr,
                                         Text text, int x, int y, int color) {
        // no-op : notre titre est dessiné dans harbor$panel
    }

    /** textes en fonte smooth. */
    @Inject(method = "init", at = @At("TAIL"))
    private void harbor$restyle(CallbackInfo ci) {
        harbor$openedAt = Util.getMeasuringTimeMs();
        if (scoreText != null) {
            scoreText = scoreText.copy().styled(s -> s.withFont(Identifier.of("harbor", "smooth")));
        }
    }
}
