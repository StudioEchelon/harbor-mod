package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.HarborShaders;
import gg.echelon.harbor.client.HarborUi;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.BossBarHud;
import net.minecraft.client.gui.hud.ClientBossBar;
import net.minecraft.entity.boss.BossBar;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.UUID;

/**
 * BOSSBAR HARBOR : le rendu vanilla (textures notchées) est annulé et remplacé
 * par un panneau SDF navy arrondi — nom en font smooth, barre de remplissage
 * arrondie teintée selon la couleur de la bossbar, tête lumineuse animée
 * (glow sinus) et pourcentage. Empilement vertical propre si plusieurs barres.
 */
@Mixin(BossBarHud.class)
public abstract class BossBarHudMixin {

    @Shadow @Final private MinecraftClient client;
    @Shadow @Final Map<UUID, ClientBossBar> bossBars;

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void harbor$render(DrawContext ctx, CallbackInfo ci) {
        ci.cancel();
        if (bossBars.isEmpty()) {
            gg.echelon.harbor.client.WailaHud.bossBarBottom = 0;   // le WAILA remonte
            return;
        }

        int sw = ctx.getScaledWindowWidth();
        int w = Math.min(222, sw - 60);
        int panelH = 27, gap = 6;
        int y = 12;
        long now = Util.getMeasuringTimeMs();
        var tr = client.textRenderer;

        for (ClientBossBar bar : bossBars.values()) {
            int x = (sw - w) / 2;

            // panneau navy semi-transparent + liseré discret
            HarborShaders.rrect(ctx, x, y, w, panelH, 9, 0xC80D181E, 0, 0, 0.07f);
            HarborShaders.outline(ctx, x, y, w, panelH, 9, 1.1f, 0x22FFFFFF);

            // nom (font smooth) + pourcentage à droite
            float pct = MathHelper.clamp(bar.getPercent(), 0f, 1f);
            Text name = bar.getName().copy().fillStyle(HarborUi.FONT);
            ctx.drawText(tr, name, x + 10, y + 5, 0xFFF2E9DA, false);
            Text pctT = HarborUi.t(Math.round(pct * 100) + " %");
            ctx.drawText(tr, pctT, x + w - 10 - tr.getWidth(pctT), y + 5, 0xFF8FA3AD, false);

            // barre : track creusée + remplissage arrondi coloré
            float bx = x + 10, by = y + 17, bw = w - 20, bh = 5;
            HarborShaders.rrect(ctx, bx, by, bw, bh, bh / 2f, 0x8C050B10);
            int col = harbor$color(bar.getColor());
            float fw = Math.max(bh, bw * pct);
            HarborShaders.rrect(ctx, bx, by, fw, bh, bh / 2f, col);

            // tête lumineuse : point blanc qui respire au bout du remplissage
            if (pct > 0.01f && pct < 0.999f) {
                float glow = 0.45f + 0.35f * (float) Math.sin(now / 260.0);
                int a = (int) (glow * 255) << 24;
                HarborShaders.rrect(ctx, bx + fw - bh - 1, by - 1, bh + 2, bh + 2,
                        (bh + 2) / 2f, a | 0xFFFFFF);
            }

            y += panelH + gap;
            if (y + panelH > ctx.getScaledWindowHeight() / 3) break;   // même esprit que vanilla
        }
        // le panneau WAILA se cale sous la dernière bossbar
        gg.echelon.harbor.client.WailaHud.bossBarBottom = y - gap;
    }

    /** teinte Harbor par couleur de bossbar. */
    @Unique
    private static int harbor$color(BossBar.Color c) {
        return switch (c) {
            case PINK -> 0xFFF07EB0;
            case BLUE -> 0xFF54C8E6;
            case RED -> 0xFFFF5A4E;
            case GREEN -> 0xFF5AE68C;
            case YELLOW -> 0xFFF2C14E;
            case PURPLE -> 0xFFB2A2E8;
            case WHITE -> 0xFFF2E9DA;
        };
    }
}
