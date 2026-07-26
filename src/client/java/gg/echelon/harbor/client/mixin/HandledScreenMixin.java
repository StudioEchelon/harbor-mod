package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.HarborTooltip;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.screen.slot.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tooltip d'item Harbor (icône, titre centré, stats symboles) partout dans les inventaires
 *  + BARRE DE RECHERCHE universelle : tape → les items qui matchent restent en
 *  lumière, les autres s'assombrissent. */
@Mixin(HandledScreen.class)
public class HandledScreenMixin {

    @Shadow protected Slot focusedSlot;
    @Shadow protected int x;
    @Shadow protected int y;
    @Shadow protected int backgroundWidth;

    @org.spongepowered.asm.mixin.Unique private String harbor$query = "";
    @org.spongepowered.asm.mixin.Unique private boolean harbor$searchFocused = false;

    @org.spongepowered.asm.mixin.Unique
    private int[] harbor$searchZone() {   // pilule au-dessus du panneau, à droite
        int w = 104, h = 15;
        return new int[]{x + backgroundWidth - w, y - h - 4, w, h};
    }

    /** true si l'écran ne doit porter ni recherche ni boutons de tri (créa + écrans custom Harbor). */
    @org.spongepowered.asm.mixin.Unique
    private boolean harbor$excluded() {
        return (Object) this instanceof net.minecraft.client.gui.screen.ingame.CreativeInventoryScreen
                || this.getClass().getName().startsWith("gg.echelon.harbor");
    }

    /** true si le handler ouvert contient des slots hors inventaire joueur (= un vrai conteneur). */
    @org.spongepowered.asm.mixin.Unique
    private boolean harbor$hasContainer() {
        var client = MinecraftClient.getInstance();
        if (client.player == null) return false;
        for (Slot slot : client.player.currentScreenHandler.slots)
            if (slot.inventory != client.player.getInventory()) return true;
        return false;
    }

    /** Zone du bouton de tri i (0 = conteneur, 1 = inventaire) : petites pilules rondes en haut à gauche. */
    @org.spongepowered.asm.mixin.Unique
    private int[] harbor$sortZone(int i) {
        int d = 15;
        boolean chest = harbor$hasContainer();
        // sans conteneur, seul le bouton inventaire existe, collé au coin
        int slot = chest ? i : 0;
        return new int[]{x + slot * (d + 4), y - d - 4, d, d};
    }

