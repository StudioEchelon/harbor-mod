package gg.echelon.harbor.client;

import gg.echelon.harbor.client.fx.OverheadFx;
import gg.echelon.harbor.network.EmotePayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

/**
 * ROUE D'EMOTES façon Clash Royale : 8 emotes en cercle, survol = zoom + nom,
 * clic = envoyé aux joueurs proches. Touche G.
 */
public class EmoteWheelScreen extends Screen {

    private static final String[] NAME_KEYS = {"harbor.ui.emotes.lol", "harbor.ui.emotes.rage", "harbor.ui.emotes.sob", "harbor.ui.emotes.heart", "harbor.ui.emotes.skull", "harbor.ui.emotes.gg", "harbor.ui.emotes.zzz", "harbor.ui.emotes.ahoy"};
    private static final int RADIUS = 74;

    // ── tokens (plus d'hex libres) ─────────────────────────────────────────
    /** voile nuit plein écran. */
    private static final int VEIL = 0x88000A08;
    /** jeton d'emote : survolé / au repos. */
    private static final int TOKEN_HOT = 0xE6102418, TOKEN = 0xB80A140E;
    private static final int TOKEN_SHADE = 0x8804070C;
    /** anneau de sélection (accent vert du kit) à 3 intensités. */
    private static final int RING_HOT = HarborLayout.GREEN;
    private static final int RING_GLOW = (HarborLayout.GREEN & 0xFFFFFF) | 0x55000000;
    private static final int RING_IDLE = (HarborLayout.GREEN & 0xFFFFFF) | 0x44000000;

    private long openedAt;

    public EmoteWheelScreen() { super(Text.literal("Emotes")); }

    @Override
    protected void init() { openedAt = Util.getMeasuringTimeMs(); }

    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : fond peint en tête de render(), sinon super.render() le repeindrait par-dessus l'UI
    }

    private int hovered(int mx, int my) {
        int cx = width / 2, cy = height / 2;
        double dx = mx - cx, dy = my - cy;
        if (Math.hypot(dx, dy) < 26) return -1;   // zone morte au centre
        double ang = Math.toDegrees(Math.atan2(dy, dx)) + 90 + 22.5;   // slot 0 en haut
        return ((int) Math.floor(((ang % 360) + 360) % 360 / 45)) % 8;
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        // voile plein écran grainé (forme SDF, plus de ctx.fill dur)
        HarborShaders.rrect(ctx, -8, -8, width + 16, height + 16, 0, VEIL, 0, 0, 0.06f);
        int cx = width / 2, cy = height / 2;
        float open = MathHelper.clamp((Util.getMeasuringTimeMs() - openedAt) / 160f, 0f, 1f);
        float ease = 1 - (1 - open) * (1 - open);
        int hov = hovered(mouseX, mouseY);

        for (int i = 0; i < 8; i++) {
            double a = Math.toRadians(i * 45 - 90);
            int r = (int) (RADIUS * ease);
            int ix = cx + (int) (Math.cos(a) * r), iy = cy + (int) (Math.sin(a) * r);
            boolean h = i == hov;
            int size = h ? 44 : 32;
            // MÉDAILLON 100 % SDF : ombre douce + jeton arrondi + anneau de
            // sélection (avant : 3 fill() de 1 px qui faisaient des traits durs)
            float mx0 = ix - size / 2f - 3f, my0 = iy - size / 2f - 3f, ms = size + 6f;
            float mr = ms * 0.30f;
            HarborShaders.shadow(ctx, mx0, my0 + 2f, ms, ms, mr, h ? 9f : 6f, TOKEN_SHADE);
            HarborShaders.rrect(ctx, mx0, my0, ms, ms, mr,
                    h ? TOKEN_HOT : TOKEN, 0, 0, 0.08f);
            if (h) {
                HarborShaders.embossTop(ctx, mx0, my0, ms, ms, mr);
                HarborShaders.outline(ctx, mx0, my0, ms, ms, mr, 1.6f, RING_HOT);
                HarborShaders.outline(ctx, mx0 - 2f, my0 - 2f, ms + 4f, ms + 4f, mr + 2f, 1f, RING_GLOW);
            } else {
                HarborShaders.outline(ctx, mx0, my0, ms, ms, mr, 1f, RING_IDLE);
            }
            ctx.drawTexture(OverheadFx.EMOTES_TEX, ix - size / 2, iy - size / 2, size, size,
                    (i % 4) * 64, (i / 4) * 64, 64, 64, 256, 128);
        }

        // centre : nom de l'emote survolée
        String label = hov >= 0 ? net.minecraft.client.resource.language.I18n.translate(NAME_KEYS[hov]) : "EMOTES";
        // libellés en fonte SMOOTH + tokens lisibles sur fond nuit
        var t = HarborUi.t(label);
        ctx.drawText(textRenderer, t, cx - textRenderer.getWidth(t) / 2, cy - 4,
                hov >= 0 ? HarborLayout.GOLD : HarborLayout.PALE, true);
        var hint = HarborUi.t(HarborUi.tr("harbor.ui.emotes.hint"));
        ctx.drawText(textRenderer, hint, cx - textRenderer.getWidth(hint) / 2, height - 24,
                HarborLayout.SUBTLE, false);
        super.render(ctx, mouseX, mouseY, delta);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        int hov = hovered((int) mx, (int) my);
        if (hov >= 0) {
            ClientPlayNetworking.send(new EmotePayload((byte) hov));
            if (client != null && client.player != null) {
                client.player.playSound(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.5f, 1.5f);
            }
            close();
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_G) { close(); return true; }
        // 1-8 = envoi direct
        if (keyCode >= org.lwjgl.glfw.GLFW.GLFW_KEY_1 && keyCode <= org.lwjgl.glfw.GLFW.GLFW_KEY_8) {
            ClientPlayNetworking.send(new EmotePayload((byte) (keyCode - org.lwjgl.glfw.GLFW.GLFW_KEY_1)));
            close();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override public boolean shouldPause() { return false; }
}
