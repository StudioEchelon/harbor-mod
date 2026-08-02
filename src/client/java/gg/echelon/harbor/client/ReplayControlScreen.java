package gg.echelon.harbor.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import static gg.echelon.harbor.client.HarborUi.t;

/**
 * PAGE REPLAY — plein écran, style de l'arbre de quêtes. UNE page, PEU de
 * boutons (demande patron), et un ÉTAT qui dit la vérité :
 *
 * <p>Mécanique réelle de ReplayMod (relevée au bytecode, 2.6.27) : le fichier
 * de replay n'est FINALISÉ qu'à la sortie du monde ; « suspendre » et
 * « arrêter » — y compris les boutons officiels — ne posent que des MARQUEURS
 * DE COUPE ({@code _RM_END_CUT} / {@code _RM_START_CUT}) appliqués à la
 * sauvegarde. Ce qui manquait au joueur, c'est le RETOUR VISUEL : cette page
 * affiche l'état (● REC / ⏸ SUSPENDU) et la durée en direct, à la seconde.</p>
 */
public class ReplayControlScreen extends Screen {

    private static final int VEIL   = 0xE0081512;
    private static final int CARD   = 0xF014302A;
    private static final int EDGE   = 0xFF3E7A68;
    private static final int INK    = 0xFFCFF5E4;
    private static final int SOFT   = 0xB3CFF5E4;
    private static final int MINT   = 0xFF5AE68C;
    private static final int GOLD   = 0xFFF2B33D;
    private static final int REC    = 0xFFE05548;

    private final Screen parent;
    private long openedAt;
    /** zones cliquables {x, y, x2, y2, id} : 0 pause/reprise · 1 viewer · 2 retour. */
    private final java.util.List<int[]> zones = new java.util.ArrayList<>();

    public ReplayControlScreen(Screen parent) {
        super(Text.literal("Replay"));
        this.parent = parent;
    }

    @Override
    protected void init() { if (openedAt == 0) openedAt = Util.getMeasuringTimeMs(); }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        long now = Util.getMeasuringTimeMs();
        FrostedBackground.draw(ctx, width, height);
        ctx.fill(0, 0, width, height, VEIL);
        zones.clear();

        int pad = Math.max(18, width / 22);
        int hy = Math.max(16, height / 9);
        ctx.drawText(textRenderer, HarborUi.big("REPLAY"), pad, hy, INK, false);
        ctx.drawText(textRenderer, t("Filme ta traversée — ReplayMod enregistre, toi tu montes."),
                pad, hy + 14, SOFT, false);
        ctx.fill(pad, hy + 26, pad + 120, hy + 27, EDGE);

        boolean active = ModsBridge.recordingActive();
        boolean paused = ModsBridge.recordingPaused();

        // ── CARTE D'ÉTAT : la vérité, en gros ──
        int cw = MathHelper.clamp(width / 2, 240, 340);
        int cx = pad, cy = hy + 44, chh = 64;
        HarborLayout.panel(ctx, cx, cy, cw, chh);
        ctx.draw();
        if (active) {
            // pastille qui pulse quand ça tourne, figée quand c'est suspendu
            float pulse = paused ? 1f : 0.55f + 0.45f * (float) Math.sin(now / 260.0);
            int dot = paused ? GOLD : ((int) (0xFF * pulse) << 24) | (REC & 0xFFFFFF);
            HarborShaders.rrect(ctx, cx + 14, cy + 14, 10, 10, 5f, dot);
            ctx.draw();
            ctx.drawText(textRenderer, HarborUi.bold(t(paused ? "SUSPENDU" : "ENREGISTREMENT")),
                    cx + 32, cy + 14, paused ? GOLD : REC, false);
            long ms = ModsBridge.recordingDuration();
            String dur = String.format("%02d:%02d", ms / 60000, (ms / 1000) % 60);
            ctx.drawText(textRenderer, t("Durée : " + dur), cx + 32, cy + 28, INK, false);
            ctx.drawText(textRenderer, t(paused
                    ? "La suite ne figurera pas dans le film — reprends quand tu veux."
                    : "Tout ce que tu vis est filmé."), cx + 14, cy + 46, SOFT, false);
        } else {
            ctx.drawText(textRenderer, HarborUi.bold(t("AUCUN ENREGISTREMENT")), cx + 14, cy + 14, SOFT, false);
            ctx.drawText(textRenderer, t("Rien n'est filmé pour l'instant."), cx + 14, cy + 30, SOFT, false);
            ctx.drawText(textRenderer, t("Lance quand tu veux — tu gardes la main."),
                    cx + 14, cy + 44, SOFT, false);
        }

