package gg.echelon.harbor.client;

import gg.echelon.harbor.game.Reputation;
import gg.echelon.harbor.game.Research;
import gg.echelon.harbor.game.SeaRegions;
import gg.echelon.harbor.game.Voyages;
import gg.echelon.harbor.network.ScoreboardPayload;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.glfw.GLFW;

/**
 * SCOREBOARD HUD custom (PAS le scoreboard vanilla latéral) — panneau SDF
 * permanent en haut à droite : titre « Harbor » + lignes label/valeur alignées
 * (CoinZ, Recherche, Voyage, Réputation, Zone, En ligne).
 *
 * <p>Style calqué sur {@link ClanEventHud}/{@link WorldEventHud} : fond sombre
 * translucide arrondi ({@link HarborShaders}), typo lisse {@link HarborUi#FONT},
 * couleurs via la palette du kit. Entièrement alimenté par
 * {@link ScoreboardPayload} (poussé 1×/s sur changement) : le client ne calcule
 * rien, il rend. Se glisse sous la bannière d'événement de clan quand elle est
 * active pour ne pas la chevaucher.</p>
 *
 * <p>Touche de bascule : <b>N</b> (visible par défaut).</p>
 */
public final class ScoreboardHud {

    private static volatile ScoreboardPayload STATE = null;
    private static boolean visible = true;   // affiché par défaut

    private ScoreboardHud() {}

    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(ScoreboardPayload.ID, (payload, ctx) ->
                ctx.client().execute(() -> STATE = payload));

        var toggle = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.harbor.scoreboard", GLFW.GLFW_KEY_N, "key.category.harbor"));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (toggle.wasPressed()) visible = !visible;
        });

        HudRenderCallback.EVENT.register((ctx, tick) -> render(ctx));
    }

    private static void render(DrawContext ctx) {
        if (!visible) return;
        ScoreboardPayload s = STATE;
        if (s == null) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null || mc.options.hudHidden || mc.currentScreen != null) return;

        var tr = mc.textRenderer;

        // ── lignes label / valeur (données réelles, jamais de placeholder) ──
        String[] labels = new String[6];
        Text[] values = new Text[6];
        int[] accents = new int[6];
        int n = 0;

        labels[n] = HarborUi.tr("harbor.hud.board.coinz");
        values[n] = HarborUi.t(formatCoinz(s.coinz()));
        accents[n++] = HarborUi.YELLOW;

        String research = String.valueOf(s.pr());
        if (s.branch() >= 0 && s.branch() < Research.BRANCH_META.length) {
            research += "  " + Text.translatable(
                    "harbor.research.branch." + Research.BRANCH_META[s.branch()].id()).getString();
        }
        labels[n] = HarborUi.tr("harbor.hud.board.research");
        values[n] = HarborUi.t(research);
        accents[n++] = HarborUi.TEAL;

        if (s.voyType() >= 0 && s.voyType() < Voyages.Type.values().length) {
            String vt = Text.translatable("harbor.voyage.type."
                    + Voyages.Type.values()[s.voyType()].name().toLowerCase()).getString();
            String prog = s.voyTarget() > 1 ? "  " + s.voyProg() + "/" + s.voyTarget() : "";
            labels[n] = HarborUi.tr("harbor.hud.board.voyage");
            values[n] = HarborUi.t(vt + prog);
            accents[n++] = HarborUi.ORANGE;
        }

        if (s.repFaction() >= 0 && s.repFaction() < Reputation.Faction.values().length) {
            Reputation.Faction f = Reputation.Faction.values()[s.repFaction()];
            Text rep = Text.translatable(Reputation.nameKey(f)).setStyle(HarborUi.FONT)
                    .copy().append(HarborUi.t("  "))
                    .append(Text.translatable(Reputation.tierKey(s.repTier())).setStyle(HarborUi.FONT));
            labels[n] = HarborUi.tr("harbor.hud.board.reputation");
            values[n] = rep;
            accents[n++] = HarborUi.LILAC;
        }

        int region = MathHelper.clamp(s.region(), 0, SeaRegions.COUNT - 1);
        labels[n] = HarborUi.tr("harbor.hud.board.zone");
        values[n] = Text.translatable(SeaRegions.nameKey(region)).setStyle(HarborUi.FONT);
        accents[n++] = (SeaRegions.COLORS[region] & 0x00FFFFFF) | 0xFF000000;

        labels[n] = HarborUi.tr("harbor.hud.board.online");
        values[n] = HarborUi.t(String.valueOf(s.online()));
        accents[n++] = HarborUi.CYAN;

        // ── mise en page ──
        Text title = HarborUi.t("⚓ Harbor");
        int labelW = tr.getWidth(title);
        int valX = 0;
        for (int i = 0; i < n; i++) labelW = Math.max(labelW, tr.getWidth(HarborUi.t(labels[i])));
        for (int i = 0; i < n; i++) valX = Math.max(valX, tr.getWidth(values[i]));

        int padX = 12, gap = 14, rowH = 11;
        int contentW = labelW + gap + valX;
        int w = Math.max(160, contentW + padX * 2);
        int headerH = 20;
        int h = headerH + n * rowH + 8;

        int x = ctx.getScaledWindowWidth() - w - 8;
        int y = 8;
        // ne pas chevaucher la bannière d'événement de clan (même coin, haut-droite)
        var clan = ClanEventHud.ACTIVE;
        if (clan != null) {
            int rows = Math.max(1, clan.top().size());
            y += (40 + rows * 11 + 12) + 6;
        }

        // panneau sombre translucide arrondi + liseré teal (cohérence DA)
        HarborShaders.shadow(ctx, x + 1, y + 2, w, h, 10, 6f, 0x5017242A);
        HarborShaders.rrect(ctx, x, y, w, h, 10, 0xD80F1A24);
        HarborShaders.outline(ctx, x, y, w, h, 10, 1.1f, (HarborUi.TEAL & 0x00FFFFFF) | 0x46000000);

        // en-tête « Harbor » + filet
        ctx.drawText(tr, title, x + padX, y + 6, 0xFFF2E9DA, false);
        HarborShaders.rrect(ctx, x + padX, y + 16, w - padX * 2, 1f, 0.5f, 0x33FFFFFF);

        // lignes : pastille accent + label (encre claire) + valeur (à droite, chiffres tabulaires)
        int rowY = y + headerH;
        int lx = x + padX, rx = x + w - padX;
        for (int i = 0; i < n; i++) {
            HarborShaders.rrect(ctx, lx, rowY + 1, 3, rowH - 3, 1.5f, accents[i]);
            ctx.drawText(tr, HarborUi.t(labels[i]), lx + 7, rowY, 0xFF9FB0BA, false);
            ctx.drawText(tr, values[i], rx - tr.getWidth(values[i]), rowY, 0xFFF2E9DA, false);
            rowY += rowH;
        }
    }

    /** solde CoinZ : symbole + nombre groupé par milliers (rendu client pur). */
    private static String formatCoinz(long n) {
        StringBuilder sb = new StringBuilder(Long.toString(Math.abs(n)));
        for (int i = sb.length() - 3; i > 0; i -= 3) sb.insert(i, ' ');
        return "⛃ " + (n < 0 ? "-" : "") + sb;
    }
}
