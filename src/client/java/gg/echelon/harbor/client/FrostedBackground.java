package gg.echelon.harbor.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.client.util.ScreenshotRecorder;
import net.minecraft.util.Identifier;

/**
 * VERRE DÉPOLI : capture la frame du monde à l'ouverture du menu, la réduit
 * (÷8 avec moyennage) puis la ré-étire en bilinéaire = flou doux GPU-gratuit.
 * L'UI dessinée par-dessus reste parfaitement nette (contrairement au blur
 * vanilla qui post-processe la frame entière).
 */
public final class FrostedBackground {

    private static final Identifier TEX = Identifier.of("harbor", "frosted_bg");
    private static NativeImageBackedTexture texture;
    private static int texW = 1, texH = 1;

    private FrostedBackground() {}

    /** à appeler dans init() du screen : fige et floute le monde derrière. */
    public static void capture() {
        MinecraftClient client = MinecraftClient.getInstance();
        try (NativeImage full = ScreenshotRecorder.takeScreenshot(client.getFramebuffer())) {
            int w = Math.max(1, full.getWidth() / 8), h = Math.max(1, full.getHeight() / 8);
            NativeImage small = new NativeImage(NativeImage.Format.RGBA, w, h, false);
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    // moyenne de 4 échantillons du bloc 8x8 → mini box-blur
                    int r = 0, g = 0, b = 0;
                    for (int s = 0; s < 4; s++) {
                        int sx = Math.min(full.getWidth() - 1, x * 8 + 2 + (s % 2) * 4);
                        int sy = Math.min(full.getHeight() - 1, y * 8 + 2 + (s / 2) * 4);
                        int c = full.getColor(sx, sy);   // ABGR en 1.21.1
                        r += c & 0xFF;
                        g += (c >> 8) & 0xFF;
                        b += (c >> 16) & 0xFF;
                    }
                    small.setColor(x, y, 0xFF000000 | ((b / 4) << 16) | ((g / 4) << 8) | (r / 4));
                }
            }
            if (texture != null) texture.close();
            texture = new NativeImageBackedTexture(small);
            texture.setFilter(true, false);   // bilinéaire : l'étirement devient le flou
            client.getTextureManager().registerTexture(TEX, texture);
            texW = w;
            texH = h;
        } catch (Exception ignored) {
            texture = null;
        }
    }

    /** fond du screen : le monde figé flouté (+ léger voile givré clair). */
    public static void draw(DrawContext ctx, int width, int height) {
        if (texture == null) {
            ctx.fill(0, 0, width, height, 0xFF10192E);
            return;
        }
        ctx.drawTexture(TEX, 0, 0, width, height, 0, 0, texW, texH, texW, texH);
        ctx.fill(0, 0, width, height, 0x14FFFFFF);   // givre
    }
}
