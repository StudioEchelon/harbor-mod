package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.HarborShaders;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.SplashOverlay;
import net.minecraft.resource.ResourceReload;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Optional;
import java.util.function.Consumer;

/**
 * SPLASH HARBOR / STUDIO ECHELON : on annule le splash orange Mojang et on peint
 * le nôtre — fond bleu-gris profond dégradé, logo Studio Echelon en fondu doux,
 * barre de progression SDF qui suit la vraie progression du reload.
 *
 * PRUDENT : ce rendu arrive TRÈS tôt (le tout premier reload de ressources).
 * Les shaders SDF (HarborShaders.RRECT) et les fonts custom peuvent ne pas être
 * encore chargés → tout est protégé par des fallbacks (fillGradient/fill vanilla,
 * font par défaut). On réplique fidèlement le CYCLE DE VIE vanilla (timings de
 * fondu, fin du reload, exceptionHandler, setOverlay(null)) pour ne jamais rester
 * coincé sur le splash ni casser le démarrage.
 */
@Mixin(SplashOverlay.class)
public abstract class SplashOverlayMixin {

    @Shadow @Final private MinecraftClient client;
    @Shadow @Final private ResourceReload reload;
    @Shadow @Final private Consumer<Optional<Throwable>> exceptionHandler;
    @Shadow @Final private boolean reloading;
    @Shadow private float progress;
    @Shadow private long reloadCompleteTime;
    @Shadow private long reloadStartTime;

