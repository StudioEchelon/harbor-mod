package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.HarborShaders;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.util.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * CONTENEURS VANILLA → PANNEAU HARBOR : coffre, four, table de craft, table
 * d'enchantement, tonneau, distributeur… La planche de bois pixelisée est
 * remplacée par le panneau navy SDF du mod, avec un plateau arrondi derrière
 * chaque rangée de slots. Les positions des slots ne bougent PAS : elles
 * viennent du handler, on ne fait que repeindre dessous.
 *
 * Ne s'applique qu'au blit de FOND (u = v = 0, grande surface) : les petits
 * blits décoratifs — flamme du four, flèche de progression, bulles de
 * l'alambic — gardent leur texture et restent lisibles.
 *
 * Perf : les rangées de slots sont regroupées en « plateaux » contigus et mises
 * en cache par handler → une poignée de draws par frame, même pour un grand
 * coffre (au lieu d'un rrect par slot).
 */
@Mixin(DrawContext.class)
public abstract class ContainerBackgroundMixin {

    @Unique private static ScreenHandler harbor$cachedHandler;
    @Unique private static int harbor$cachedCount = -1;
    /** triplets (x, y, largeur) relatifs au coin du panneau. */
    @Unique private static int[] harbor$trays = new int[0];

    @Unique
    private static void harbor$buildTrays(ScreenHandler handler) {
        var slots = handler.slots;
        int n = slots.size();
        int[] out = new int[n * 3];
        int k = 0;
        for (int i = 0; i < n; i++) {
            Slot s = slots.get(i);
            if (!s.isEnabled()) continue;
            boolean hasLeft = false;
            for (int j = 0; j < n; j++) {
                Slot o = slots.get(j);
                if (o.isEnabled() && o.y == s.y && o.x == s.x - 18) { hasLeft = true; break; }
            }
            if (hasLeft) continue;                 // pas un début de rangée
            int width = 18, nx = s.x + 18;
            boolean grew = true;
            while (grew) {
                grew = false;
                for (int j = 0; j < n; j++) {
                    Slot o = slots.get(j);
                    if (o.isEnabled() && o.y == s.y && o.x == nx) {
                        width += 18; nx += 18; grew = true; break;
                    }
                }
            }
            out[k++] = s.x - 1;
            out[k++] = s.y - 1;
            out[k++] = width;
        }
        harbor$trays = java.util.Arrays.copyOf(out, k);
        harbor$cachedHandler = handler;
        harbor$cachedCount = n;
    }

    @Inject(method = "drawTexture(Lnet/minecraft/util/Identifier;IIIIII)V",
            at = @At("HEAD"), cancellable = true)
    private void harbor$containerPanel(Identifier texture, int x, int y, int u, int v,
                                       int w, int h, CallbackInfo ci) {
        if (u != 0 || v != 0 || w < 100 || h < 80) return;
        if (!texture.getPath().startsWith("textures/gui/container/")) return;

        MinecraftClient mc = MinecraftClient.getInstance();
        var screen = mc.currentScreen;
        // les écrans du mod peignent déjà leur propre fond
        if (screen == null || screen.getClass().getName().startsWith("gg.echelon.harbor")) return;
        ci.cancel();

        DrawContext ctx = (DrawContext) (Object) this;
        HarborShaders.rrect(ctx, x - 4, y - 1, w + 8, h + 8, 12, 0x66040709, 5f, 0);   // ombre
        HarborShaders.rrect(ctx, x - 4, y - 4, w + 8, h + 8, 12, 0xF20D181E, 0, 0, 0.06f);
        HarborShaders.outline(ctx, x - 4, y - 4, w + 8, h + 8, 12, 1.2f, 0x3D5AE68C);
        HarborShaders.rrect(ctx, x + 4, y - 2, w - 8, 2f, 1f, 0x1AFFFFFF);             // reflet

        if (mc.player == null) return;
        ScreenHandler handler = mc.player.currentScreenHandler;
        if (handler != harbor$cachedHandler || handler.slots.size() != harbor$cachedCount) {
            harbor$buildTrays(handler);
        }
        for (int i = 0; i + 2 < harbor$trays.length; i += 3) {
            float tx = x + harbor$trays[i], ty = y + harbor$trays[i + 1];
            float tw = harbor$trays[i + 2];
            HarborShaders.rrect(ctx, tx, ty, tw, 18, 5, 0x66050B10);
            HarborShaders.outline(ctx, tx, ty, tw, 18, 5, 1f, 0x12FFFFFF);
        }
    }
}
