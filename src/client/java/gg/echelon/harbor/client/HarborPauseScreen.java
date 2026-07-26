package gg.echelon.harbor.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.option.OptionsScreen;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * MENU ÉCHAP — page éditoriale PLEIN ÉCRAN opaque (on ne voit rien du monde) :
 * papier crème, titre Glofin géant, pile de pilules essentielles à gauche,
 * colonne vivante à droite (traversée / qui est en vocal / qui est à bord),
 * houle animée à écume en pied de page.
 */
public class HarborPauseScreen extends Screen {

    private long openedAt;
    /** horodatage nano de l'ouverture — pilote l'entrée animée (fade + scale). */
    private static long openNanos;
    private record Entry(String label, int color, Runnable action) {}
    private java.util.List<Entry> entries;

    /** thème sombre volontaire du menu échap (nuit grainy, cf. DA donjon). */
    private static final int NIGHT = 0xFF0B1116;      // fond plein écran
    private static final int NIGHT_CARD = 0xFF101B23; // carte principale
    private static final int NIGHT_TILE = 0xFF14212B; // cases de la colonne droite
    private static final int NIGHT_SHADE = 0xCC060B0F;
    private static final int RIM = 0x1EFFFFFF;        // liseré discret
    private static final int TXT = CREAM;             // texte principal
    private static final int TXT_DIM = 0x99F2E9DA;    // texte secondaire
    private static final int TXT_FAINT = 0x66F2E9DA;  // texte tertiaire
    private static final int ACC_GOLD = 0xFFF2B33D;   // en-tête « ta traversée »
    private static final int ACC_CYAN = 0xFF7FD9FF;   // en-tête « en vocal »
    private static final int ACC_GREEN = 0xFF9BE8A7;  // en-tête « à bord »

    public HarborPauseScreen() { super(Text.translatable("harbor.ui.pause.tagline")); }

    @Override
    protected void init() {
        openedAt = Util.getMeasuringTimeMs();
        openNanos = System.nanoTime();
        entries = java.util.List.of(
                new Entry(tr("harbor.ui.pause.resume"), TEAL, this::close),
                new Entry(tr("harbor.ui.pause.codex"), LILAC, () -> client.setScreen(new CodexScreen(false))),
                new Entry(tr("harbor.ui.pause.dungeons"), ORANGE, () -> command("donjons")),
                new Entry(tr("harbor.ui.pause.voice"), CYAN, () -> client.setScreen(new VoiceRoomsScreen())),
                new Entry(tr("harbor.ui.pause.rank"), YELLOW, () -> command("rang")),
                new Entry(tr("harbor.ui.pause.options"), INK, () -> client.setScreen(new HarborOptionsScreen(this, client.options))),
                new Entry(tr("harbor.ui.pause.quit"), RED, this::quit));
    }

    private void command(String cmd) {
        if (client != null && client.player != null && client.getNetworkHandler() != null) {
            close();
            client.getNetworkHandler().sendChatCommand(cmd);
        }
    }