    @Unique private static final Identifier HARBOR_LOGO =
            Identifier.of("harbor", "textures/gui/studio_echelon_logo.png");
    @Unique private static final Text HARBOR$LABEL = Text.literal("STUDIO ECHELON");
    @Unique private long harbor$firstRenderMs = -1L;

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void harbor$render(DrawContext ctx, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        ci.cancel();

        int w = ctx.getScaledWindowWidth();
        int h = ctx.getScaledWindowHeight();
        long now = Util.getMeasuringTimeMs();
        if (harbor$firstRenderMs < 0) harbor$firstRenderMs = now;

        if (this.reloading && this.reloadStartTime == -1L) this.reloadStartTime = now;

        float f = this.reloadCompleteTime > -1L ? (float) (now - this.reloadCompleteTime) / 1000.0F : -1.0F;
        float g = this.reloadStartTime > -1L ? (float) (now - this.reloadStartTime) / 500.0F : -1.0F;

        // alpha global du splash (1 = plein, 0 = disparu). Fidèle au vanilla.
        float alpha;
        boolean drawBehind = false;
        if (f >= 1.0F) {                       // fondu de sortie : on révèle l'écran derrière
            alpha = 1.0F - MathHelper.clamp(f - 1.0F, 0.0F, 1.0F);
            drawBehind = true;
        } else if (this.reloading) {           // reload en jeu : fondu d'entrée sur l'écran courant
            alpha = MathHelper.clamp(g, 0.0F, 1.0F);
            drawBehind = g < 1.0F;
        } else {                               // premier lancement : plein écran opaque
            alpha = 1.0F;
        }

        if (drawBehind && this.client.currentScreen != null) {
            this.client.currentScreen.render(ctx, mouseX, mouseY, delta);
        }

        // ── FOND bleu-gris dégradé ────────────────────────────────────────
        int aBg = (int) (alpha * 255.0F) & 0xFF;
        int top = (aBg << 24) | 0x16242E;     // bleu-gris profond
        int bot = (aBg << 24) | 0x0A131A;     // navy sombre (proche 0x0D181E)
        ctx.fillGradient(0, 0, w, h, top, bot);
        // halo doux derrière le logo (SDF si dispo, sinon on s'en passe)
        if (HarborShaders.RRECT != null && aBg > 0) {
            int glowA = (int) (alpha * 46.0F) & 0xFF;
            HarborShaders.rrect(ctx, w / 2f - 150, h / 2f - 130, 300, 220, 110,
                    (glowA << 24) | 0x2E5A78, 26f, 0);
        }

        // ── LOGO Studio Echelon en fondu ─────────────────────────────────
        float appear = MathHelper.clamp((now - harbor$firstRenderMs) / 480.0F, 0.0F, 1.0F);
        appear = 1.0F - (1.0F - appear) * (1.0F - appear);   // ease-out
        float logoA = Math.min(appear, alpha);
        int size = Math.max(96, Math.min(w, h) / 4);          // taille adaptative
        int lx = (w - size) / 2;
        int ly = h / 2 - size / 2 - (int) (12 * (1 - appear)); // léger glissement vers le haut
        com.mojang.blaze3d.systems.RenderSystem.enableBlend();
        com.mojang.blaze3d.systems.RenderSystem.defaultBlendFunc();
        ctx.setShaderColor(1f, 1f, 1f, logoA);
        ctx.drawTexture(HARBOR_LOGO, lx, ly, size, size, 0f, 0f, 256, 256, 256, 256);
        ctx.setShaderColor(1f, 1f, 1f, 1f);

        // ── BARRE de progression (SDF, fallback fill) ────────────────────
        this.progress = MathHelper.clamp(this.progress * 0.95F + this.reload.getProgress() * 0.05F, 0.0F, 1.0F);
        int barW = Math.min(260, w - 80);
        int bx = (w - barW) / 2;
        int by = ly + size + 26;
        float bh = 6f;
        float p = MathHelper.clamp(this.progress, 0f, 1f);
        int trackA = (int) (alpha * 140.0F) & 0xFF;
        int fillA = (int) (alpha * 255.0F) & 0xFF;
        if (HarborShaders.RRECT != null) {
            HarborShaders.rrect(ctx, bx, by, barW, bh, bh / 2f, (trackA << 24) | 0x0A1622);
            HarborShaders.rrect(ctx, bx, by, Math.max(bh, barW * p), bh, bh / 2f,
                    (fillA << 24) | 0x5AE68C);
            if (p > 0.01f && p < 0.999f) {
                float glow = 0.5f + 0.35f * (float) Math.sin(now / 240.0);
                int ga = (int) (alpha * glow * 255.0F) & 0xFF;
                HarborShaders.rrect(ctx, bx + barW * p - bh, by - 1, bh + 2, bh + 2,
                        (bh + 2) / 2f, (ga << 24) | 0xFFFFFF);
            }
        } else {
            // shaders pas encore prêts : barre plate vanilla, sans jamais rien casser
            ctx.fill(bx, (int) by, bx + barW, (int) (by + bh), (trackA << 24) | 0x0A1622);
            ctx.fill(bx, (int) by, bx + Math.max((int) bh, (int) (barW * p)), (int) (by + bh),
                    (fillA << 24) | 0x5AE68C);
        }

        // ── ligne discrète (font par défaut, protégée) ───────────────────
        if (alpha > 0.05f) {
            try {
                Text label = HARBOR$LABEL;
                int tw = this.client.textRenderer.getWidth(label);
                int textA = (int) (alpha * appear * 120.0F) & 0xFF;
                if (textA > 4) {
                    ctx.drawText(this.client.textRenderer, label, (w - tw) / 2, by + 14,
                            (textA << 24) | 0xBFD4E0, false);
                }
            } catch (Throwable ignored) {
                // font pas encore dispo à ce stade : on n'affiche simplement rien
            }
        }

        // ── CYCLE DE VIE vanilla (à préserver à l'identique) ─────────────
        if (f >= 2.0F) {
            this.client.setOverlay(null);
        }
        if (this.reloadCompleteTime == -1L && this.reload.isComplete()
                && (!this.reloading || g >= 2.0F)) {
            try {
                this.reload.throwException();
                this.exceptionHandler.accept(Optional.empty());
            } catch (Throwable t) {
                this.exceptionHandler.accept(Optional.of(t));
            }
            this.reloadCompleteTime = Util.getMeasuringTimeMs();
            if (this.client.currentScreen != null) {
                this.client.currentScreen.init(this.client, w, h);
            }
        }
    }
}