        // ── DEUX ACTIONS, pas plus ──
        int bw = cw, bh = 26, by = cy + chh + 14;
        if (active) {
            boolean hov = in(mouseX, mouseY, cx, by, bw, bh);
            HarborShaders.rrect(ctx, cx + 2, by + 3, bw, bh, 9f, 0x8C05100D);
            HarborShaders.rrect(ctx, cx, by, bw, bh, 9f, hov ? 0xFF1E4038 : CARD);
            HarborShaders.outline(ctx, cx, by, bw, bh, 9f, hov ? 2.2f : 1.5f,
                    paused ? MINT : GOLD);
            zones.add(new int[]{cx, by, cx + bw, by + bh, 0});
            ctx.draw();
            HarborLayout.label(ctx, textRenderer, HarborUi.bold(t(paused
                    ? "▶  REPRENDRE LE FILM" : "⏸  SUSPENDRE LE FILM")), cx, by, bw, bh, INK);
            by += bh + 10;
        } else {
            // pas d'enregistrement auto (défaut Harbor) : c'est ICI qu'on lance
            boolean hovS = in(mouseX, mouseY, cx, by, bw, bh);
            HarborShaders.rrect(ctx, cx + 2, by + 3, bw, bh, 9f, 0x8C05100D);
            HarborShaders.rrect(ctx, cx, by, bw, bh, 9f, hovS ? 0xFF7A2A22 : CARD);
            HarborShaders.outline(ctx, cx, by, bw, bh, 9f, hovS ? 2.2f : 1.5f, REC);
            zones.add(new int[]{cx, by, cx + bw, by + bh, 3});
            ctx.draw();
            HarborLayout.label(ctx, textRenderer, HarborUi.bold(t("●  DÉMARRER L'ENREGISTREMENT")),
                    cx, by, bw, bh, INK);
            by += bh + 10;
        }
        boolean hov2 = in(mouseX, mouseY, cx, by, bw, bh);
        HarborShaders.rrect(ctx, cx + 2, by + 3, bw, bh, 9f, 0x8C05100D);
        HarborShaders.rrect(ctx, cx, by, bw, bh, 9f, hov2 ? 0xFF1E4038 : CARD);
        HarborShaders.outline(ctx, cx, by, bw, bh, 9f, hov2 ? 2.2f : 1.5f, EDGE);
        zones.add(new int[]{cx, by, cx + bw, by + bh, 1});
        ctx.draw();
        HarborLayout.label(ctx, textRenderer, t("🎬  Mes enregistrements (montage & rendu)"),
                cx, by, bw, bh, INK);
        by += bh + 18;

        // la phrase qui évite le malentendu « ça ne stoppe pas »
        for (var line : textRenderer.wrapLines(t("L'enregistrement automatique est coupé : tu lances ton film "
                + "quand tu veux. Le fichier est écrit en quittant le monde, "
                + "les passages suspendus en sont retirés."), cw)) {
            ctx.drawText(textRenderer, line, cx, by, 0x80CFF5E4, false);
            by += 10;
        }

        // retour
        String back = "‹ Retour";
        int bw3 = textRenderer.getWidth(t(back)) + 20;
        boolean hov3 = in(mouseX, mouseY, pad, height - 34, bw3, 18);
        HarborShaders.rrect(ctx, pad, height - 34, bw3, 18, 9f, hov3 ? 0xFF1E4038 : CARD);
        zones.add(new int[]{pad, height - 34, pad + bw3, height - 16, 2});
        ctx.draw();
        HarborLayout.label(ctx, textRenderer, t(back), pad, height - 34, bw3, 18, INK);

        super.render(ctx, mouseX, mouseY, delta);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        for (int[] z : zones) {
            if (mx < z[0] || mx > z[2] || my < z[1] || my > z[3]) continue;
            switch (z[4]) {
                case 0 -> ModsBridge.toggleRecordingPause();   // l'état à l'écran suit tout seul
                case 1 -> ModsBridge.openReplayViewer();
                case 2 -> close();
                case 3 -> ModsBridge.startRecording();
            }
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    private static boolean in(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }

    @Override public void close() { if (client != null) client.setScreen(parent); }
    @Override public boolean shouldPause() { return false; }
    @Override public void renderBackground(DrawContext ctx, int mx, int my, float delta) { }
}
