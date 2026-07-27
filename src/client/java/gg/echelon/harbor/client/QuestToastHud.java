package gg.echelon.harbor.client;

import gg.echelon.harbor.network.QuestToastPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * TOAST « OBJECTIF ACCOMPLI » — carte compacte, matériau chanfreiné (même
 * famille que {@link AchievementToastHud}), coin haut-GAUCHE (pour ne jamais
 * se superposer aux toasts de succès, coin haut-droit), item représentatif
 * de la récompense (clé de caisse si {@code keys>0}, sinon émeraude). Fondu
 * + glissement d'entrée depuis le bord, pile de 3 max.
 */
public final class QuestToastHud {

    private static final int W = 200, H = 44, MS = 4200;

    private static final class Toast {
        final Text name;
        final ItemStack icon;
        final long spawnMs;
        Toast(Text name, ItemStack icon) { this.name = name; this.icon = icon; this.spawnMs = System.currentTimeMillis(); }
    }

    private static final Deque<Toast> TOASTS = new ArrayDeque<>();

    private QuestToastHud() {}

    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(QuestToastPayload.ID, (payload, ctx) ->
                ctx.client().execute(() -> {
                    ItemStack icon = new ItemStack(payload.keys() > 0
                            ? gg.echelon.harbor.HarborBlocks.CRATE_KEY : Items.EMERALD);
                    Text name = net.minecraft.text.Text.literal(payload.name()).setStyle(HarborUi.BOLD);
                    synchronized (TOASTS) {
                        TOASTS.addLast(new Toast(name, icon));
                        while (TOASTS.size() > 3) TOASTS.removeFirst();
                    }
                }));
        ClientPerf.hud("quest-toast", (ctx, tick) -> render(ctx));
    }

    /** aperçu pour l'éditeur de HUD : un toast factice, retourne sa boîte écran. */
    public static float[] renderPreview(DrawContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();
        HudAnchors.push(ctx, HudOptions.quest);
        float[] box = drawToast(ctx, mc.textRenderer, new ItemStack(Items.EMERALD),
                Text.translatable("harbor.ui.hudedit.sample.quest").setStyle(HarborUi.BOLD),
                0, 1f, 1f, 1f);
        HudAnchors.pop(ctx);
        return HudAnchors.mapBox(HudOptions.quest, sw, sh, box[0], box[1], box[2], box[3]);
    }

    /** une carte d'objectif (repère par défaut) ; retourne sa boîte {x,y,w,h}. */
    private static float[] drawToast(DrawContext ctx, net.minecraft.client.font.TextRenderer tr,
                                     ItemStack icon, Text name, int i, float a, float in, float out) {
        int x = 8 + (int) ((1f - in) * 60) - (int) ((1f - out) * 40);
        int y = 8 + i * (H + 6);

        // ombre + chanfrein (même famille que HarborLayout.button, DA « timbre »),
        // teal au lieu de doré pour ne pas se confondre avec un succès
        HarborShaders.shadow(ctx, x + 1, y + 3, W - 2, H - 2, 8, 5f, mulA(0xB0000000, a));
        HarborShaders.key(ctx, x, y, W - 2, H - 2, 8f,
                mulA(0xFF000000 | HudOptions.quest.rgb(0x10181D), a), true);
        HarborShaders.outline(ctx, x, y, W - 2, H - 2, 8, 1.4f, mulA(0xFF5AE68C, a));

        ctx.drawItem(icon, x + 10, y + (H - 2 - 16) / 2);

        ctx.drawText(tr, HarborUi.t("📜 OBJECTIF ACCOMPLI"),
                x + 34, y + 9, mulA(0xFF5AE68C, a), false);
        ctx.drawText(tr, name, x + 34, y + 21, mulA(0xFFF2E9DA, a), false);
        return new float[]{x, y, W - 2, H - 2};
    }

    private static void render(DrawContext ctx) {
        if (!HudOptions.quest.visible) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.options.hudHidden) return;
        var tr = mc.textRenderer;
        long now = System.currentTimeMillis();

        // ── ancre + offset + échelle réglables (éditeur de HUD) ──
        HudAnchors.push(ctx, HudOptions.quest);

        synchronized (TOASTS) {
            TOASTS.removeIf(t -> now - t.spawnMs > MS);
            if (!TOASTS.isEmpty()) {
                int i = 0;
                for (Toast t : TOASTS) {
                    long age = now - t.spawnMs;
                    float in = age < 220 ? age / 220f : 1f;
                    in = 1 - (1 - in) * (1 - in);
                    float out = age > MS - 260 ? (MS - age) / 260f : 1f;
                    float a = MathHelper.clamp(Math.min(in, out), 0f, 1f);
                    if (a <= 0f) { i++; continue; }
                    drawToast(ctx, tr, t.icon, t.name, i, a, in, out);
                    i++;
                }
            }
        }

        HudAnchors.pop(ctx);
    }

    private static int mulA(int argb, float f) {
        int alpha = (int) (((argb >>> 24) & 0xFF) * MathHelper.clamp(f, 0f, 1f));
        return (alpha << 24) | (argb & 0x00FFFFFF);
    }
}
