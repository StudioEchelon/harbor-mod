package gg.echelon.harbor.client;

import gg.echelon.harbor.network.WorldEventPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

/**
 * Bannière HUD des ÉVÉNEMENTS DE MONDE (Phase 4) : « à l'horizon », un Fort
 * Hanté / Navire Fantôme / Kraken se déchaîne quelque part sur la mer partagée.
 * Affiche le nom, un CAP (flèche vers le site, calculée depuis la position du
 * joueur), la DISTANCE et le temps restant. Alimentée par
 * {@link WorldEventPayload}. Posée SOUS la bannière des événements-océan
 * ambiants ({@link OceanEventHud}, y=8) pour ne pas se chevaucher.
 *
 * <p>Style calqué sur {@link OceanEventHud} : fond sombre translucide arrondi
 * ({@link HarborShaders}), typo {@link HarborUi#FONT}. Zéro état persistant :
 * le serveur pousse l'état, on l'interpole doucement.</p>
 */
public final class WorldEventHud {

    /** dernier état reçu (null = aucun événement de monde). */
    public record State(int state, int type, double x, double z, int secondsLeft, long receivedMs) {}

    public static volatile State ACTIVE = null;

    private static final String[] KEYS = {
            "worldevent.harbor.fort",
            "worldevent.harbor.ghost",
            "worldevent.harbor.kraken",
    };
    private static final int[] ACCENTS = {
            HarborUi.ORANGE,   // Fort Hanté
            HarborUi.LILAC,    // Navire Fantôme
            HarborUi.RED,      // Kraken
    };
    /** flèches de cap : 8 secteurs (N, NE, E, SE, S, SO, O, NO). */
    private static final String[] ARROWS = {"↑", "↗", "→", "↘", "↓", "↙", "←", "↖"};
    /** jade profond — coque du HUD, DA timbre (couleur propre à cet écran). */
    private static final int TEAL_DEEP = 0xFF123D30;

    private WorldEventHud() {}

    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(WorldEventPayload.ID, (payload, ctx) ->
                ctx.client().execute(() -> ACTIVE = new State(
                        payload.state(), payload.type(), payload.x(), payload.z(),
                        payload.secondsLeft(), System.currentTimeMillis())));
        ClientPerf.hud("world-event-hud", (ctx, tick) -> render(ctx));
    }

    private static void render(DrawContext ctx) {
        if (!HudOptions.worldEvent.visible) return;
        State s = ACTIVE;
        if (s == null) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.options.hudHidden) return;
        long now = System.currentTimeMillis();

        // terminé : on garde la bannière 3 s puis on range
        if (s.state() == 2 && now - s.receivedMs() > 3000) { ACTIVE = null; return; }
        // filet de sécurité : plus de nouvelles depuis 8 s → on range
        if (now - s.receivedMs() > 8000) { ACTIVE = null; return; }

        // ── échelle réglable, ancrée en haut-centre (coin du bandeau) ──
        int sw0 = ctx.getScaledWindowWidth();
        float scale = HudOptions.worldEvent.scale;
        ctx.getMatrices().push();
        ctx.getMatrices().translate(sw0 / 2f, 0, 0);
        ctx.getMatrices().scale(scale, scale, 1f);
        ctx.getMatrices().translate(-sw0 / 2f, 0, 0);

        int id = MathHelper.clamp(s.type(), 0, KEYS.length - 1);
        int accent = ACCENTS[id];

        // cap + distance vers le site (repère client, aucune donnée serveur en plus)
        double dx = s.x() - mc.player.getX();
        double dz = s.z() - mc.player.getZ();
        double dist = Math.sqrt(dx * dx + dz * dz);
        String dirStr;
        if (s.state() == 2) {
            dirStr = "✔";
        } else {
            // cap absolu (0 = +Z sud) puis relatif au regard du joueur
            float toYaw = (float) (MathHelper.atan2(-dx, dz) * (180.0 / Math.PI));
            float rel = MathHelper.wrapDegrees(toYaw - mc.player.getYaw());
            int sector = Math.floorMod(Math.round(rel / 45f), 8);
            dirStr = ARROWS[sector] + " " + (int) dist + "m";
        }

        float secs = s.state() == 2 ? 0f
                : Math.max(0f, s.secondsLeft() - (now - s.receivedMs()) / 1000f);

        var tr = mc.textRenderer;
        Text name = Text.translatable(KEYS[id]).setStyle(HarborUi.FONT);
        String timerStr = s.state() == 2 ? "✔" : String.format("%d:%02d", (int) secs / 60, (int) secs % 60);
        Text info = HarborUi.t(dirStr + "   " + timerStr);
        int nameW = tr.getWidth(name), infoW = tr.getWidth(info);

        int w = Math.max(190, nameW + infoW + 52);
        int h = 30;
        int x = (ctx.getScaledWindowWidth() - w) / 2;
        int y = 44;   // SOUS la bannière des événements-océan (y=8, h=30)

        // DA timbre : coque en material TOON (pas STAMP — c'est un badge, pas un
        // panneau ; « deux materials, jamais mélangés sur un même élément »).
        HarborShaders.shadow(ctx, x + 1, y + 3, w, h, 10, 7f, 0x5A000000);
        HarborShaders.toon(ctx, x, y, w, h, 10, TEAL_DEEP, true);

        // pastille accent : pulse pendant l'apparition (state 0) pour attirer l'œil
        int dot = accent;
        if (s.state() == 0) {
            float pulse = 0.55f + 0.45f * (float) Math.sin(now * 0.012);
            dot = (accent & 0x00FFFFFF) | ((int) (pulse * 255) << 24);
        }
        HarborShaders.rrect(ctx, x + 10, y + 7, 4, h - 14, 2, dot);

        ctx.drawText(tr, name, x + 21, y + 6, 0xFFF2E9DA, false);
        ctx.drawText(tr, info, x + w - 11 - infoW, y + 6, 0xFFB9C6CE, false);

        // barre de progression (temps restant)
        int total = Math.max(1, s.state() == 0 ? s.secondsLeft() : s.secondsLeft() + (int) ((now - s.receivedMs()) / 1000));
        float frac = MathHelper.clamp(secs / total, 0f, 1f);
        int bx = x + 21, bw = w - 32;
        HarborShaders.rrect(ctx, bx, y + h - 9, bw, 4, 2, 0x30FFFFFF);
        if (frac > 0f) HarborShaders.rrect(ctx, bx, y + h - 9, bw * frac, 4, 2, dot);

        ctx.getMatrices().pop();
    }
}
