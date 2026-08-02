package gg.echelon.harbor.client;

import gg.echelon.harbor.network.ClanEventPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

import java.util.List;

/**
 * HUD scoreboard des ÉVÉNEMENTS DE CLAN — panneau SDF en haut à droite
 * (PAS le scoreboard vanilla) : nom de l'événement, timer, barre de
 * progression, top 3 clans + contribution perso. Alimenté par
 * {@link ClanEventPayload} (sync serveur ~2 s).
 */
public final class ClanEventHud {

    public record State(int eventId, int phase, int secondsLeft, int totalSeconds,
                        int myScore, List<ClanEventPayload.Entry> top, long receivedMs) {}

    public static volatile State ACTIVE = null;

    private static final String[] KEYS = {
            "event.harbor.clan.hunt", "event.harbor.clan.duel", "event.harbor.clan.fishing",
            "event.harbor.clan.harvest", "event.harbor.clan.build", "event.harbor.clan.mine",
            "event.harbor.clan.treasure", "event.harbor.clan.cook", "event.harbor.clan.kraken",
            "event.harbor.clan.reef"};
    private static final int[] ACCENTS = {
            HarborUi.RED,      // chasse
            HarborUi.ORANGE,   // duel
            HarborUi.TEAL,     // pêche
            HarborUi.GREEN,    // moisson
            HarborUi.YELLOW,   // bâtisseurs
            HarborUi.GOLD,     // mineurs
            HarborUi.YELLOW,   // trésor
            HarborUi.LILAC,    // cuistot
            HarborUi.LILAC,    // kraken
            HarborUi.YELLOW};  // récif d'or

    private ClanEventHud() {}

    /** clé de traduction du nom d'un événement (réutilisée par l'écran de clan). */
    public static String key(int id) { return id >= 0 && id < KEYS.length ? KEYS[id] : ""; }

    public static void init() {
        // DÉSACTIVÉ avec `ClanEvents.init()` (Harbor.java) : le type de charge
        // utile y est déclaré. L'enregistrer sans lui empêche le client de
        // démarrer (« no payload type has been registered »). Les deux se
        // réactivent ensemble.
        // ClientPlayNetworking.registerGlobalReceiver(ClanEventPayload.ID, (payload, ctx) ->
        //         ctx.client().execute(() -> ACTIVE = new State(
        //                 payload.eventId(), payload.phase(), payload.secondsLeft(),
        //                 Math.max(1, payload.totalSeconds()), payload.myScore(),
        //                 payload.top(), System.currentTimeMillis())));
        ClientPerf.hud("clan-event-hud", (ctx, tick) -> render(ctx));
    }

    private static void render(DrawContext ctx) {
        if (!HudOptions.clanEvent.visible) return;
        State s = ACTIVE;
        if (s == null) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.options.hudHidden) return;
        long now = System.currentTimeMillis();

        // fin d'événement : le panneau reste 4 s (le temps de lire le podium)
        if (s.phase() == 2 && now - s.receivedMs() > 4000) { ACTIVE = null; return; }
        // plus de nouvelles du serveur (sync 2 s) depuis 7 s → on range
        if (now - s.receivedMs() > 7000) { ACTIVE = null; return; }

        // ── échelle réglable, ancrée en haut-droite (coin du panneau) ──
        int sw0 = ctx.getScaledWindowWidth();
        float scale = HudOptions.clanEvent.scale;
        ctx.getMatrices().push();
        ctx.getMatrices().translate(sw0, 0, 0);
        ctx.getMatrices().scale(scale, scale, 1f);
        ctx.getMatrices().translate(-sw0, 0, 0);

        int id = MathHelper.clamp(s.eventId(), 0, KEYS.length - 1);
        int accent = ACCENTS[id];
        float secs = s.phase() == 2 ? 0f
                : Math.max(0f, s.secondsLeft() - (now - s.receivedMs()) / 1000f);

        var tr = mc.textRenderer;
        Text name = Text.translatable(KEYS[id]).setStyle(HarborUi.FONT);
        String timerStr = s.phase() == 2 ? "✔" : String.format("%d:%02d", (int) secs / 60, (int) secs % 60);
        Text timer = HarborUi.t(timerStr);

        int rows = Math.max(1, s.top().size());
        int w = Math.max(150, tr.getWidth(name) + tr.getWidth(timer) + 40);
        int h = 40 + rows * 11 + 12;                       // titre+barre / top3 / contribution
        int x = ctx.getScaledWindowWidth() - w - 8, y = 8;

        // style HUD unifié : panneau noir translucide arrondi, aucun ornement
        HarborShaders.rrect(ctx, x, y, w, h, 6, 0x99000000 | HudOptions.clanEvent.rgb(0x000000));

        // titre + timer
        ctx.drawText(tr, name, x + 10, y + 9, 0xFFFFFFFF, false);
        ctx.drawText(tr, timer, x + w - 9 - tr.getWidth(timer), y + 9, 0xFFB9C6CE, false);

        // barre de progression (temps restant)
        float frac = MathHelper.clamp(secs / s.totalSeconds(), 0f, 1f);
        int bx = x + 10, bw = w - 20;
        HarborShaders.rrect(ctx, bx, y + 24, bw, 4, 2, 0x30FFFFFF);
        if (frac > 0f) HarborShaders.rrect(ctx, bx, y + 24, bw * frac, 4, 2, accent);

        // top 3 clans
        int ty = y + 34;
        if (s.top().isEmpty()) {
            ctx.drawText(tr, Text.translatable("hud.harbor.clanevent.empty").setStyle(HarborUi.FONT),
                    x + 10, ty, 0xFF8A97A0, false);
            ty += 11;
        } else {
            int[] medal = {0xFFF2B33D, 0xFFB9C6CE, 0xFFC77E1F};
            for (int i = 0; i < s.top().size(); i++) {
                var e = s.top().get(i);
                String label = (i + 1) + ". " + e.name();
                if (tr.getWidth(HarborUi.t(label)) > w - 46) {
                    while (label.length() > 4 && tr.getWidth(HarborUi.t(label + "…")) > w - 46) {
                        label = label.substring(0, label.length() - 1);
                    }
                    label += "…";
                }
                ctx.drawText(tr, HarborUi.t(label), x + 10, ty, medal[i], false);
                Text pts = HarborUi.t(String.valueOf(e.score()));
                ctx.drawText(tr, pts, x + w - 9 - tr.getWidth(pts), ty, 0xFFF2E9DA, false);
                ty += 11;
            }
        }

        // contribution perso
        ty += 2;
        Text mine = Text.translatable("hud.harbor.clanevent.you", s.myScore()).setStyle(HarborUi.FONT);
        ctx.drawText(tr, mine, x + 10, ty, (accent & 0x00FFFFFF) | 0xFF000000, false);

        ctx.getMatrices().pop();
    }
}