    private void quit() {
        if (client == null) return;
        if (client.world != null) client.world.disconnect();
        client.disconnect();
        client.setScreen(new TitleScreen());
    }

    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : fond peint en tête de render(), sinon super.render() le repeindrait par-dessus l'UI
    }

    /** cases du thème sombre : nuit bleutée grainy + liseré discret. */
    private void darkCard(DrawContext ctx, int x, int y, int w, int h) {
        HarborShaders.shadow(ctx, x, y + 3, w, h, 12, 7f, NIGHT_SHADE);    // ombre douce
        HarborShaders.rrect(ctx, x, y, w, h, 12, NIGHT_TILE, 0, 0, 0.10f); // corps grainy
        HarborShaders.embossTop(ctx, x, y, w, h, 12);                      // relief bombé
        HarborShaders.outline(ctx, x, y, w, h, 12, 1.2f, RIM);             // liseré
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        // NUIT GRAINY plein écran (DA donjon) : le monde disparaît
        HarborShaders.rrect(ctx, -8, -8, width + 16, height + 16, 0, NIGHT, 0, 0, 0.08f);
        long now = Util.getMeasuringTimeMs();

        // ── entrée animée douce : fade + léger scale 0.97 → 1 sur 140 ms
        float in = MathHelper.clamp((System.nanoTime() - openNanos) / 140_000_000f, 0f, 1f);
        float inEase = 1 - (1 - in) * (1 - in);                       // ease-out quad
        float scale = 0.97f + 0.03f * inEase;
        ctx.getMatrices().push();
        ctx.getMatrices().translate(width / 2f, height / 2f, 0);
        ctx.getMatrices().scale(scale, scale, 1f);
        ctx.getMatrices().translate(-width / 2f, -height / 2f, 0);

        int lx = Math.max(36, width / 8);

        // ── gros titre éditorial AFFIRMÉ : sur-titre discret, HARBOR posé sur
        // une plaque de surligneur plus épaisse + ombre portée du lettrage
        ctx.drawText(textRenderer, t(tr("harbor.ui.pause.tagline")), lx, 28, TXT_DIM, false);
        Text hTitle = big("HARBOR");
        int tw = textRenderer.getWidth(hTitle);
        HarborShaders.rrect(ctx, lx - 8, 56, tw + 16, 16, 7, CYAN, 0, 0, 0.08f);        // surligneur épais
        ctx.drawText(textRenderer, hTitle, lx + 1, 45, NIGHT_SHADE, false);             // ombre du lettrage
        ctx.drawText(textRenderer, hTitle, lx, 44, TXT, false);

        // ── carte principale derrière la pile : ombre portée PROFONDE + corps grainy
        int bw = 232, bh = 30, gap = 10;
        int y0 = 100;
        int cardX = lx - 18, cardY = y0 - 16;
        int cardW = bw + 12 + 36, cardH = entries.size() * (bh + gap) - gap + 14 + 32;
        HarborShaders.shadow(ctx, cardX, cardY + 6, cardW, cardH, 16, 14f, 0x88000000); // ombre profonde
        HarborShaders.rrect(ctx, cardX, cardY, cardW, cardH, 16, NIGHT_CARD, 0, 0, 0.10f);
        HarborShaders.embossTop(ctx, cardX, cardY, cardW, cardH, 16);
        HarborShaders.outline(ctx, cardX, cardY, cardW, cardH, 16, 1.2f, RIM);

        // ── pile de pilules essentielles (cascade d'entrée, décalé alterné)
        this._zones = new java.util.ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            float rowEase = MathHelper.clamp((now - openedAt - 40L * i) / 240f, 0f, 1f);
            rowEase = 1 - (1 - rowEase) * (1 - rowEase);
            int wob = (i % 2 == 0) ? 0 : 12;
            int x = lx + wob - (int) ((1 - rowEase) * 60);
            int y = y0 + i * (bh + gap) + (i == entries.size() - 1 ? 14 : 0); // "quitter" respire
            HarborUi.button(ctx, textRenderer, x, y, bw, bh, e.label(), mouseX, mouseY, e.color() & 0xFFFFFF);
            _zones.add(new int[]{x, y, x + bw, y + bh, i});
        }

        // ── colonne droite vivante
        int cw = Math.min(240, width / 3 - 24);
        int cx = width - cw - Math.max(28, width / 12);
        if (cx > lx + bw + 42 && client != null && client.player != null) {
            int cy = 96;

            // TA TRAVERSÉE
            var p = client.player;
            darkCard(ctx, cx, cy, cw, 92);
            ctx.drawText(textRenderer, t(tr("harbor.ui.pause.journey")), cx + 14, cy + 11, ACC_GOLD, false);
            String region = gg.echelon.harbor.game.SeaRegions.name(p.getX(), p.getZ());
            String[] lines = {
                    "🌊  " + region,
                    "❤  " + (int) Math.ceil(p.getHealth() / 2f) + "/" + (int) Math.ceil(p.getMaxHealth() / 2f)
                            + "   💧 " + Math.round(HarborClient.clientThirst / 2f) + "/10",
                    "📍  " + p.getBlockPos().getX() + ", " + p.getBlockPos().getZ(),
            };
            for (int i = 0; i < lines.length; i++) {
                ctx.drawText(textRenderer, t(lines[i]), cx + 14, cy + 28 + i * 15, TXT, false);
            }
            cy += 100;

            // EN VOCAL — salons + membres (données live du serveur)
            var data = VoiceRoomsScreen.DATA;
            int voiceLines = 0;
            for (var r : data.rooms()) voiceLines += 1 + r.members().size();
            int vh = 34 + Math.max(14, Math.min(voiceLines, 8) * 13);
            darkCard(ctx, cx, cy, cw, vh);
            ctx.drawText(textRenderer, t(tr("harbor.ui.pause.in_voice")), cx + 14, cy + 11, ACC_CYAN, false);
            if (data.rooms().isEmpty()) {
                ctx.drawText(textRenderer, t(tr("harbor.ui.pause.voice_empty")), cx + 14, cy + 29, TXT_DIM, false);
            } else {
                int ly = cy + 29, shown = 0;
                outer:
                for (var r : data.rooms()) {
                    if (shown++ >= 8) break;
                    boolean mine = r.id() == data.myRoom();
                    ctx.drawText(textRenderer, t((r.isPrivate() ? "🔒 " : "» ") + r.name()),
                            cx + 14, ly, mine ? ACC_CYAN : TXT, false);
                    ly += 13;
                    for (var m : r.members()) {
                        if (shown++ >= 8) break outer;
                        ctx.drawText(textRenderer, t("   • " + m.name()), cx + 14, ly, TXT_DIM, false);
                        ly += 13;
                    }
                }
            }
            cy += vh + 8;

            // À BORD — joueurs connectés
            var handler = client.getNetworkHandler();
            if (handler != null && cy + 48 < height - 60) {
                var players = handler.getPlayerList();
                int max = Math.min(players.size(), Math.max(1, (height - 96 - cy - 34) / 13));
                darkCard(ctx, cx, cy, cw, 30 + max * 13 + 6);
                ctx.drawText(textRenderer, t(tr("harbor.ui.pause.aboard", players.size())), cx + 14, cy + 11, ACC_GREEN, false);
                int i = 0;
                for (var entry : players) {
                    if (i >= max) break;
                    String name = entry.getProfile().getName();
                    boolean me = client.player.getGameProfile().getName().equals(name);
                    ctx.drawText(textRenderer, t((me ? "★ " : "• ") + name),
                            cx + 14, cy + 28 + i * 13, me ? ACC_GOLD : TXT, false);
                    i++;
                }
                if (players.size() > max) {
                    ctx.drawText(textRenderer, t("… +" + (players.size() - max)),
                            cx + 14, cy + 28 + max * 13, TXT_FAINT, false);
                }
            }
        }

        // ── pied de page : houle 3 couches + écume (nouvelle signature DA)
        wavesRolling(ctx, 0, width, height - 26, height, now,
                0xFF17242A, 0xFF1E8A6E, 0xFF2AA88C);
        wavesFoam(ctx, 0, width, height - 26, 12, now, 0xFFF2E9DA);
        ctx.drawText(textRenderer, t("STUDIO ECHELON"), width - 112, height - 44, DIM, false);

        ctx.getMatrices().pop(); // fin du scale d'entrée

        // voile de fade-in : le contenu émerge de la nuit pendant 140 ms
        if (inEase < 1f) {
            int a = (int) ((1f - inEase) * 255f);
            HarborShaders.rrect(ctx, -8, -8, width + 16, height + 16, 0,
                    (a << 24) | (NIGHT & 0xFFFFFF));
        }

        super.render(ctx, mouseX, mouseY, delta);
    }

    private java.util.List<int[]> _zones = new java.util.ArrayList<>();

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        for (int[] z : _zones) {
            if (mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3]) {
                if (client != null && client.player != null) {
                    client.player.playSound(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.5f, 1.4f);
                }
                entries.get(z[4]).action().run();
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override public boolean shouldPause() { return true; }
}