    @Inject(method = "render", at = @At("TAIL"))
    private void harbor$sortButtons(DrawContext ctx, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        if (harbor$excluded()) return;
        boolean chest = harbor$hasContainer();
        for (int i = chest ? 0 : 1; i < 2; i++) {
            int[] b = harbor$sortZone(i);
            boolean hover = mouseX >= b[0] && mouseX <= b[0] + b[2] && mouseY >= b[1] && mouseY <= b[1] + b[3];
            gg.echelon.harbor.client.HarborShaders.rrect(ctx, b[0], b[1], b[2], b[3], b[3] / 2f,
                    hover ? 0xF0152430 : 0xC80D161E, 0, 0, 0.07f);
            gg.echelon.harbor.client.HarborShaders.outline(ctx, b[0], b[1], b[2], b[3], b[3] / 2f,
                    1.1f, hover ? 0xB45AE68C : 0x2EFFFFFF);
            var tr = MinecraftClient.getInstance().textRenderer;
            String glyph = i == 0 ? "⇅" : "⇊";
            ctx.drawText(tr, gg.echelon.harbor.client.HarborUi.t(glyph),
                    b[0] + (b[2] - tr.getWidth(glyph)) / 2 + 1, b[1] + 4,
                    hover ? 0xFF5AE68C : 0xB4F2E9DA, false);
            if (hover) {
                ctx.drawTooltip(tr, net.minecraft.text.Text.literal(i == 0
                        ? "Trier le coffre  (Maj : tout déposer)"
                        : "Trier l'inventaire"), mouseX, mouseY);
            }
        }
    }

    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    private void harbor$sortClick(double mx, double my, int button,
                                  org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir) {
        if (harbor$excluded() || button != 0) return;
        MinecraftClient client = MinecraftClient.getInstance();
        boolean chest = harbor$hasContainer();
        for (int i = chest ? 0 : 1; i < 2; i++) {
            int[] b = harbor$sortZone(i);
            if (mx < b[0] || mx > b[0] + b[2] || my < b[1] || my > b[1] + b[3]) continue;
            byte target;
            if (i == 0) {
                // Maj+clic sur TRIER coffre = quick-stack (tout déposer)
                boolean shift = org.lwjgl.glfw.GLFW.glfwGetKey(client.getWindow().getHandle(),
                        org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT_SHIFT) == org.lwjgl.glfw.GLFW.GLFW_PRESS
                        || org.lwjgl.glfw.GLFW.glfwGetKey(client.getWindow().getHandle(),
                        org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT_SHIFT) == org.lwjgl.glfw.GLFW.GLFW_PRESS;
                target = shift ? gg.echelon.harbor.network.SortPayload.QUICK_STACK
                        : gg.echelon.harbor.network.SortPayload.CONTAINER;
            } else {
                target = gg.echelon.harbor.network.SortPayload.PLAYER;
            }
            if (client.player != null)
                client.player.playSound(net.minecraft.sound.SoundEvents.UI_BUTTON_CLICK.value(), 0.35f, 1.4f);
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
                    new gg.echelon.harbor.network.SortPayload(target));
            cir.setReturnValue(true);
            return;
        }
    }

    @Inject(method = "render", at = @At("TAIL"))
    private void harbor$search(DrawContext ctx, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        if (harbor$excluded()) return;   // créa (recherche native) + écrans custom Harbor
        MinecraftClient client = MinecraftClient.getInstance();
        var tr = client.textRenderer;
        int[] z = harbor$searchZone();
        // pilule de recherche
        gg.echelon.harbor.client.HarborShaders.rrect(ctx, z[0], z[1], z[2], z[3], z[3] / 2f,
                harbor$searchFocused ? 0xF0152430 : 0xC80D161E, 0, 0, 0.07f);
        gg.echelon.harbor.client.HarborShaders.outline(ctx, z[0], z[1], z[2], z[3], z[3] / 2f,
                1.1f, harbor$searchFocused ? 0xB47CDFFF : 0x2EFFFFFF);
        String shown = harbor$query.isEmpty() && !harbor$searchFocused ? "recherche…" : harbor$query;
        ctx.drawText(tr, gg.echelon.harbor.client.HarborUi.t("🔍 " + shown
                        + (harbor$searchFocused && (System.currentTimeMillis() / 500) % 2 == 0 ? "_" : "")),
                z[0] + 7, z[1] + 4,
                harbor$query.isEmpty() && !harbor$searchFocused ? 0x66F2E9DA : 0xFFF2E9DA, false);

        // highlight : assombrit les slots qui ne matchent pas
        if (!harbor$query.isEmpty() && client.player != null) {
            String q = harbor$query.toLowerCase();
            for (Slot slot : client.player.currentScreenHandler.slots) {
                if (!slot.isEnabled()) continue;
                boolean match = slot.hasStack()
                        && slot.getStack().getName().getString().toLowerCase().contains(q);
                int sx = x + slot.x, sy = y + slot.y;
                if (match) {
                    gg.echelon.harbor.client.HarborShaders.outline(ctx, sx - 1, sy - 1, 18, 18,
                            4, 1.4f, 0xE07CDFFF);
                } else {
                    ctx.fill(sx, sy, sx + 16, sy + 16, 0xA80A0F14);
                }
            }
        }
    }

    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    private void harbor$searchClick(double mx, double my, int button,
                                    org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir) {
        if (harbor$excluded()) return;
        int[] z = harbor$searchZone();
        boolean in = mx >= z[0] && mx <= z[0] + z[2] && my >= z[1] && my <= z[1] + z[3];
        if (in) {
            harbor$searchFocused = true;
            cir.setReturnValue(true);
        } else if (harbor$searchFocused) {
            harbor$searchFocused = false;
        }
    }

    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void harbor$searchKeys(int keyCode, int scanCode, int modifiers,
                                   org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir) {
        if (harbor$excluded() || !harbor$searchFocused) return;
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE
                || keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER) {
            harbor$searchFocused = false;
            if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) harbor$query = "";
            cir.setReturnValue(true);
            return;
        }
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_BACKSPACE) {
            if (!harbor$query.isEmpty()) harbor$query = harbor$query.substring(0, harbor$query.length() - 1);
            cir.setReturnValue(true);
            return;
        }
        // saisie via le nom de touche GLFW (gère AZERTY) — HandledScreen n'a
        // pas de charTyped à mixiner
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_SPACE && harbor$query.length() < 24) {
            harbor$query += " ";
        } else if (harbor$query.length() < 24) {
            String name = org.lwjgl.glfw.GLFW.glfwGetKeyName(keyCode, scanCode);
            if (name != null && name.length() == 1) harbor$query += name;
        }
        // avale tout le reste (dont E) tant que la recherche a le focus
        cir.setReturnValue(true);
    }

    @Inject(method = "drawMouseoverTooltip", at = @At("HEAD"), cancellable = true)
    private void harbor$tooltip(DrawContext context, int x, int y, CallbackInfo ci) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player != null && client.player.currentScreenHandler.getCursorStack().isEmpty()
                && focusedSlot != null && focusedSlot.hasStack()) {
            ci.cancel();
            HarborTooltip.render(context, x, y, focusedSlot.getStack());
        }
    }

    /** Codex : R = recette, U = usages de l'item survolé (façon NEI). */
    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void harbor$codex(int keyCode, int scanCode, int modifiers,
                              org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir) {
        if (keyCode != org.lwjgl.glfw.GLFW.GLFW_KEY_R && keyCode != org.lwjgl.glfw.GLFW.GLFW_KEY_U) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || focusedSlot == null || !focusedSlot.hasStack()) return;
        if (!client.player.currentScreenHandler.getCursorStack().isEmpty()) return;
        boolean inv = client.currentScreen instanceof net.minecraft.client.gui.screen.ingame.InventoryScreen;
        client.setScreen(new gg.echelon.harbor.client.CodexScreen(inv,
                focusedSlot.getStack(), keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_U));
        cir.setReturnValue(true);
    }
}
