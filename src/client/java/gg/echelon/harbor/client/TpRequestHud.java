package gg.echelon.harbor.client;

import gg.echelon.harbor.network.TpRequestPayload;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.glfw.GLFW;

/**
 * PANNEAU SDF de DEMANDE DE TP (chez le destinataire) — la pièce maîtresse
 * « moddée » : tête du demandeur, pseudo + rang, compte à rebours visuel et
 * raccourcis Accepter/Refuser. Aucune logique ici : on affiche l'état poussé
 * par le serveur ({@link TpRequestPayload}) et on renvoie /tpaccept ou /tpdeny.
 * Zéro allocation par frame (Text mis en cache à la réception).
 */
public final class TpRequestHud {

    private record State(String fromName, String badge, int rankColor, Text line,
                         int totalSeconds, byte kind, long receivedMs) {}

    private static volatile State ACTIVE = null;
    private static KeyBinding accept, deny;

    private TpRequestHud() {}

    public static void init() {
        accept = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.harbor.tp_accept", GLFW.GLFW_KEY_V, "key.category.harbor"));
        deny = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.harbor.tp_deny", GLFW.GLFW_KEY_B, "key.category.harbor"));

        ClientPlayNetworking.registerGlobalReceiver(TpRequestPayload.ID, (payload, ctx) ->
                ctx.client().execute(() -> {
                    if (payload.clear()) { ACTIVE = null; return; }
                    String badge = payload.rankIcon() + " " + payload.rankName();
                    Text line = Text.translatable(payload.kind() == 0
                            ? "hud.harbor.tpa.wantsjoin" : "hud.harbor.tpa.wantsyou",
                            payload.fromName()).setStyle(HarborUi.FONT);
                    ACTIVE = new State(payload.fromName(), badge, payload.rankColor() | 0xFF000000,
                            line, Math.max(1, payload.seconds()), payload.kind(), System.currentTimeMillis());
                }));

        ClientPerf.tick("tp-tick", client -> {
            State s = ACTIVE;
            // hors panneau : on VIDE la file de touches pour ne pas les déclencher plus tard
            if (s == null || client.player == null) {
                while (accept.wasPressed()) { }
                while (deny.wasPressed()) { }
                return;
            }
            if (accept.wasPressed()) {
                client.player.networkHandler.sendChatCommand("tpaccept " + s.fromName());
                ACTIVE = null;
            } else if (deny.wasPressed()) {
                client.player.networkHandler.sendChatCommand("tpdeny " + s.fromName());
                ACTIVE = null;
            }
        });

        ClientPerf.hud("tp-hud", (ctx, tick) -> render(ctx));
    }

    private static void render(DrawContext ctx) {
        if (!HudOptions.tpRequest.visible) return;
        State s = ACTIVE;
        if (s == null) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.options.hudHidden) return;

        float secs = s.totalSeconds() - (System.currentTimeMillis() - s.receivedMs()) / 1000f;
        if (secs <= 0f) { ACTIVE = null; return; }

        // ── échelle réglable, ancrée en bas-centre (coin du panneau) ──
        int sw0 = ctx.getScaledWindowWidth(), sh0 = ctx.getScaledWindowHeight();
        float scale = HudOptions.tpRequest.scale;
        ctx.getMatrices().push();
        ctx.getMatrices().translate(sw0 / 2f, sh0, 0);
        ctx.getMatrices().scale(scale, scale, 1f);
        ctx.getMatrices().translate(-sw0 / 2f, -sh0, 0);

        var tr = mc.textRenderer;
        Text hint = Text.translatable("hud.harbor.tpa.hint").setStyle(HarborUi.FONT);
        Text badge = Text.literal(s.badge()).setStyle(HarborUi.FONT);

        int w = Math.max(210, Math.max(tr.getWidth(s.line()), tr.getWidth(hint)) + 60);
        int h = 60;
        int x = (ctx.getScaledWindowWidth() - w) / 2;
        int y = ctx.getScaledWindowHeight() - h - 74;   // au-dessus de la hotbar, sans la masquer

        final int NAVY = 0x0D181E, GREEN = 0x5AE68C;
        HarborShaders.shadow(ctx, x + 2, y + 4, w, h, 12, 6f, 0x66000000);
        HarborShaders.rrect(ctx, x, y, w, h, 12, 0xE6000000 | NAVY);
        HarborShaders.outline(ctx, x, y, w, h, 12, 1.2f, (GREEN & 0x00FFFFFF) | 0x66000000);

        // tête du demandeur (visage + calque chapeau) — sinon pastille
        PlayerListEntry entry = mc.getNetworkHandler() != null
                ? mc.getNetworkHandler().getPlayerListEntry(s.fromName()) : null;
        int hx = x + 10, hy = y + 10;
        HarborShaders.rrect(ctx, hx - 2, hy - 2, 24, 24, 4, 0xFF000000 | NAVY);
        if (entry != null) {
            Identifier skin = entry.getSkinTextures().texture();
            ctx.drawTexture(skin, hx, hy, 20, 20, 8f, 8f, 8, 8, 64, 64);
            ctx.drawTexture(skin, hx, hy, 20, 20, 40f, 8f, 8, 8, 64, 64);
        } else {
            ctx.drawText(tr, HarborUi.t("☺"), hx + 6, hy + 6, 0xFF000000 | GREEN, false);
        }

        int tx = hx + 30;
        ctx.drawText(tr, Text.literal(s.fromName()).setStyle(HarborUi.FONT), tx, y + 9, 0xFFF2E9DA, false);
        ctx.drawText(tr, badge, tx, y + 20, s.rankColor(), false);
        ctx.drawText(tr, s.line(), x + 10, y + 34, 0xFFB9C6CE, false);

        // compte à rebours + raccourcis
        float frac = MathHelper.clamp(secs / s.totalSeconds(), 0f, 1f);
        int bx = x + 10, bw = w - 20;
        HarborShaders.rrect(ctx, bx, y + h - 12, bw, 3, 1.5f, 0x30FFFFFF);
        HarborShaders.rrect(ctx, bx, y + h - 12, bw * frac, 3, 1.5f, 0xFF000000 | GREEN);
        ctx.drawText(tr, hint, x + w - 10 - tr.getWidth(hint), y + 20, 0xFF8FD8FF, false);
        ctx.drawText(tr, HarborUi.t((int) Math.ceil(secs) + "s"), x + w - 10 - tr.getWidth(HarborUi.t((int) Math.ceil(secs) + "s")),
                y + 9, 0xFFB9C6CE, false);

        ctx.getMatrices().pop();
    }
}
